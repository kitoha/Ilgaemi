package io.github.kitoha.ilgaemi.shared.agents

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Clock
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class ReviewerAgent(agentsDirectory: Path, private val clock: Clock) {

    val file: Path = agentsDirectory.resolve("$NAME.md")

    val definition: String by lazy {
        checkNotNull(ReviewerAgent::class.java.getResourceAsStream(DEFINITION_RESOURCE)) { "missing $DEFINITION_RESOURCE" }
            .use { it.readAllBytes().toString(Charsets.UTF_8) }
    }

    val occupiedMessage: String
        get() = "$file 는 일개미가 만든 검토 에이전트가 아니라서 덮지 않았어요. 이름을 바꾸거나 옮긴 뒤 다시 설치해 주세요."

    fun isInstalled(): Boolean = Files.isRegularFile(file)

    fun isCurrent(): Boolean = isInstalled() && readOrNull() == definition

    fun isOccupied(): Boolean = isInstalled() && !isOurs()

    fun plannedChange(install: Boolean): AgentChange = when {
        install && !isInstalled() -> AgentChange.ADDED
        install && isCurrent() -> AgentChange.UNCHANGED
        install && !isOurs() -> AgentChange.SKIPPED
        install -> AgentChange.UPDATED
        isOurs() -> AgentChange.REMOVED
        else -> AgentChange.UNCHANGED
    }

    fun apply(install: Boolean): AgentResult {
        val change = plannedChange(install)
        val backup = if (change == AgentChange.UPDATED || (change == AgentChange.REMOVED && !isCurrent())) backUp() else null
        when (change) {
            AgentChange.ADDED, AgentChange.UPDATED -> write()
            AgentChange.REMOVED -> Files.deleteIfExists(file)
            AgentChange.SKIPPED, AgentChange.UNCHANGED -> Unit
        }
        return AgentResult(change, backup)
    }

    private fun isOurs(): Boolean {
        val lines = readOrNull()?.lines() ?: return false
        if (lines.firstOrNull()?.trim() != FRONTMATTER_FENCE) return false
        return lines.drop(1).takeWhile { it.trim() != FRONTMATTER_FENCE }.any { it.trim() == "name: $NAME" }
    }

    private fun readOrNull(): String? = try {
        Files.readString(file)
    } catch (unreadable: IOException) {
        null
    }

    private fun backUp(): Path {
        val stamp = BACKUP_STAMP.format(clock.instant().atOffset(ZoneOffset.UTC))
        val backup = file.resolveSibling("${file.fileName}.ilgaemi-backup-$stamp")
        Files.copy(file, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
        return backup
    }

    private fun write() {
        val directory = file.toAbsolutePath().parent
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, ".${file.fileName}", ".ilgaemi-tmp")
        try {
            Files.writeString(temp, definition)
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    companion object {
        const val NAME = "ilgaemi-reviewer"
        private const val FRONTMATTER_FENCE = "---"
        private const val DEFINITION_RESOURCE = "/claude-agents/$NAME.md"
        private val BACKUP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")

        fun besideSettings(settingsPath: Path, clock: Clock): ReviewerAgent =
            ReviewerAgent(settingsPath.toAbsolutePath().parent.resolve("agents"), clock)
    }
}

data class AgentResult(val change: AgentChange, val backupPath: Path?)

enum class AgentChange(val code: String) {
    ADDED("added"),
    UPDATED("updated"),
    REMOVED("removed"),
    SKIPPED("skipped"),
    UNCHANGED("unchanged"),
}
