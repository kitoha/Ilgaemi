package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import io.github.kitoha.ilgaemi.api.internal.HookSettingsInstaller
import io.github.kitoha.ilgaemi.api.internal.HookStatusWatcher
import io.github.kitoha.ilgaemi.shared.config.ConfigReloader
import io.github.kitoha.ilgaemi.shared.config.SetupUpdated
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@RecordApplicationEvents
class SetupEndpointTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var watcher: HookStatusWatcher

    @Autowired
    lateinit var reloader: ConfigReloader

    @Autowired
    lateinit var events: ApplicationEvents

    private val mapper = JsonMapper.builder().build()
    private val httpClient = HttpClient.newHttpClient()

    @BeforeEach
    fun freshSettings() {
        Files.deleteIfExists(hookFile)
        watcher.checkNow()
        events.clear()
    }

    private fun get(): JsonNode {
        val response = httpClient.send(
            HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/setup")).asDirector(port, ilgaemiHome).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(response.statusCode()).isEqualTo(200)
        return mapper.readTree(response.body())
    }

    private fun installHooks() = httpClient.send(
        HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/admin/install-hooks"))
            .asDirector(port, ilgaemiHome)
            .POST(HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    @Test
    fun `reports the daemon address, the registered projects and every missing hook before installing`() {
        val setup = get()

        assertThat(setup["daemon"]["port"].asInt()).isEqualTo(port)
        assertThat(setup["daemon"]["url"].asString()).isEqualTo("http://127.0.0.1:$port")
        assertThat(setup["config"]["path"].asString()).isEqualTo(configFile.toString())
        assertThat(setup["config"]["error"].isNull).isTrue()
        assertThat(setup["config"]["restartRequired"]).isEmpty()
        val projects = setup["projects"].toList()
        assertThat(projects).hasSize(2)
        assertThat(projects[0]["name"].asString()).isEqualTo("present")
        assertThat(projects[0]["problems"]).isEmpty()
        assertThat(projects[1]["name"].asString()).isEqualTo("ghost")
        assertThat(projects[1]["problems"].toString()).contains("root-missing", "vault-missing")
        assertThat(setup["hooks"]["installed"].asBoolean()).isFalse()
        assertThat(setup["hooks"]["missingEvents"]).hasSize(HookSettingsInstaller.EVENTS.size)
        assertThat(setup["hooks"]["settingsPath"].asString()).isEqualTo(hookFile.toString())
        assertThat(setup["hooks"]["bundles"].toList().map { it["id"].asString() }).containsExactly("record", "safety", "gate")
        assertThat(setup["hooks"]["bundles"][0]["required"].asBoolean()).isTrue()
        assertThat(setup["hooks"]["bundles"][2]["missingEvents"].toString()).isEqualTo("[\"Stop\"]")
    }

    @Test
    fun `reports hooks as installed after installing and as missing again once one is removed`() {
        assertThat(installHooks().statusCode()).isEqualTo(200)
        assertThat(get()["hooks"]["installed"].asBoolean()).isTrue()

        val stripped = mapper.readTree(Files.readString(hookFile))
        (stripped["hooks"] as tools.jackson.databind.node.ObjectNode).remove("Stop")
        Files.writeString(hookFile, mapper.writeValueAsString(stripped))

        val hooks = get()["hooks"]
        assertThat(hooks["installed"].asBoolean()).isFalse()
        assertThat(hooks["missingEvents"].toString()).isEqualTo("[\"Stop\"]")
    }

    @Test
    fun `a settings file that cannot be parsed is reported as an error`() {
        Files.writeString(hookFile, "{ broken")

        val hooks = get()["hooks"]

        assertThat(hooks["installed"].asBoolean()).isFalse()
        assertThat(hooks["error"].asString()).isNotBlank()
    }

    @Test
    fun `a hook that disappears from the settings file is announced once`() {
        installHooks()
        watcher.checkNow()
        events.clear()
        Files.writeString(hookFile, "{}")

        watcher.checkNow()
        watcher.checkNow()

        assertThat(events.stream(SetupUpdated::class.java).count()).isEqualTo(1)
    }

    @Test
    fun `installing the hooks is announced to connected screens as setup updated`() {
        val streamed = CompletableFuture.supplyAsync {
            val response = httpClient.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/stream")).asDirector(port, ilgaemiHome).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
            BufferedReader(InputStreamReader(response.body())).use { reader ->
                generateSequence { reader.readLine() }.first { it.replace(" ", "") == "event:setup.updated" }
            }
        }
        Thread.sleep(500)
        installHooks()
        watcher.checkNow()

        assertThat(streamed.get(5, TimeUnit.SECONDS).replace(" ", "")).isEqualTo("event:setup.updated")
    }

    @Test
    fun `saving the config file announces setup updated to connected screens`() {
        val streamed = CompletableFuture.supplyAsync {
            val response = httpClient.send(
                HttpRequest.newBuilder(URI("http://127.0.0.1:$port/api/stream")).asDirector(port, ilgaemiHome).GET().build(),
                HttpResponse.BodyHandlers.ofInputStream(),
            )
            BufferedReader(InputStreamReader(response.body())).use { reader ->
                generateSequence { reader.readLine() }.first { it.replace(" ", "") == "event:setup.updated" }
            }
        }
        Thread.sleep(500)
        Files.writeString(configFile, Files.readString(configFile) + "\n# edited\n")
        Files.setLastModifiedTime(configFile, FileTime.fromMillis(System.currentTimeMillis() + 10_000))
        reloader.checkNow()

        assertThat(streamed.get(5, TimeUnit.SECONDS).replace(" ", "")).isEqualTo("event:setup.updated")
    }

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-setup-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve("home"))
        private val globalSettings: Path = scratch.resolve("claude/settings.json")
        private val hookFile: Path = ilgaemiHome.resolve("claude-settings.json")
        private val configFile: Path = scratch.resolve("config.yml")
        private val presentRoot: Path = Files.createDirectories(scratch.resolve("present/vault").parent)

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            Files.createDirectories(presentRoot.resolve("vault"))
            Files.createDirectories(globalSettings.parent)
            Files.writeString(
                configFile,
                "ilgaemi:\n  projects:\n    - name: present\n      root: $presentRoot\n      vault: ${presentRoot.resolve("vault")}\n" +
                    "    - name: ghost\n      root: ${scratch.resolve("ghost")}\n      vault: ${scratch.resolve("ghost/vault")}\n",
            )
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.claude-settings") { globalSettings.toString() }
            registry.add("ilgaemi.config-file") { configFile.toString() }
            registry.add("ilgaemi.setup.watch-interval") { "1h" }
            registry.add("ilgaemi.projects[0].name") { "present" }
            registry.add("ilgaemi.projects[0].root") { presentRoot.toString() }
            registry.add("ilgaemi.projects[0].vault") { presentRoot.resolve("vault").toString() }
            registry.add("ilgaemi.projects[1].name") { "ghost" }
            registry.add("ilgaemi.projects[1].root") { scratch.resolve("ghost").toString() }
            registry.add("ilgaemi.projects[1].vault") { scratch.resolve("ghost/vault").toString() }
        }
    }
}
