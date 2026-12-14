package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.json.JsonMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InstallHooksEndpointTest {

    @LocalServerPort
    var port: Int = 0

    private val mapper = JsonMapper.builder().build()
    private val httpClient = HttpClient.newHttpClient()

    private fun post(body: String? = null, path: String = "/api/admin/install-hooks"): HttpResponse<String> = httpClient.send(
        HttpRequest.newBuilder(URI("http://127.0.0.1:$port$path"))
            .asDirector(port, ilgaemiHome)
            .apply { if (body != null) header("Content-Type", "application/json") }
            .POST(body?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun `a request without the record bundle or with an unknown bundle is refused`() {
        Files.writeString(hookFile, "{}")

        val withoutRecord = post("""{"bundles":["safety","gate"]}""")
        val empty = post("""{"bundles":[]}""")
        val unknown = post("""{"bundles":["record","other"]}""")

        listOf(withoutRecord, empty, unknown).forEach { assertThat(it.statusCode()).isEqualTo(400) }
        assertThat(mapper.readTree(withoutRecord.body())["type"].asString()).isEqualTo("/problems/record-bundle-required")
        assertThat(Files.readString(hookFile)).isEqualTo("{}")
    }

    @Test
    fun `the chosen bundles are previewed and then installed`() {
        Files.writeString(hookFile, "{}")

        val preview = mapper.readTree(post("""{"bundles":["record"]}""", "/api/admin/install-hooks/preview").body())

        assertThat(preview["added"].toString()).contains("SessionStart").doesNotContain("Stop\"]", "PreToolUse")
        assertThat(preview["addition"].asString()).contains("/hooks/SessionStart")
        assertThat(Files.readString(hookFile)).isEqualTo("{}")

        val installed = mapper.readTree(post("""{"bundles":["record"]}""").body())

        assertThat(installed["bundles"].toString()).isEqualTo("[\"record\"]")
        assertThat(Files.readString(hookFile)).doesNotContain("/hooks/PreToolUse")
        post("""{"bundles":["record","safety","gate"]}""")
    }

    @Test
    fun `installing merges into the existing settings file and reports what changed`() {
        Files.writeString(hookFile, """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"keep.sh"}]}]}}""")

        val response = post()

        assertThat(response.statusCode()).isEqualTo(200)
        val body = mapper.readTree(response.body())
        assertThat(body["settingsPath"].asString()).isEqualTo(hookFile.toString())
        assertThat(body["backupPath"].asString()).startsWith("$hookFile.ilgaemi-backup-")
        assertThat(body["added"].toString()).contains("\"Stop\"", "\"SessionStart\"")
        val stop = mapper.readTree(Files.readString(hookFile))["hooks"]["Stop"]
        assertThat(stop).hasSize(2)
        assertThat(stop[0]["hooks"][0]["command"].asString()).isEqualTo("keep.sh")
    }

    @Test
    fun `hooks go to the ilgaemi hook file and the global claude settings are not touched`() {
        Files.deleteIfExists(hookFile)
        Files.writeString(globalSettings, """{"model":"opus"}""")

        val body = mapper.readTree(post("""{"bundles":["record","safety","gate"]}""").body())

        assertThat(body["settingsPath"].asString()).isEqualTo(hookFile.toString())
        assertThat(body["reviewerAgentPath"].asString()).isEqualTo(ilgaemiHome.resolve("claude-agents.json").toString())
        assertThat(Files.readString(hookFile)).contains("/hooks/Stop")
        assertThat(Files.readString(globalSettings)).isEqualTo("""{"model":"opus"}""")
        assertThat(claudeHome.resolve("agents")).doesNotExist()
    }

    @Test
    fun `an unreadable settings file is reported as a conflict and left alone`() {
        Files.writeString(hookFile, "{ broken")

        val response = post()

        assertThat(response.statusCode()).isEqualTo(409)
        assertThat(mapper.readTree(response.body())["type"].asString()).isEqualTo("/problems/settings-unreadable")
        assertThat(Files.readString(hookFile)).isEqualTo("{ broken")
    }

    @Test
    fun `uninstalling takes out only the ilgaemi hooks and reports what changed`() {
        Files.writeString(hookFile, """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"keep.sh"}]}]}}""")
        post()

        val response = post(path = "/api/admin/uninstall-hooks")

        assertThat(response.statusCode()).isEqualTo(200)
        val body = mapper.readTree(response.body())
        assertThat(body["settingsPath"].asString()).isEqualTo(hookFile.toString())
        assertThat(body["backupPath"].asString()).startsWith("$hookFile.ilgaemi-backup-")
        assertThat(body["removed"].toString()).contains("\"Stop\"", "\"SessionStart\"")
        assertThat(mapper.readTree(Files.readString(hookFile)))
            .isEqualTo(mapper.readTree("""{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"keep.sh"}]}]}}"""))
    }

    @Test
    fun `uninstalling leaves an unreadable settings file alone`() {
        Files.writeString(hookFile, "{ broken")

        val response = post(path = "/api/admin/uninstall-hooks")

        assertThat(response.statusCode()).isEqualTo(409)
        assertThat(Files.readString(hookFile)).isEqualTo("{ broken")
    }

    companion object {
        private val claudeHome: Path = Files.createTempDirectory("ilgaemi-claude-home")
        private val ilgaemiHome: Path = Files.createTempDirectory("ilgaemi-home")
        private val globalSettings: Path = claudeHome.resolve("settings.json")
        private val hookFile: Path = ilgaemiHome.resolve("claude-settings.json")

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.claude-settings") { globalSettings.toString() }
        }
    }
}
