package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.TaskId
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name

object NextTaskId {

    private val FILE_NAME_ID = Regex("^T(\\d{2,9})(?!\\d)")
    private val FRONTMATTER_ID = Regex("(?m)^id[ \t]*:[ \t]*[\"']?T(\\d{2,9})(?!\\d)")

    fun after(scan: VaultScanner.Scan, taskFiles: List<Path>): TaskId {
        val referenced = scan.tasks.flatMap { it.document.deps + it.document.id }.mapNotNull { it.value.drop(1).toIntOrNull() }
        val named = taskFiles.mapNotNull { FILE_NAME_ID.find(it.name)?.groupValues?.get(1)?.toInt() }
        val declaredByBrokenDocuments = taskFiles.mapNotNull(::declaredNumber)
        val highest = (referenced + named + declaredByBrokenDocuments).maxOrNull() ?: 0
        return TaskId.of("T" + (highest + 1).toString().padStart(2, '0'))
    }

    private fun declaredNumber(file: Path): Int? {
        val text = try {
            String(Files.readAllBytes(file), Charsets.UTF_8)
        } catch (unreadable: IOException) {
            return null
        }
        if (!text.startsWith("---")) return null
        val frontmatter = text.substringAfter('\n').substringBefore("\n---")
        return FRONTMATTER_ID.find(frontmatter)?.groupValues?.get(1)?.toInt()
    }
}
