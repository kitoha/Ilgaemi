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

    private fun post(action: String = "install-hooks"): HttpResponse<String> = httpClient.send(
        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/admin/$action"))
            .asDirector(port, ilgaemiHome)
            .POST(HttpRequest.BodyPublishers.noBody())
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun `installing merges into the existing settings file and reports what changed`() {
        Files.writeString(settingsFile, """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"keep.sh"}]}]}}""")

        val response = post()

        assertThat(response.statusCode()).isEqualTo(200)
        val body = mapper.readTree(response.body())
        assertThat(body["settingsPath"].asString()).isEqualTo(settingsFile.toString())
        assertThat(body["backupPath"].asString()).startsWith("$settingsFile.ilgaemi-backup-")
        assertThat(body["added"].toString()).contains("\"Stop\"", "\"SessionStart\"")
        val stop = mapper.readTree(Files.readString(settingsFile))["hooks"]["Stop"]
        assertThat(stop).hasSize(2)
        assertThat(stop[0]["hooks"][0]["command"].asString()).isEqualTo("keep.sh")
    }

    @Test
    fun `an unreadable settings file is reported as a conflict and left alone`() {
        Files.writeString(settingsFile, "{ broken")

        val response = post()

        assertThat(response.statusCode()).isEqualTo(409)
        assertThat(mapper.readTree(response.body())["type"].asString()).isEqualTo("/problems/settings-unreadable")
        assertThat(Files.readString(settingsFile)).isEqualTo("{ broken")
    }

    @Test
    fun `uninstalling takes out only the ilgaemi hooks and reports what changed`() {
        Files.writeString(settingsFile, """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"keep.sh"}]}]}}""")
        post()

        val response = post("uninstall-hooks")

        assertThat(response.statusCode()).isEqualTo(200)
        val body = mapper.readTree(response.body())
        assertThat(body["settingsPath"].asString()).isEqualTo(settingsFile.toString())
        assertThat(body["backupPath"].asString()).startsWith("$settingsFile.ilgaemi-backup-")
        assertThat(body["removed"].toString()).contains("\"Stop\"", "\"SessionStart\"")
        assertThat(mapper.readTree(Files.readString(settingsFile)))
            .isEqualTo(mapper.readTree("""{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"keep.sh"}]}]}}"""))
    }

    @Test
    fun `uninstalling leaves an unreadable settings file alone`() {
        Files.writeString(settingsFile, "{ broken")

        val response = post("uninstall-hooks")

        assertThat(response.statusCode()).isEqualTo(409)
        assertThat(Files.readString(settingsFile)).isEqualTo("{ broken")
    }

    companion object {
        private val claudeHome: Path = Files.createTempDirectory("ilgaemi-claude-home")
        private val ilgaemiHome: Path = Files.createTempDirectory("ilgaemi-home")
        private val settingsFile: Path = claudeHome.resolve("settings.json")

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.claude-settings") { settingsFile.toString() }
        }
    }
}
