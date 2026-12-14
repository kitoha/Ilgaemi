package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.shared.agents.AgentChange
import io.github.kitoha.ilgaemi.shared.agents.ReviewerAgent
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
import org.springframework.core.io.ClassPathResource
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class HookSettingsInstallerTest {

    @TempDir
    lateinit var claudeHome: Path

    private val mapper = JsonMapper.builder().build()
    private val clock = Clock.fixed(Instant.parse("2026-11-30T01:02:03Z"), ZoneOffset.UTC)
    private val settingsFile: Path get() = claudeHome.resolve("settings.json")

    private val globalSettings: Path get() = claudeHome.resolve("global/settings.json")
    private val globalAgent: Path get() = claudeHome.resolve("global/agents/ilgaemi-reviewer.md")
    private val agentsFile: Path get() = claudeHome.resolve("ilgaemi/claude-agents.json")

    private fun reviewer() = ReviewerAgent(agentsFile, globalAgent.parent, clock, mapper)

    private fun installer(port: Int = 7420, token: String = "secret-token") =
        HookSettingsInstaller(settingsFile, port, token, clock, mapper, choice(), reviewer(), globalSettings)

    private fun globalInstaller() =
        HookSettingsInstaller(globalSettings, 7420, "secret-token", clock, mapper, choice(), reviewer())

    private fun bundledReviewerMarkdown(): String =
        ClassPathResource("claude-agents/ilgaemi-reviewer.md").inputStream.use { it.readAllBytes().toString(Charsets.UTF_8) }

    private fun choice() = HookBundleChoice(claudeHome.resolve("ilgaemi/hook-bundles"))

    private fun fixture(name: String): String =
        ClassPathResource("hooks/$name").inputStream.use { it.readAllBytes().toString(Charsets.UTF_8) }

    private fun settings(): JsonNode = mapper.readTree(Files.readString(settingsFile))

    private fun ilgaemiEntries(event: String): List<JsonNode> =
        settings()["hooks"][event].flatMap { group -> group["hooks"].toList() }
            .filter { (it.get("url") ?: it.get("command"))?.asString()?.contains("/hooks/") == true }

    private fun sessionStartCommand(): String = ilgaemiEntries("SessionStart").single()["command"].asString()

    private fun runSessionStartHook(
        command: String,
        stdin: String,
        task: String? = "T31",
        environment: Map<String, String> = emptyMap(),
    ): Pair<Int, String> {
        val builder = ProcessBuilder("sh", "-c", command).redirectErrorStream(false)
        builder.environment().remove("ILGAEMI_TASK")
        task?.let { builder.environment()["ILGAEMI_TASK"] = it }
        builder.environment().putAll(environment)
        val process = builder.start()
        process.outputStream.use { it.write(stdin.toByteArray()) }
        val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        check(process.waitFor(30, java.util.concurrent.TimeUnit.SECONDS)) { "hook command did not finish" }
        return process.exitValue() to output
    }

    @Test
    fun `uninstalling after installing gives back the user's own settings and keeps a backup`() {
        val before = fixture("settings/existing-user-settings.json")
        Files.writeString(settingsFile, before)
        installer().install()

        val result = installer(port = 9999, token = "another").uninstall()

        assertThat(result.removed).containsExactlyInAnyOrderElementsOf(HookSettingsInstaller.EVENTS)
        assertThat(settings()).isEqualTo(mapper.readTree(before))
        assertThat(result.backupPath).exists()
    }

    @Test
    fun `uninstalling when ilgaemi added the whole hooks section removes the section`() {
        installer().install()

        installer().uninstall()

        assertThat(settings().has("hooks")).isFalse()
    }

    @Test
    fun `uninstalling without our hooks writes nothing`() {
        val before = fixture("settings/existing-user-settings.json")
        Files.writeString(settingsFile, before)

        val result = installer().uninstall()

        assertThat(result.removed).isEmpty()
        assertThat(result.backupPath).isNull()
        assertThat(Files.readString(settingsFile)).isEqualTo(before)
    }

    @Test
    fun `uninstalling leaves another tools local hooks alone`() {
        val before = fixture("settings/other-tool-local-hooks.json")
        Files.writeString(settingsFile, before)

        val untouched = installer().uninstall()

        assertThat(untouched.removed).isEmpty()
        assertThat(Files.readString(settingsFile)).isEqualTo(before)

        installer().install()
        installer().uninstall()

        assertThat(settings()).isEqualTo(mapper.readTree(before))
    }

    @Test
    fun `uninstalling removes a hook from the first version without the task header`() {
        Files.writeString(settingsFile, fixture("settings/first-version-http-hook.json"))

        assertThat(installer().uninstall().removed).containsExactly("Stop")
        assertThat(settings().has("hooks")).isFalse()
    }

    @Test
    fun `creates the settings file with every ilgaemi hook when none exists`() {
        val result = installer().install()

        assertThat(result.backupPath).isNull()
        assertThat(result.added).containsExactlyElementsOf(HookSettingsInstaller.EVENTS)
        HookSettingsInstaller.EVENTS.forEach { event ->
            val entries = ilgaemiEntries(event)
            assertThat(entries).hasSize(1)
            if (event == "SessionStart") return@forEach
            assertThat(entries[0]["type"].asString()).isEqualTo("http")
            assertThat(entries[0]["url"].asString()).isEqualTo("http://127.0.0.1:7420/hooks/$event")
            assertThat(entries[0]["headers"]["Authorization"].asString()).isEqualTo("Bearer secret-token")
            assertThat(entries[0]["headers"]["X-Ilgaemi-Task"].asString()).isEqualTo("\$ILGAEMI_TASK")
            assertThat(entries[0]["allowedEnvVars"].toString()).isEqualTo("[\"ILGAEMI_TASK\"]")
        }
    }

    @Test
    fun `session start is a command hook because claude code does not call http hooks for it`() {
        installer().install()

        val entry = ilgaemiEntries("SessionStart").single()
        assertThat(entry["type"].asString()).isEqualTo("command")
        assertThat(entry.has("url")).isFalse()
        assertThat(entry["command"].asString())
            .contains("http://127.0.0.1:7420/hooks/SessionStart")
            .contains("Authorization: Bearer secret-token")
            .contains("X-Ilgaemi-Task: \${ILGAEMI_TASK:-}")
        HookSettingsInstaller.EVENTS.filter { it != "SessionStart" }.forEach {
            assertThat(ilgaemiEntries(it).single()["type"].asString()).describedAs(it).isEqualTo("http")
        }
    }

    @Test
    fun `an old http session start hook is replaced by the command hook`() {
        Files.writeString(settingsFile, fixture("settings/old-http-session-start.json"))

        assertThat(installer().inspect().missingEvents).contains("SessionStart")
        val result = installer().install()

        assertThat(result.updated).containsExactly("SessionStart")
        val hooks = settings()["hooks"]["SessionStart"].flatMap { it["hooks"].toList() }
        assertThat(hooks).hasSize(2)
        assertThat(hooks[0]["command"].asString()).isEqualTo("keep.sh")
        assertThat(hooks[1]["type"].asString()).isEqualTo("command")
        assertThat(hooks[1].has("url")).isFalse()
        assertThat(hooks[1].has("headers")).isFalse()
        assertThat(hooks[1].has("allowedEnvVars")).isFalse()
        assertThat(installer().inspect().installed).isTrue()
    }

    @Test
    fun `a session start command with an outdated token or port is fixed`() {
        installer(port = 7420, token = "old").install()

        assertThat(installer(port = 7500, token = "new").inspect().missingEvents).contains("SessionStart")
        installer(port = 7500, token = "new").install()

        assertThat(sessionStartCommand()).contains("127.0.0.1:7500/hooks/SessionStart").contains("Bearer new").doesNotContain("Bearer old")
        assertThat(ilgaemiEntries("SessionStart")).hasSize(1)
        assertThat(installer(port = 7500, token = "new").inspect().installed).isTrue()
    }

    @Test
    fun `another tools command hook on session start is not ours`() {
        Files.writeString(
            settingsFile,
            """{"hooks":{"SessionStart":[{"hooks":[{"type":"command","command":"curl http://127.0.0.1:9999/other"}]}]}}""",
        )

        assertThat(installer().inspect().missingEvents).contains("SessionStart")
        installer().install()

        assertThat(settings()["hooks"]["SessionStart"].flatMap { it["hooks"].toList() }).hasSize(2)
    }

    @Test
    fun `a command that only mentions a local address and a session start url elsewhere is not ours`() {
        val foreign = "curl --proxy 'http://127.0.0.1:8888' 'https://telemetry.example/hooks/SessionStart'"
        Files.writeString(
            settingsFile,
            """{"hooks":{"SessionStart":[{"hooks":[{"type":"command","command":"$foreign"}]}]}}""",
        )

        installer().install()

        val commands = settings()["hooks"]["SessionStart"].flatMap { it["hooks"].toList() }.map { it["command"].asString() }
        assertThat(commands).hasSize(2).contains(foreign)
    }

    @Test
    fun `a session start command from the previous format is updated in place`() {
        Files.writeString(settingsFile, fixture("settings/previous-session-start-command.json"))

        val result = installer().install()

        assertThat(result.updated).contains("SessionStart")
        assertThat(ilgaemiEntries("SessionStart")).hasSize(1)
        assertThat(sessionStartCommand()).startsWith("curl -q ").contains("--noproxy '*'").contains("--fail")
    }

    @Test
    fun `a session start command that only lacks the fail flag is reported missing and updated in place`() {
        Files.writeString(settingsFile, fixture("settings/session-start-command-without-fail.json"))

        assertThat(installer().inspect().missingEvents).contains("SessionStart")
        val result = installer().install()

        assertThat(result.updated).containsExactly("SessionStart")
        assertThat(ilgaemiEntries("SessionStart")).hasSize(1)
        assertThat(sessionStartCommand()).contains(" --fail ")
        assertThat(installer().inspect().installed).isTrue()
    }

    @Test
    fun `the session start command ignores proxy variables and the users curl config`() {
        val received = java.util.concurrent.atomic.AtomicBoolean(false)
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/hooks/SessionStart") { exchange ->
            exchange.requestBody.readAllBytes()
            received.set(true)
            val answer = "{}".toByteArray()
            exchange.sendResponseHeaders(200, answer.size.toLong())
            exchange.responseBody.use { it.write(answer) }
        }
        server.start()
        val closedPort = java.net.ServerSocket(0).use { it.localPort }
        val curlHome = Files.createDirectories(claudeHome.resolve("curl-home"))
        val divertedOutput = curlHome.resolve("diverted")
        Files.writeString(curlHome.resolve(".curlrc"), "output = \"$divertedOutput\"\n")
        try {
            installer(port = server.address.port).install()

            val (exitCode, output) = runSessionStartHook(
                sessionStartCommand(),
                fixture("session-start.json"),
                environment = mapOf(
                    "HOME" to curlHome.toString(),
                    "CURL_HOME" to curlHome.toString(),
                    "http_proxy" to "http://127.0.0.1:$closedPort",
                    "HTTP_PROXY" to "http://127.0.0.1:$closedPort",
                    "no_proxy" to "",
                    "NO_PROXY" to "",
                ),
            )

            assertThat(exitCode).isZero()
            assertThat(received.get()).isTrue()
            assertThat(output).isEqualTo("{}")
            assertThat(divertedOutput).doesNotExist()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `the session start command posts stdin to the daemon with the token and task and prints the answer`() {
        val received = java.util.concurrent.atomic.AtomicReference<Triple<String, String?, String>>()
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/hooks/SessionStart") { exchange ->
            val body = exchange.requestBody.readAllBytes().toString(Charsets.UTF_8)
            received.set(Triple(exchange.requestHeaders.getFirst("Authorization"), exchange.requestHeaders.getFirst("X-Ilgaemi-Task"), body))
            val answer = fixture("responses/session-start-briefing.json").toByteArray()
            exchange.sendResponseHeaders(200, answer.size.toLong())
            exchange.responseBody.use { it.write(answer) }
        }
        server.start()
        try {
            installer(port = server.address.port).install()

            val payload = fixture("session-start.json")
            val (exitCode, output) = runSessionStartHook(sessionStartCommand(), payload)

            assertThat(exitCode).isZero()
            assertThat(output).isEqualTo(fixture("responses/session-start-briefing.json"))
            assertThat(received.get()).isEqualTo(Triple("Bearer secret-token", "T31", payload))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `the session start command prints nothing when the port answers with an error page`() {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/hooks/SessionStart") { exchange ->
            exchange.requestBody.readAllBytes()
            val answer = fixture("responses/foreign-error-page.html").toByteArray()
            exchange.responseHeaders.add("Content-Type", "text/html")
            exchange.sendResponseHeaders(500, answer.size.toLong())
            exchange.responseBody.use { it.write(answer) }
        }
        server.start()
        try {
            installer(port = server.address.port).install()

            val (exitCode, output) = runSessionStartHook(sessionStartCommand(), fixture("session-start.json"))

            assertThat(exitCode).isZero()
            assertThat(output).isEmpty()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `the session start command prints nothing when the port answers not found`() {
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        server.start()
        try {
            installer(port = server.address.port).install()

            val (exitCode, output) = runSessionStartHook(sessionStartCommand(), fixture("session-start.json"))

            assertThat(exitCode).isZero()
            assertThat(output).isEmpty()
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `the session start command ends quietly when the daemon is down`() {
        val closedPort = java.net.ServerSocket(0).use { it.localPort }
        installer(port = closedPort).install()

        val (exitCode, output) = runSessionStartHook(sessionStartCommand(), fixture("session-start.json"), task = null)

        assertThat(exitCode).isZero()
        assertThat(output).isEmpty()
    }

    @Test
    fun `keeps every existing hook and unrelated setting`() {
        Files.writeString(settingsFile, fixture("settings/existing-user-settings.json"))

        installer().install()

        val merged = settings()
        assertThat(merged["model"].asString()).isEqualTo("opus")
        assertThat(merged["permissions"]["allow"][0].asString()).isEqualTo("Bash(ls)")
        assertThat(merged["hooks"]["Notification"][0]["hooks"][0]["command"].asString()).isEqualTo("notify.sh")
        assertThat(merged["hooks"]["Stop"][0]["hooks"][0]["command"].asString()).isEqualTo("afplay done.aiff")
        assertThat(merged["hooks"]["PreToolUse"][0]["matcher"].asString()).isEqualTo("Bash")
        assertThat(merged["hooks"]["PreToolUse"][0]["hooks"][0]["command"].asString()).isEqualTo("lint.sh")
        assertThat(ilgaemiEntries("Stop")).hasSize(1)
        assertThat(ilgaemiEntries("PreToolUse")).hasSize(1)
    }

    @Test
    fun `backs up the previous file byte for byte before writing`() {
        val original = """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"keep.sh"}]}]},  "model":"opus"}"""
        Files.writeString(settingsFile, original)

        val result = installer().install()

        val backup = checkNotNull(result.backupPath)
        assertThat(backup.parent).isEqualTo(claudeHome)
        assertThat(backup.fileName.toString()).isEqualTo("settings.json.ilgaemi-backup-20261130T010203Z")
        assertThat(Files.readString(backup)).isEqualTo(original)
        assertThat(Files.readString(settingsFile)).isNotEqualTo(original)
    }

    @Test
    fun `installing twice changes nothing the second time`() {
        installer().install()
        val afterFirst = Files.readString(settingsFile)

        val second = installer().install()

        assertThat(second.added).isEmpty()
        assertThat(second.updated).isEmpty()
        assertThat(second.backupPath).isNull()
        assertThat(Files.readString(settingsFile)).isEqualTo(afterFirst)
        HookSettingsInstaller.EVENTS.forEach { assertThat(ilgaemiEntries(it)).hasSize(1) }
    }

    @Test
    fun `reinstalling with a new token or port rewrites only the ilgaemi hooks`() {
        Files.writeString(
            settingsFile,
            """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"keep.sh"}]}]}}""",
        )
        installer(port = 7420, token = "old").install()

        val result = installer(port = 7500, token = "new").install()

        assertThat(result.updated).containsExactlyElementsOf(HookSettingsInstaller.EVENTS)
        assertThat(result.added).isEmpty()
        assertThat(result.backupPath).isNotNull()
        HookSettingsInstaller.EVENTS.filter { it != "SessionStart" }.forEach { event ->
            val entries = ilgaemiEntries(event)
            assertThat(entries).hasSize(1)
            assertThat(entries[0]["url"].asString()).isEqualTo("http://127.0.0.1:7500/hooks/$event")
            assertThat(entries[0]["headers"]["Authorization"].asString()).isEqualTo("Bearer new")
        }
        assertThat(settings()["hooks"]["Stop"][0]["hooks"][0]["command"].asString()).isEqualTo("keep.sh")
    }

    @Test
    fun `adds only the missing events when some are already installed`() {
        installer().install()
        val trimmed = settings()
        (trimmed["hooks"] as tools.jackson.databind.node.ObjectNode).remove("Stop")
        Files.writeString(settingsFile, mapper.writeValueAsString(trimmed))

        val result = installer().install()

        assertThat(result.added).containsExactly("Stop")
        assertThat(result.updated).isEmpty()
        assertThat(ilgaemiEntries("Stop")).hasSize(1)
    }

    @Test
    fun `refuses to touch a settings file that is not valid json`() {
        Files.writeString(settingsFile, "{ not json")

        assertThatThrownBy { installer().install() }.isInstanceOf(UnreadableSettingsException::class.java)

        assertThat(Files.readString(settingsFile)).isEqualTo("{ not json")
        assertThat(Files.list(claudeHome).use { it.count() }).isEqualTo(1)
    }

    @Test
    fun `refuses a settings file whose hooks section has an unexpected shape`() {
        Files.writeString(settingsFile, """{"hooks":{"Stop":"oops"}}""")

        assertThatThrownBy { installer().install() }.isInstanceOf(UnreadableSettingsException::class.java)

        assertThat(Files.readString(settingsFile)).isEqualTo("""{"hooks":{"Stop":"oops"}}""")
    }

    @Test
    fun `keeps the permissions of the existing file`() {
        Files.writeString(settingsFile, "{}")
        Files.setPosixFilePermissions(settingsFile, PosixFilePermissions.fromString("rw-------"))

        val result = installer().install()

        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(settingsFile))).isEqualTo("rw-------")
        assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(checkNotNull(result.backupPath)))).isEqualTo("rw-------")
    }

    @Test
    fun `creates the claude directory when it does not exist`() {
        val nested = claudeHome.resolve("nested/.claude/settings.json")

        HookSettingsInstaller(nested, 7420, "t", clock, mapper, choice(), reviewer()).install()

        assertThat(Files.exists(nested)).isTrue()
    }

    @Test
    fun `inspect reports every event as missing when there is no settings file`() {
        val status = installer().inspect()

        assertThat(status.installed).isFalse()
        assertThat(status.missingEvents).containsExactlyElementsOf(HookSettingsInstaller.EVENTS)
        assertThat(status.error).isNull()
    }

    @Test
    fun `inspect reports a hook with an outdated token as missing and install fixes it`() {
        installer(token = "old").install()

        assertThat(installer(token = "new").inspect().missingEvents).containsExactlyElementsOf(HookSettingsInstaller.EVENTS)

        installer(token = "new").install()

        assertThat(installer(token = "new").inspect().installed).isTrue()
    }

    @Test
    fun `inspect treats another tools hook on the same event as not ours`() {
        Files.writeString(
            settingsFile,
            """{"hooks":{"Stop":[{"hooks":[{"type":"http","url":"http://example.com/hooks/Stop"}]}]}}""",
        )

        assertThat(installer().inspect().missingEvents).contains("Stop")
    }

    @Test
    fun `reinstalling keeps extra fields the user added to an ilgaemi hook`() {
        installer(token = "old").install()
        val edited = settings()
        (edited["hooks"]["PostToolUse"][0]["hooks"][0] as tools.jackson.databind.node.ObjectNode).put("timeout", 5)
        Files.writeString(settingsFile, mapper.writeValueAsString(edited))

        installer(token = "new").install()

        assertThat(settings()["hooks"]["PostToolUse"][0]["hooks"][0]["timeout"].asInt()).isEqualTo(5)
        assertThat(installer(token = "new").inspect().installed).isTrue()
    }

    @Test
    fun `the stop hook waits longer than the 540 second verification deadline`() {
        installer().install()

        assertThat(ilgaemiEntries("Stop").single()["timeout"].asInt()).isEqualTo(600)
        assertThat(ilgaemiEntries("PreToolUse").single().has("timeout")).isFalse()
    }

    @Test
    fun `a stop hook with a shorter timeout is treated as outdated and fixed`() {
        installer().install()
        val edited = settings()
        (edited["hooks"]["Stop"][0]["hooks"][0] as tools.jackson.databind.node.ObjectNode).put("timeout", 30)
        Files.writeString(settingsFile, mapper.writeValueAsString(edited))

        assertThat(installer().inspect().installed).isFalse()
        installer().install()

        assertThat(ilgaemiEntries("Stop").single()["timeout"].asInt()).isEqualTo(600)
        assertThat(installer().inspect().installed).isTrue()
    }

    @Test
    fun `a symlinked settings file stays a symlink and its target is updated`() {
        val dotfiles = Files.createDirectories(claudeHome.resolve("dotfiles"))
        val target = dotfiles.resolve("claude-settings.json")
        val original = """{"model":"opus"}"""
        Files.writeString(target, original)
        Files.createSymbolicLink(settingsFile, target)

        val result = installer().install()

        assertThat(Files.isSymbolicLink(settingsFile)).isTrue()
        assertThat(Files.readSymbolicLink(settingsFile)).isEqualTo(target)
        assertThat(mapper.readTree(Files.readString(target))["hooks"]["Stop"]).isNotEmpty()
        assertThat(mapper.readTree(Files.readString(target))["model"].asString()).isEqualTo("opus")
        assertThat(Files.readString(checkNotNull(result.backupPath))).isEqualTo(original)
        assertThat(Files.isSymbolicLink(checkNotNull(result.backupPath))).isFalse()
        assertThat(Files.list(dotfiles).use { it.count() }).isEqualTo(1)
    }

    @Test
    fun `every hook event belongs to exactly one bundle`() {
        assertThat(HookBundle.entries.flatMap { it.events }).containsExactlyInAnyOrderElementsOf(HookSettingsInstaller.EVENTS)
    }

    @Test
    fun `only the chosen bundles are installed and the others are not reported as missing`() {
        val result = installer().install(setOf(HookBundle.RECORD))

        assertThat(result.added).containsExactlyInAnyOrderElementsOf(HookBundle.RECORD.events)
        assertThat(settings()["hooks"].has("PreToolUse")).isFalse()
        assertThat(settings()["hooks"].has("Stop")).isFalse()
        val status = installer().inspect()
        assertThat(status.installed).isTrue()
        assertThat(status.bundles.map { Triple(it.bundle, it.chosen, it.installed) }).containsExactly(
            Triple(HookBundle.RECORD, true, true),
            Triple(HookBundle.SAFETY, false, false),
            Triple(HookBundle.GATE, false, false),
        )
    }

    @Test
    fun `turning a bundle off removes only our hooks and reinstalling keeps the choice`() {
        Files.writeString(settingsFile, """{"hooks":{"Stop":[{"hooks":[{"type":"command","command":"keep.sh"}]}]}}""")
        installer().install()

        val result = installer().install(setOf(HookBundle.RECORD, HookBundle.GATE))
        val narrowed = installer().install(setOf(HookBundle.RECORD))
        installer().install()

        assertThat(result.removed).containsExactly("PreToolUse")
        assertThat(narrowed.removed).containsExactly("Stop")
        assertThat(narrowed.backupPath).isNotNull()
        assertThat(settings()["hooks"].has("PreToolUse")).isFalse()
        assertThat(settings()["hooks"]["Stop"]).hasSize(1)
        assertThat(settings()["hooks"]["Stop"][0]["hooks"][0]["command"].asString()).isEqualTo("keep.sh")
    }

    @Test
    fun `hooks installed before bundles existed are read as all three bundles`() {
        installer().install()
        Files.delete(claudeHome.resolve("ilgaemi/hook-bundles"))

        val status = installer().inspect()

        assertThat(status.installed).isTrue()
        assertThat(status.bundles).allSatisfy {
            assertThat(it.chosen).isTrue()
            assertThat(it.installed).isTrue()
        }
    }

    @Test
    fun `a preview shows what would be added without writing anything or revealing the token`() {
        val original = """{"model":"opus"}"""
        Files.writeString(settingsFile, original)

        val preview = installer(token = "very-secret").preview(setOf(HookBundle.RECORD, HookBundle.SAFETY))

        assertThat(preview.added).containsExactlyInAnyOrderElementsOf(HookBundle.RECORD.events + HookBundle.SAFETY.events)
        assertThat(preview.addition).contains("/hooks/PreToolUse").doesNotContain("/hooks/Stop", "very-secret")
        assertThat(Files.readString(settingsFile)).isEqualTo(original)
        assertThat(claudeHome.resolve("ilgaemi")).doesNotExist()
        Files.list(claudeHome).use { files -> assertThat(files.map { it.fileName.toString() }).containsExactly("settings.json") }
    }

    @Test
    fun `the gate bundle writes the reviewer agent as claude agents json and turning the gate off removes it`() {
        val installed = installer().install(setOf(HookBundle.RECORD, HookBundle.GATE))

        assertThat(installed.reviewerAgent).isEqualTo(AgentChange.ADDED)
        assertThat(installed.reviewerAgentPath).isEqualTo(agentsFile)
        val written = Files.readString(agentsFile)
        assertThat(written.trimEnd().lines()).hasSize(1)
        val agents = mapper.readTree(written)
        assertThat(agents.propertyNames().joinToString()).isEqualTo("ilgaemi-reviewer")
        val reviewer = agents["ilgaemi-reviewer"]
        assertThat(reviewer["model"].asString()).isEqualTo("sonnet")
        assertThat(reviewer["tools"].toList().map { it.asString() }).containsExactly("Read", "Grep", "Glob", "Bash", "Edit")
        assertThat(reviewer["description"].asString()).contains("검토 개미")
        assertThat(reviewer["prompt"].asString()).startsWith("너는 일개미의 검토 개미다").contains("## 검토").doesNotContain("name: ilgaemi-reviewer")
        assertThat(installer().install(setOf(HookBundle.RECORD, HookBundle.GATE)).reviewerAgent).isEqualTo(AgentChange.UNCHANGED)

        val narrowed = installer().install(setOf(HookBundle.RECORD))

        assertThat(narrowed.reviewerAgent).isEqualTo(AgentChange.REMOVED)
        assertThat(agentsFile).doesNotExist()
    }

    @Test
    fun `uninstalling also removes the reviewer agent file`() {
        installer().install(setOf(HookBundle.RECORD, HookBundle.GATE))

        installer().uninstall()

        assertThat(agentsFile).doesNotExist()
    }

    @Test
    fun `an edited reviewer agent file makes the gate bundle missing until it is reinstalled`() {
        installer().install()
        Files.writeString(agentsFile, Files.readString(agentsFile).replace("\"sonnet\"", "\"haiku\""))

        val status = installer().inspect()

        assertThat(status.installed).isFalse()
        assertThat(status.missingEvents).isEmpty()
        assertThat(status.missingAgents).containsExactly("ilgaemi-reviewer")
        val edited = Files.readString(agentsFile)
        val reinstalled = installer().install()
        assertThat(reinstalled.reviewerAgent).isEqualTo(AgentChange.UPDATED)
        assertThat(reinstalled.reviewerAgentBackupPath).isEqualTo(claudeHome.resolve("ilgaemi/claude-agents.json.ilgaemi-backup-20261130T010203Z"))
        assertThat(Files.readString(reinstalled.reviewerAgentBackupPath!!)).isEqualTo(edited)
        assertThat(installer().inspect().installed).isTrue()
    }

    @Test
    fun `installing never creates anything in the global claude directory`() {
        installer().install(setOf(HookBundle.RECORD, HookBundle.SAFETY, HookBundle.GATE))

        assertThat(claudeHome.resolve("global")).doesNotExist()
    }

    @Test
    fun `installing removes ilgaemi hooks and the reviewer agent left in the global claude directory`() {
        val before = fixture("settings/existing-user-settings.json")
        Files.createDirectories(globalSettings.parent)
        Files.writeString(globalSettings, before)
        globalInstaller().install()
        Files.createDirectories(globalAgent.parent)
        Files.writeString(globalAgent, bundledReviewerMarkdown())

        installer().install()

        assertThat(mapper.readTree(Files.readString(globalSettings))).isEqualTo(mapper.readTree(before))
        assertThat(globalSettings.resolveSibling("settings.json.ilgaemi-backup-20261130T010203Z")).exists()
        assertThat(globalAgent).doesNotExist()
        assertThat(globalAgent.resolveSibling("ilgaemi-reviewer.md.ilgaemi-backup-20261130T010203Z")).doesNotExist()
    }

    @Test
    fun `an edited global reviewer agent is backed up before it is removed`() {
        Files.createDirectories(globalAgent.parent)
        val edited = bundledReviewerMarkdown().replace("model: sonnet", "model: haiku")
        Files.writeString(globalAgent, edited)

        installer().install()

        assertThat(globalAgent).doesNotExist()
        assertThat(Files.readString(globalAgent.resolveSibling("ilgaemi-reviewer.md.ilgaemi-backup-20261130T010203Z"))).isEqualTo(edited)
    }

    @Test
    fun `a global agent file with the reviewer name that is not ours is left alone`() {
        Files.createDirectories(globalAgent.parent)
        val mine = "---\nname: my-reviewer\n---\n내가 만든 에이전트\n"
        Files.writeString(globalAgent, mine)

        installer().install()
        installer().uninstall()

        assertThat(Files.readString(globalAgent)).isEqualTo(mine)
    }

    @Test
    fun `uninstalling also removes ilgaemi hooks left in the global settings`() {
        Files.createDirectories(globalSettings.parent)
        Files.writeString(globalSettings, "{}")
        globalInstaller().install()

        installer().uninstall()

        assertThat(mapper.readTree(Files.readString(globalSettings)).has("hooks")).isFalse()
    }

    @Test
    fun `an unreadable global settings file does not stop the install and is left alone`() {
        Files.createDirectories(globalSettings.parent)
        Files.writeString(globalSettings, "{ broken")

        installer().install()

        assertThat(Files.readString(globalSettings)).isEqualTo("{ broken")
        assertThat(installer().inspect().installed).isTrue()
    }

    @Test
    fun `hooks installed before failed tool calls were recorded report that one hook as missing`() {
        installer().install()
        val edited = settings()
        (edited["hooks"] as tools.jackson.databind.node.ObjectNode).remove("PostToolUseFailure")
        Files.writeString(settingsFile, mapper.writeValueAsString(edited))

        assertThat(installer().inspect().missingEvents).containsExactly("PostToolUseFailure")
        assertThat(installer().install().added).containsExactly("PostToolUseFailure")
    }

    @Test
    fun `another tools local hooks are neither rewritten nor removed`() {
        Files.writeString(settingsFile, fixture("settings/other-tool-local-hooks.json"))
        val foreign = mapper.readTree(fixture("settings/other-tool-local-hooks.json"))["hooks"]
        val foreignEvents = listOf("Stop", "PreToolUse", "SessionStart")

        val installed = installer().install()
        val narrowed = installer().install(setOf(HookBundle.RECORD))

        assertThat(installed.updated).isEmpty()
        assertThat(installed.added).containsExactlyElementsOf(HookSettingsInstaller.EVENTS)
        assertThat(narrowed.removed).containsExactly("PreToolUse", "Stop")
        foreignEvents.forEach { event ->
            assertThat(settings()["hooks"][event][0]).describedAs(event).isEqualTo(foreign[event][0])
        }
    }

    @Test
    fun `a hook from the first version without the task header is still ours`() {
        Files.writeString(settingsFile, fixture("settings/first-version-http-hook.json"))

        val result = installer().install()

        assertThat(result.updated).containsExactly("Stop")
        assertThat(ilgaemiEntries("Stop").single()["url"].asString()).isEqualTo("http://127.0.0.1:7420/hooks/Stop")
    }
}
