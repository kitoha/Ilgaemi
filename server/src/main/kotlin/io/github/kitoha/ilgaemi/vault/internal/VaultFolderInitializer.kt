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
        ClassPathResource(OVERVIEW_TEMPLATE).inputStream.use { Files.copy(it, vault.resolve(OVERVIEW_FILE)) }
        return true
    }

    private companion object {
        const val OVERVIEW_FILE = "00_개요.md"
        const val OVERVIEW_TEMPLATE = "vault-template/$OVERVIEW_FILE"
        val FOLDERS = listOf("설계", VaultScanner.TASKS_DIR, "일지", "회의")
    }
}
