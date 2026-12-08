package io.github.kitoha.ilgaemi.vault

import java.nio.file.Path

interface VaultFolders {

    fun prepare(vault: Path): Boolean

    fun isBlankOverview(file: Path): Boolean
}
