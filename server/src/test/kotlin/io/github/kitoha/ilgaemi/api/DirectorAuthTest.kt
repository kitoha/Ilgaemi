package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.DirectorLogin
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.core.env.Environment
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class DirectorAuthTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var environment: Environment

    private val client: HttpClient = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()

    private val hookToken: String
        get() = Files.readString(ilgaemiHome.resolve("hook-token")).trim()

    private val sameOrigin: String
        get() = DirectorLogin.origin(port)

    @BeforeEach
    fun freshTasks() {
        Files.list(vault.resolve("업무")).use { files -> files.forEach(Files::delete) }
    }

    @Test
    fun `director endpoints refuse a request without the director cookie`() {
        val reads = listOf("/api/inbox", "/api/projects", "/api/projects/alpha/tasks", "/api/sessions", "/api/setup", "/api/tasks/T20", "/api/stream")
        val writes = listOf("/api/tasks/T20/approve", "/api/admin/rebuild", "/api/admin/install-hooks")
        writeTask("T20", "리뷰 대기")

        reads.forEach { path -> assertUnauthorized(send(get(path)), path) }
        writes.forEach { path -> assertUnauthorized(send(post(path).header("Origin", sameOrigin)), path) }
        assertThat(stateOf("T20")).isEqualTo("리뷰 대기")
        assertThat(Files.exists(settingsFile)).isFalse()
    }

    @Test
    fun `the ant's hook token cannot call director endpoints`() {
        writeTask("T20", "리뷰 대기")

        val approve = send(post("/api/tasks/T20/approve").header("Authorization", "Bearer $hookToken").header("Origin", sameOrigin))
        val sessions = send(get("/api/sessions").header("Authorization", "Bearer $hookToken"))
        val openUrl = send(post("/api/auth/open-url").header("Authorization", "Bearer $hookToken"))

        assertUnauthorized(approve, "approve")
        assertUnauthorized(sessions, "sessions")
        assertUnauthorized(openUrl, "open-url")
        assertThat(stateOf("T20")).isEqualTo("리뷰 대기")
    }

    @Test
    fun `a bodiless approve sent by another site is refused`() {
        writeTask("T20", "리뷰 대기")

        val noCors = send(post("/api/tasks/T20/approve").header("Origin", "https://evil.example"))
        val withCookie = send(post("/api/tasks/T20/approve").header("Cookie", cookie()).header("Origin", "https://evil.example"))
        val nullOrigin = send(post("/api/tasks/T20/approve").header("Cookie", cookie()).header("Origin", "null"))

        listOf(noCors, withCookie, nullOrigin).forEach { response ->
            assertThat(response.statusCode()).isEqualTo(403)
            assertThat(response.body()).contains("/problems/forbidden-origin")
        }
        assertThat(stateOf("T20")).isEqualTo("리뷰 대기")
    }

    @Test
    fun `a director post with the cookie needs the same origin`() {
        writeTask("T20", "리뷰 대기")

        val withoutOrigin = send(postJson("/api/tasks/T20/reject", """{"reason":"다시"}""").header("Cookie", cookie()))
        val sameSite = send(postJson("/api/tasks/T20/reject", """{"reason":"다시"}""").header("Cookie", cookie()).header("Origin", sameOrigin))

        assertThat(withoutOrigin.statusCode()).isEqualTo(403)
        assertThat(sameSite.statusCode()).isEqualTo(200)
        assertThat(stateOf("T20")).isEqualTo("할 일")
    }

    @Test
    fun `the cookie opens director reads and the stream`() {
        val setup = send(get("/api/setup").header("Cookie", cookie()))
        val stream = client.send(
            get("/api/stream").header("Cookie", cookie()).header("Accept", "text/event-stream").build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )

        assertThat(setup.statusCode()).isEqualTo(200)
        assertThat(stream.statusCode()).isEqualTo(200)
        stream.body().close()
    }

    @Test
    fun `a forged cookie is refused`() {
        assertUnauthorized(send(get("/api/setup").header("Cookie", "ilgaemi_director=forged")), "setup")
    }

    @Test
    fun `the one-time url sets a strict http-only cookie once and lands on the requested screen`() {
        val url = DirectorLogin.openUrl(port, ilgaemiHome, next = "/sessions")

        val first = send(HttpRequest.newBuilder(URI.create(url)).GET())
        val second = send(HttpRequest.newBuilder(URI.create(url)).GET())

        assertThat(url).startsWith("http://127.0.0.1:$port/api/auth/open?")
        assertThat(first.statusCode()).isEqualTo(303)
        assertThat(first.headers().firstValue("Location")).hasValue("/sessions")
        val cookie = first.headers().firstValue("Set-Cookie").orElseThrow()
        assertThat(cookie).startsWith("ilgaemi_director=").contains("HttpOnly").contains("SameSite=Strict").contains("Path=/")
        assertThat(second.statusCode()).isEqualTo(303)
        assertThat(second.headers().firstValue("Location")).hasValue("/auth-required")
        assertThat(second.headers().firstValue("Set-Cookie")).isEmpty()
        assertThat(send(get("/api/setup").header("Cookie", cookie.substringBefore(';'))).statusCode()).isEqualTo(200)
    }

    @Test
    fun `the one-time url only redirects inside the daemon`() {
        listOf("//evil.example/x", "https://evil.example", "/\\evil.example", "sessions").forEach { next ->
            val opened = send(HttpRequest.newBuilder(URI.create(DirectorLogin.openUrl(port, ilgaemiHome, next))).GET())

            assertThat(opened.headers().firstValue("Location")).describedAs(next).hasValue("/")
        }
    }

    @Test
    fun `the screen cookie can also ask for a one-time url`() {
        val issued = send(post("/api/auth/open-url").header("Cookie", cookie()).header("Origin", sameOrigin))
        val crossSite = send(post("/api/auth/open-url").header("Cookie", cookie()))

        assertThat(issued.statusCode()).isEqualTo(200)
        assertThat(issued.body()).contains("/api/auth/open?code=")
        assertThat(crossSite.statusCode()).isEqualTo(403)
    }

    @Test
    fun `an unknown code does not log in`() {
        val opened = send(get("/api/auth/open?code=guess"))

        assertThat(opened.statusCode()).isEqualTo(303)
        assertThat(opened.headers().firstValue("Location")).hasValue("/auth-required")
        assertThat(opened.headers().firstValue("Set-Cookie")).isEmpty()
    }

    @Test
    fun `the director key lets the cli call admin endpoints without a browser origin`() {
        val rebuild = send(post("/api/admin/rebuild").header("Authorization", "Bearer ${DirectorLogin.directorKey(ilgaemiHome)}"))
        val foreign = send(
            post("/api/admin/rebuild").header("Authorization", "Bearer ${DirectorLogin.directorKey(ilgaemiHome)}").header("Origin", "https://evil.example"),
        )

        assertThat(rebuild.statusCode()).isEqualTo(200)
        assertThat(foreign.statusCode()).isEqualTo(403)
    }

    @Test
    fun `the director key file is readable only by its owner and differs from the hook token`() {
        val file = ilgaemiHome.resolve("director-token")

        assertThat(Files.getPosixFilePermissions(file)).containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
        assertThat(DirectorLogin.directorKey(ilgaemiHome)).hasSize(64).isNotEqualTo(hookToken)
    }

    @Test
    fun `a path that climbs out of the ant api is still a director path`() {
        writeTask("T20", "리뷰 대기")

        val response = rawRequest("POST /api/ant/../tasks/T20/approve", "127.0.0.1:$port", "Authorization: Bearer $hookToken", "Origin: $sameOrigin")

        assertThat(response).doesNotStartWith("HTTP/1.1 200")
        assertThat(stateOf("T20")).isEqualTo("리뷰 대기")
    }

    @Test
    fun `unnormalized paths never reach a director endpoint without credentials`() {
        writeTask("T20", "리뷰 대기")
        val disguised = listOf(
            "//api/tasks/T20/approve",
            "/api//tasks/T20/approve",
            "/api/./tasks/T20/approve",
            "/api/ant/../tasks/T20/approve",
            "/api/ant/%2e%2e/tasks/T20/approve",
            "/API/tasks/T20/approve",
            "/api;x=1/tasks/T20/approve",
            "/api/tasks;x=1/T20/approve",
            "/hooks/../api/tasks/T20/approve",
        )

        disguised.forEach { path ->
            val response = rawRequest("POST $path", "127.0.0.1:$port", "Origin: $sameOrigin", "Authorization: Bearer $hookToken")

            assertThat(response.substringBefore("\r\n")).describedAs(path).matches("HTTP/1\\.1 (400|401|403|404|405) .*")
            assertThat(stateOf("T20")).describedAs(path).isEqualTo("리뷰 대기")
        }
    }

    @Test
    fun `requests for another host name are refused everywhere`() {
        listOf("localhost:$port", "evil.example", "127.0.0.1:1", "127.0.0.1").forEach { host ->
            assertThat(rawRequest("GET /", host)).describedAs(host).startsWith("HTTP/1.1 403")
            assertThat(rawRequest("POST /hooks/Stop", host, "Authorization: Bearer $hookToken")).describedAs(host).startsWith("HTTP/1.1 403")
            assertThat(rawRequest("GET /api/setup", host, "Cookie: ${cookie()}")).describedAs(host).startsWith("HTTP/1.1 403")
        }
        assertThat(rawRequest("GET /", "127.0.0.1:$port")).startsWith("HTTP/1.1 200")
    }

    @Test
    fun `a foreign origin is refused even for reads and hooks`() {
        assertThat(send(get("/api/setup").header("Cookie", cookie()).header("Origin", "https://evil.example")).statusCode()).isEqualTo(403)
        assertThat(
            send(post("/hooks/Stop").header("Authorization", "Bearer $hookToken").header("Origin", "https://evil.example")).statusCode(),
        ).isEqualTo(403)
    }

    @Test
    fun `an origin added for development is accepted`() {
        writeTask("T20", "리뷰 대기")

        val response = send(postJson("/api/tasks/T20/reject", """{"reason":"다시"}""").header("Cookie", cookie()).header("Origin", DEV_ORIGIN))

        assertThat(response.statusCode()).isEqualTo(200)
    }

    @Test
    fun `the daemon listens on the loopback address only`() {
        assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1")
    }

    private fun cookie(): String = DirectorLogin.cookie(port, ilgaemiHome)

    private fun assertUnauthorized(response: HttpResponse<String>, what: String) {
        assertThat(response.statusCode()).describedAs(what).isEqualTo(401)
        assertThat(response.body()).describedAs(what).contains("/problems/unauthorized")
    }

    private fun uri(path: String): URI = URI.create("http://127.0.0.1:$port$path")

    private fun get(path: String): HttpRequest.Builder = HttpRequest.newBuilder(uri(path)).GET()

    private fun post(path: String): HttpRequest.Builder = HttpRequest.newBuilder(uri(path)).POST(HttpRequest.BodyPublishers.noBody())

    private fun postJson(path: String, body: String): HttpRequest.Builder =
        HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body))

    private fun send(request: HttpRequest.Builder): HttpResponse<String> = client.send(request.build(), HttpResponse.BodyHandlers.ofString())

    private fun rawRequest(requestLine: String, host: String, vararg headers: String): String =
        Socket("127.0.0.1", port).use { socket ->
            val lines = listOf("$requestLine HTTP/1.1", "Host: $host", "Content-Length: 0", "Connection: close") + headers
            socket.getOutputStream().write((lines.joinToString("\r\n") + "\r\n\r\n").toByteArray(StandardCharsets.UTF_8))
            socket.getOutputStream().flush()
            String(socket.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
        }

    private fun writeTask(id: String, state: String) {
        Files.writeString(
            docOf(id),
            "---\nid: $id\nschema: 1\nstate: $state\nrole: 백엔드\ndeps: []\n---\n\n# $id 업무\n\n## 문제\n- 문제\n",
        )
    }

    private fun stateOf(id: String): String = Regex("(?m)^state: (.*)$").find(Files.readString(docOf(id)))!!.groupValues[1]

    private fun docOf(id: String): Path = vault.resolve("업무/$id-업무.md")

    companion object {
        private const val DEV_ORIGIN = "http://127.0.0.1:5173"
        private val scratch: Path = Files.createTempDirectory("ilgaemi-director-auth-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val vault: Path = Files.createDirectories(scratch.resolve("alpha/vault/업무")).parent
        private val settingsFile: Path = scratch.resolve("claude/settings.json")

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.claude-settings") { settingsFile.toString() }
            registry.add("ilgaemi.config-file") { scratch.resolve("config.yml").toString() }
            registry.add("ilgaemi.allowed-origins[0]") { DEV_ORIGIN }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { vault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
