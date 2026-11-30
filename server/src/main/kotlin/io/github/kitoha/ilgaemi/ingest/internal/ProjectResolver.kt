package io.github.kitoha.ilgaemi.ingest.internal

import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path

@Component
class ProjectResolver(private val properties: IlgaemiProperties) {

    fun projectIdFor(cwd: String): String? {
        val realCwd = realPathOf(cwd) ?: return null
        return properties.projects
            .mapNotNull { project -> realPathOf(project.root.toString())?.let { root -> project.name to root } }
            .filter { (_, root) -> realCwd.startsWith(root) }
            .maxByOrNull { (_, root) -> root.nameCount }
            ?.first
    }

    private fun realPathOf(raw: String): Path? =
        try {
            Path.of(raw).takeIf(Path::isAbsolute)?.toRealPath()
        } catch (invalid: InvalidPathException) {
            null
        } catch (missing: IOException) {
            null
        }
}
