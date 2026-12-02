package io.github.kitoha.ilgaemi.task

import com.sun.net.httpserver.HttpServer
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.TimeUnit
import kotlin.io.path.deleteRecursively

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CliScriptTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @TempDir
    lateinit var scriptHome: Path

    private val script: Path = Path.of("..", "cli", "ilgaemi").toAbsolutePath().normalize()

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun reset() {
        vault.resolve("업무").deleteRecursively()
        Files.createDirectories(vault.resolve("업무"))
        listOf("task_transitions", "task_deps", "tasks", "verifications", "sessions").forEach {
            jdbcClient.sql("delete from $it").update()
        }
        Files.writeString(scriptHome.resolve("port"), "$port\n")
        Files.copy(ilgaemiHome.resolve("hook-token"), scriptHome.resolve("hook-token"))
        Files.copy(ilgaemiHome.resolve("director-token"), scriptHome.resolve("director-token"))
    }

    @Test
    fun `claim reads the task from the environment and moves the board`() {
        writeTask("T20", "할 일")

        val result = run(listOf("claim"), "ILGAEMI_TASK" to "T20")

        assertThat(result.exitCode).isZero()
        assertThat(result.output).contains("진행 중")
        assertThat(stateOf("T20")).isEqualTo("진행 중")
    }

    @Test
    fun `ask sends the question and every option intact`() {
        writeTask("T20", "할 일")

        val result = run(
            listOf("ask", "Boot 4.2 \"아직\" 없어요.\n어떻게 할까요?", "--option", "Boot 4.1로 내리기", "--option", "ArchUnit & 직접", "--task", "T20"),
        )

        assertThat(result.exitCode).isZero()
        assertThat(Files.readString(docOf("T20"))).endsWith(
            "## 의견 · 질문 있음\nBoot 4.2 \"아직\" 없어요.\n어떻게 할까요?\n\n1. Boot 4.1로 내리기\n2. ArchUnit & 직접\n",
        )
        assertThat(stateOf("T20")).isEqualTo("질문 있음")
    }

    @Test
    fun `wait records the task it waits on`() {
        writeTask("T18", "리뷰 대기")
        writeTask("T20", "할 일")

        val result = run(listOf("wait", "T18", "--task", "T20"))

        assertThat(result.exitCode).isZero()
        assertThat(Files.readString(docOf("T20"))).contains("deps: [T18]")
    }

    @Test
    fun `done is accepted for a task in progress that has a session folder`() {
        writeTask("T20", "진행 중")
        insertSession("T20", repositoryOnBranch("ilgaemi/T20"))

        val result = run(listOf("done", "--task", "T20"))

        assertThat(result.exitCode).isZero()
        assertThat(result.output).contains("진행 중")
    }

    @Test
    fun `done without a folder to verify fails with the server's reason`() {
        writeTask("T20", "진행 중")

        val result = run(listOf("done", "--task", "T20"))

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("verification-folder-not-found").contains("ilgaemi start T20")
        assertThat(stateOf("T20")).isEqualTo("진행 중")
    }

    @Test
    fun `a rejected declaration fails with the server's reason`() {
        writeTask("T20", "할 일")

        val result = run(listOf("done", "--task", "T20"))

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("invalid-transition")
    }

    @Test
    fun `missing task or malformed id stops before calling the server`() {
        assertThat(run(listOf("claim")).exitCode).isNotZero()
        val malformed = run(listOf("claim", "--task", "X1"))
        assertThat(malformed.exitCode).isNotZero()
        assertThat(malformed.output).contains("업무 ID")
    }

    @Test
    fun `ask without a question and unknown commands are refused`() {
        assertThat(run(listOf("ask", "--task", "T20")).exitCode).isNotZero()
        assertThat(run(listOf("bogus")).exitCode).isNotZero()
    }

    @Test
    fun `start exports the task and hands over to claude with the remaining arguments`() {
        val bin = Files.createDirectories(scriptHome.resolve("bin"))
        val fakeClaude = bin.resolve("claude")
        Files.writeString(fakeClaude, "#!/usr/bin/env bash\necho \"task=\$ILGAEMI_TASK args=\$*\"\n")
        Files.setPosixFilePermissions(fakeClaude, PosixFilePermissions.fromString("rwxr-xr-x"))

        val result = run(listOf("start", "T20", "--resume", "abc"), "PATH" to "$bin:${System.getenv("PATH")}")

        assertThat(result.exitCode).isZero()
        assertThat(result.output.trim()).isEqualTo("task=T20 args=--resume abc")
    }

    @Test
    fun `install-hooks calls the daemon admin endpoint`() {
        val requests = mutableListOf<String>()
        val authorizations = mutableListOf<String?>()
        val stub = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        stub.createContext("/") { exchange ->
            requests += "${exchange.requestMethod} ${exchange.requestURI.path}"
            authorizations += exchange.requestHeaders.getFirst("Authorization")
            val body = """{"added":["Stop"]}""".toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        stub.start()
        try {
            Files.writeString(scriptHome.resolve("port"), stub.address.port.toString())

            val result = run(listOf("install-hooks"))

            assertThat(result.exitCode).isZero()
            assertThat(requests).containsExactly("POST /api/admin/install-hooks")
            assertThat(result.output).contains("Stop")
            val directorToken = Files.readString(scriptHome.resolve("director-token")).trim()
            assertThat(authorizations).containsExactly("Bearer $directorToken")
        } finally {
            stub.stop(0)
        }
    }

    @Test
    fun `open asks the daemon for a one-time url and prints it when no browser is wanted`() {
        val result = run(listOf("open"), "ILGAEMI_NO_BROWSER" to "1")

        assertThat(result.exitCode).isZero()
        val url = result.output.trim()
        assertThat(url).startsWith("http://127.0.0.1:$port/")
        val client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build()
        val first = client.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString())
        assertThat(first.statusCode()).isEqualTo(303)
        assertThat(first.headers().allValues("Set-Cookie")).anySatisfy { assertThat(it).startsWith("ilgaemi_director=") }
        val second = client.send(HttpRequest.newBuilder(URI.create(url)).build(), HttpResponse.BodyHandlers.ofString())
        assertThat(second.headers().allValues("Set-Cookie")).noneSatisfy { assertThat(it).startsWith("ilgaemi_director=") }
    }

    @Test
    fun `open hands the url to the browser opener`() {
        val bin = Files.createDirectories(scriptHome.resolve("bin"))
        val fakeOpen = bin.resolve("open")
        Files.writeString(fakeOpen, "#!/usr/bin/env bash\necho \"$1\" > \"${scriptHome.resolve("opened")}\"\n")
        Files.setPosixFilePermissions(fakeOpen, PosixFilePermissions.fromString("rwxr-xr-x"))

        val result = run(listOf("open"), "PATH" to "$bin:${System.getenv("PATH")}")

        assertThat(result.exitCode).isZero()
        assertThat(Files.readString(scriptHome.resolve("opened")).trim()).startsWith("http://127.0.0.1:$port/")
    }

    @Test
    fun `open without the daemon running says the server is off`() {
        Files.delete(scriptHome.resolve("port"))

        val result = run(listOf("open"))

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("일개미 서버가 꺼져 있어요")
    }

    @Test
    fun `the hook token cannot open the screen`() {
        Files.copy(scriptHome.resolve("hook-token"), scriptHome.resolve("director-token"), java.nio.file.StandardCopyOption.REPLACE_EXISTING)

        val result = run(listOf("open"), "ILGAEMI_NO_BROWSER" to "1")

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("401")
    }

    @Test
    fun `a stale port file left by a killed daemon gets the server is off message`() {
        val closedPort = ServerSocket(0).use { it.localPort }
        Files.writeString(scriptHome.resolve("port"), closedPort.toString())

        val result = run(listOf("claim", "--task", "T20"))

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("일개미 서버가 꺼져 있어요")
    }

    @Test
    fun `no port file at all gets the same message`() {
        Files.delete(scriptHome.resolve("port"))

        val result = run(listOf("install-hooks"))

        assertThat(result.exitCode).isNotZero()
        assertThat(result.output).contains("일개미 서버가 꺼져 있어요")
    }

    private data class Result(val exitCode: Int, val output: String)

    private fun run(arguments: List<String>, vararg environment: Pair<String, String>): Result {
        val builder = ProcessBuilder(listOf("bash", script.toString()) + arguments).redirectErrorStream(true)
        builder.environment().remove("ILGAEMI_TASK")
        builder.environment()["ILGAEMI_HOME"] = scriptHome.toString()
        environment.forEach { (name, value) -> builder.environment()[name] = value }
        val process = builder.start()
        process.outputStream.close()
        val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        check(process.waitFor(30, TimeUnit.SECONDS)) { "cli did not finish: $output" }
        return Result(process.exitValue(), output)
    }

    private fun repositoryOnBranch(branch: String): Path {
        val repository = Files.createDirectories(scriptHome.resolve("session-repository"))
        val process = ProcessBuilder("git", "init", "-q", "-b", branch).directory(repository.toFile()).redirectErrorStream(true).start()
        check(process.waitFor() == 0) { process.inputStream.readAllBytes().toString(Charsets.UTF_8) }
        return repository
    }

    private fun writeTask(id: String, state: String) {
        Files.writeString(
            docOf(id),
            "---\nid: $id\nschema: 1\nstate: $state\nrole: 백엔드\ndeps: []\n---\n\n# $id 업무\n\n## 문제\n- 문제\n",
        )
    }

    private fun insertSession(taskId: String, cwd: Path) {
        jdbcClient.sql(
            "insert into sessions (id, project_id, task_id, cwd, state, started_at, last_event_at) " +
                "values (:id, 'alpha', :taskId, :cwd, 'active', 1, 1)",
        )
            .param("id", "s-$taskId-${System.nanoTime()}")
            .param("taskId", taskId)
            .param("cwd", cwd.toString())
            .update()
    }

    private fun stateOf(id: String): String =
        Regex("(?m)^state: (.*)$").find(Files.readString(docOf(id)))!!.groupValues[1]

    private fun docOf(id: String): Path = vault.resolve("업무/$id-업무.md")

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-cli-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val vault: Path = Files.createDirectories(scratch.resolve("alpha/vault"))

        init {
            val process = ProcessBuilder("git", "init", "-q", "-b", "main").directory(vault.parent.toFile()).redirectErrorStream(true).start()
            check(process.waitFor() == 0) { process.inputStream.readAllBytes().toString(Charsets.UTF_8) }
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { vault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
