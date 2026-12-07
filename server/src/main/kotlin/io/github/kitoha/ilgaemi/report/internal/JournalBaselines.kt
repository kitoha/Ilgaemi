package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

@Component
class JournalBaselines(private val properties: IlgaemiProperties) {

    fun read(projectId: String, date: String): String? =
        file(projectId, date).takeIf { Files.isRegularFile(it) }?.let { Files.readString(it) }

    fun save(projectId: String, date: String, content: String) {
        val target = file(projectId, date)
        Files.createDirectories(target.parent)
        Files.writeString(target, content)
    }

    private fun file(projectId: String, date: String): Path =
        properties.home.resolve("journal").resolve(folderName(projectId)).resolve("$date.md")

    private fun folderName(projectId: String): String =
        projectId.replace(Regex("[^\\p{L}\\p{N}._-]"), "_").let { if (it.startsWith(".")) "_$it" else it }
}
