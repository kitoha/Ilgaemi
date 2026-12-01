package io.github.kitoha.ilgaemi.api.internal

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper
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

    private fun installer(port: Int = 7420, token: String = "secret-token") =
        HookSettingsInstaller(settingsFile, port, token, clock, mapper)

    private fun settings(): JsonNode = mapper.readTree(Files.readString(settingsFile))

    private fun ilgaemiEntries(event: String): List<JsonNode> =
        settings()["hooks"][event].flatMap { group -> group["hooks"].toList() }
            .filter { it.get("url")?.asString()?.contains("/hooks/") == true }

    @Test
    fun `creates the settings file with every ilgaemi hook when none exists`() {
        val result = installer().install()

        assertThat(result.backupPath).isNull()
        assertThat(result.added).containsExactlyElementsOf(HookSettingsInstaller.EVENTS)
        HookSettingsInstaller.EVENTS.forEach { event ->
            val entries = ilgaemiEntries(event)
            assertThat(entries).hasSize(1)
            assertThat(entries[0]["type"].asString()).isEqualTo("http")
            assertThat(entries[0]["url"].asString()).isEqualTo("http://127.0.0.1:7420/hooks/$event")
            assertThat(entries[0]["headers"]["Authorization"].asString()).isEqualTo("Bearer secret-token")
            assertThat(entries[0]["headers"]["X-Ilgaemi-Task"].asString()).isEqualTo("\$ILGAEMI_TASK")
            assertThat(entries[0]["allowedEnvVars"].toString()).isEqualTo("[\"ILGAEMI_TASK\"]")
        }
    }

    @Test
    fun `keeps every existing hook and unrelated setting`() {
        Files.writeString(
            settingsFile,
            """
            {
              "model": "opus",
              "permissions": {"allow": ["Bash(ls)"]},
              "hooks": {
                "Stop": [{"hooks": [{"type": "command", "command": "afplay done.aiff"}]}],
                "PreToolUse": [{"matcher": "Bash", "hooks": [{"type": "command", "command": "lint.sh"}]}],
                "Notification": [{"hooks": [{"type": "command", "command": "notify.sh"}]}]
              }
            }
            """.trimIndent(),
        )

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
        HookSettingsInstaller.EVENTS.forEach { event ->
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

        HookSettingsInstaller(nested, 7420, "t", clock, mapper).install()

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
}
