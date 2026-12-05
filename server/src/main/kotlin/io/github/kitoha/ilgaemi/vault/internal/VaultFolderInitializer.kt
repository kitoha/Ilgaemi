package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.VaultFolders
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.name

@Component
class VaultFolderInitializer : VaultFolders {

    override fun prepare(vault: Path): Boolean {
        Files.createDirectories(vault)
        val isEmpty = Files.list(vault).use { entries -> entries.allMatch { it.name.startsWith(".") } }
        if (!isEmpty) return false
        FOLDERS.forEach { Files.createDirectories(vault.resolve(it)) }
        listOf(OVERVIEW_FILE, DIRECTION_TASK_FILE).forEach { copyTemplate(it, vault.resolve(it)) }
        return true
    }

    override fun isBlankOverview(file: Path): Boolean =
        Files.isRegularFile(file) &&
            Files.readAllBytes(file).contentEquals(template(OVERVIEW_FILE).use { it.readAllBytes() })

    private fun template(name: String) = ClassPathResource("$TEMPLATES/$name").inputStream

    private fun copyTemplate(name: String, target: Path) {
        template(name).use { Files.copy(it, target) }
    }

    private companion object {
        const val OVERVIEW_FILE = "00_개요.md"
        const val TEMPLATES = "vault-template"
        const val DIRECTION_TASK_FILE = "${VaultScanner.TASKS_DIR}/T01-방향-문서-초안.md"
        val FOLDERS = listOf("설계", VaultScanner.TASKS_DIR, "일지", "회의")
    }
}
