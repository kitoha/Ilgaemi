package io.github.kitoha.ilgaemi.git

import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

sealed interface GitFolder {
    data object Repository : GitFolder
    data object LinkedCheckout : GitFolder
    data class NotARepository(val enclosingRepository: Path?) : GitFolder
}

@Component
class GitFolders {

    fun inspect(folder: Path): GitFolder {
        val real = folder.toRealPath()
        val marker = real.resolve(MARKER)
        return when {
            Files.isRegularFile(marker.resolve(HEAD)) -> GitFolder.Repository
            Files.isRegularFile(marker) -> GitFolder.LinkedCheckout
            else -> GitFolder.NotARepository(
                generateSequence(real.parent) { it.parent }.firstOrNull { Files.exists(it.resolve(MARKER)) },
            )
        }
    }

    fun exclude(repository: Path, folder: Path): Boolean {
        val marker = repository.resolve(MARKER)
        if (!Files.isDirectory(marker)) return false
        val relative = repository.toRealPath().relativize(folder.toRealPath()).joinToString("/") { escaped(it.toString()) }
        val pattern = "/$relative/"
        val file = marker.resolve("info/exclude")
        val current = if (Files.exists(file)) Files.readString(file) else ""
        if (current.lineSequence().any { it.trimEnd('\r') == pattern }) return true
        Files.createDirectories(file.parent)
        val separator = if (current.isEmpty() || current.endsWith("\n")) "" else "\n"
        Files.writeString(file, "$current$separator$pattern\n")
        return true
    }

    private fun escaped(segment: String): String {
        val escaped = segment.replace(PATTERN_CHARACTERS) { "\\" + it.value }
        return if (escaped.endsWith(" ")) escaped.dropLast(1) + "\\ " else escaped
    }

    private companion object {
        const val MARKER = ".git"
        const val HEAD = "HEAD"
        val PATTERN_CHARACTERS = Regex("[\\\\*?\\[]")
    }
}
