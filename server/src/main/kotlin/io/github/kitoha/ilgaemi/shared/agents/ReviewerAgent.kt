package io.github.kitoha.ilgaemi.shared.agents

import tools.jackson.databind.ObjectMapper
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Clock
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class ReviewerAgent(
    val file: Path,
    globalAgentsDirectory: Path?,
    private val clock: Clock,
    private val mapper: ObjectMapper,
) {

    private val globalFile: Path? = globalAgentsDirectory?.resolve("$NAME.md")

    private val markdown: String by lazy {
        checkNotNull(ReviewerAgent::class.java.getResourceAsStream(DEFINITION_RESOURCE)) { "missing $DEFINITION_RESOURCE" }
            .use { it.readAllBytes().toString(Charsets.UTF_8) }
    }

    val definition: String by lazy { mapper.writeValueAsString(agentsObject()) + "\n" }

    fun isInstalled(): Boolean = Files.isRegularFile(file)

    fun isCurrent(): Boolean = isInstalled() && readOrNull(file) == definition

    fun plannedChange(install: Boolean): AgentChange = when {
        install && !isInstalled() -> AgentChange.ADDED
        install && isCurrent() -> AgentChange.UNCHANGED
        install -> AgentChange.UPDATED
        isInstalled() -> AgentChange.REMOVED
        else -> AgentChange.UNCHANGED
    }

    fun apply(install: Boolean): AgentResult {
        removeGlobalCopy()
        val change = plannedChange(install)
        val backup = if (change == AgentChange.UPDATED || (change == AgentChange.REMOVED && !isCurrent())) backUp(file) else null
        when (change) {
            AgentChange.ADDED, AgentChange.UPDATED -> write()
            AgentChange.REMOVED -> Files.deleteIfExists(file)
            AgentChange.UNCHANGED -> Unit
        }
        return AgentResult(change, backup)
    }

    private fun removeGlobalCopy() {
        val global = globalFile ?: return
        val content = readOrNull(global) ?: return
        if (frontmatterFields(content)["name"] != NAME) return
        if (content != markdown) backUp(global)
        Files.deleteIfExists(global)
    }

    private fun agentsObject() = mapper.createObjectNode().apply {
        val fields = frontmatterFields(markdown)
        putObject(checkNotNull(fields["name"]) { "$DEFINITION_RESOURCE has no name" }).apply {
            put("description", checkNotNull(fields["description"]) { "$DEFINITION_RESOURCE has no description" })
            put("prompt", body(markdown))
            fields["model"]?.let { put("model", it) }
            fields["tools"]?.let { tools ->
                val list = putArray("tools")
                tools.split(",").map(String::trim).filter(String::isNotEmpty).forEach { list.add(it) }
            }
        }
    }

    private fun frontmatterFields(content: String): Map<String, String> {
        val lines = content.lines()
        if (lines.firstOrNull()?.trim() != FRONTMATTER_FENCE) return emptyMap()
        return lines.drop(1).takeWhile { it.trim() != FRONTMATTER_FENCE }
            .mapNotNull { line ->
                val separator = line.indexOf(':')
                if (separator < 0) null else line.substring(0, separator).trim() to line.substring(separator + 1).trim()
            }
            .toMap()
    }

    private fun body(content: String): String {
        val lines = content.lines()
        val closingFence = lines.drop(1).indexOfFirst { it.trim() == FRONTMATTER_FENCE } + 1
        return lines.drop(closingFence + 1).joinToString("\n").trim()
    }

    private fun readOrNull(path: Path): String? = try {
        Files.readString(path)
    } catch (unreadable: IOException) {
        null
    }

    private fun backUp(path: Path): Path {
        val stamp = BACKUP_STAMP.format(clock.instant().atOffset(ZoneOffset.UTC))
        val backup = path.resolveSibling("${path.fileName}.ilgaemi-backup-$stamp")
        Files.copy(path, backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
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
        const val AGENTS_FILE = "claude-agents.json"
        private const val FRONTMATTER_FENCE = "---"
        private const val DEFINITION_RESOURCE = "/claude-agents/$NAME.md"
        private val BACKUP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    }
}

data class AgentResult(val change: AgentChange, val backupPath: Path?)

enum class AgentChange(val code: String) {
    ADDED("added"),
    UPDATED("updated"),
    REMOVED("removed"),
    UNCHANGED("unchanged"),
}
