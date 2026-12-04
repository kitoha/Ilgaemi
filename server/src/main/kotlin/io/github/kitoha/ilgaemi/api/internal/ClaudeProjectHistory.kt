package io.github.kitoha.ilgaemi.api.internal

import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.text.Normalizer
import kotlin.io.path.name

data class OpenedFolder(val path: Path, val lastOpenedAt: Long)

@Component
class ClaudeProjectHistory(
    @Value("\${ilgaemi.claude-projects:\${user.home}/.claude/projects}") private val historyRoot: Path,
) {

    fun openedFolders(): List<OpenedFolder> {
        val listings = mutableMapOf<Path, List<Path>>()
        return children(historyRoot)
            .filter(Files::isDirectory)
            .flatMap { entry ->
                val openedAt = lastOpenedAt(entry)
                decoded(entry.name, listings).map { OpenedFolder(it, openedAt) }
            }
            .sortedByDescending { it.lastOpenedAt }
            .distinctBy { it.path }
    }

    private fun decoded(encodedName: String, listings: MutableMap<Path, List<Path>>): List<Path> {
        if (!encodedName.startsWith(SEPARATOR)) return emptyList()
        val found = mutableListOf<Path>()
        fun descend(folder: Path, remaining: String) {
            listings.getOrPut(folder) { children(folder).filter(Files::isDirectory) }.forEach { child ->
                encodings(child.name).forEach { encoded ->
                    when {
                        remaining == encoded -> found.add(child)
                        remaining.startsWith(encoded + SEPARATOR) -> descend(child, remaining.substring(encoded.length + 1))
                    }
                }
            }
        }
        descend(Path.of("/"), encodedName.substring(1))
        return found
    }

    private fun encodings(name: String): Set<String> =
        listOf(Normalizer.Form.NFC, Normalizer.Form.NFD)
            .map { Normalizer.normalize(name, it).replace(NOT_KEPT, SEPARATOR) }
            .toSet()

    private fun lastOpenedAt(entry: Path): Long =
        (children(entry).filter { it.name.endsWith(SESSION_SUFFIX) } + entry).maxOf(::modifiedAt)

    private fun modifiedAt(path: Path): Long =
        try {
            Files.getLastModifiedTime(path).toMillis()
        } catch (gone: IOException) {
            0
        }

    private fun children(folder: Path): List<Path> =
        try {
            Files.list(folder).use { it.toList() }
        } catch (unreadable: IOException) {
            emptyList()
        }

    private companion object {
        const val SEPARATOR = "-"
        const val SESSION_SUFFIX = ".jsonl"
        val NOT_KEPT = Regex("[^A-Za-z0-9]")
    }
}
