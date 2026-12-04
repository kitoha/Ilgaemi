package io.github.kitoha.ilgaemi.api.internal

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

class HookBundleChoice(private val file: Path) {

    fun read(): Set<HookBundle> {
        val codes = try {
            Files.readAllLines(file)
        } catch (missing: IOException) {
            return HookBundle.ALL
        }
        val chosen = codes.mapNotNull { HookBundle.fromCode(it.trim()) }.toSet()
        if (chosen.isEmpty()) return HookBundle.ALL
        return chosen + HookBundle.entries.filter { it.required }
    }

    fun save(bundles: Set<HookBundle>) {
        Files.createDirectories(file.parent)
        val temp = Files.createTempFile(file.parent, ".${file.fileName}", ".ilgaemi-tmp")
        Files.writeString(temp, HookBundle.entries.filter { it in bundles }.joinToString("") { "${it.code}\n" })
        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
