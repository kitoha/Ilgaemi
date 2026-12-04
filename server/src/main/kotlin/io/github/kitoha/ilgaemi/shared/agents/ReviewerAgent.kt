package io.github.kitoha.ilgaemi.shared.agents

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

class ReviewerAgent(agentsDirectory: Path) {

    val file: Path = agentsDirectory.resolve("$NAME.md")

    val definition: String by lazy {
        checkNotNull(ReviewerAgent::class.java.getResourceAsStream(DEFINITION_RESOURCE)) { "missing $DEFINITION_RESOURCE" }
            .use { it.readAllBytes().toString(Charsets.UTF_8) }
    }

    fun isInstalled(): Boolean = Files.isRegularFile(file)

    fun isCurrent(): Boolean = isInstalled() && readOrNull() == definition

    fun plannedChange(install: Boolean): AgentChange = when {
        install && !isInstalled() -> AgentChange.ADDED
        install && !isCurrent() -> AgentChange.UPDATED
        !install && isOurs() -> AgentChange.REMOVED
        else -> AgentChange.UNCHANGED
    }

    fun apply(install: Boolean): AgentChange {
        val change = plannedChange(install)
        when (change) {
            AgentChange.ADDED, AgentChange.UPDATED -> write()
            AgentChange.REMOVED -> Files.deleteIfExists(file)
            AgentChange.UNCHANGED -> Unit
        }
        return change
    }

    private fun isOurs(): Boolean {
        val lines = readOrNull()?.lines() ?: return false
        if (lines.firstOrNull()?.trim() != FRONTMATTER_FENCE) return false
        return lines.drop(1).takeWhile { it.trim() != FRONTMATTER_FENCE }.any { it.trim() == "name: $NAME" }
    }

    private fun readOrNull(): String? = try {
        Files.readString(file)
    } catch (unreadable: java.io.IOException) {
        null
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

        fun besideSettings(settingsPath: Path): ReviewerAgent =
            ReviewerAgent(settingsPath.toAbsolutePath().parent.resolve("agents"))
    }
}

enum class AgentChange(val code: String) {
    ADDED("added"),
    UPDATED("updated"),
    REMOVED("removed"),
    UNCHANGED("unchanged"),
}
