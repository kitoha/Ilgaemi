package io.github.kitoha.ilgaemi.vault.internal

import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class RebuildController(private val watcher: VaultWatcher) {

    @PostMapping("/api/admin/rebuild")
    fun rebuild(): VaultWatcher.RebuildResult = watcher.rebuild()
}
