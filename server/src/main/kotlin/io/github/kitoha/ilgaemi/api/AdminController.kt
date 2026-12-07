package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.api.internal.HookInstallResult
import io.github.kitoha.ilgaemi.api.internal.HookSettingsInstaller
import io.github.kitoha.ilgaemi.api.internal.UnreadableSettingsException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RestController
import java.net.URI

@RestController
class AdminController(private val hookSettingsInstaller: HookSettingsInstaller) {

    @PostMapping("/api/admin/install-hooks")
    fun installHooks(): InstallHooksResponse = hookSettingsInstaller.install().toResponse()

    @PostMapping("/api/admin/uninstall-hooks")
    fun uninstallHooks(): UninstallHooksResponse = hookSettingsInstaller.uninstall().let {
        UninstallHooksResponse(it.settingsPath.toString(), it.backupPath?.toString(), it.removed)
    }

    @ExceptionHandler(UnreadableSettingsException::class)
    fun settingsUnreadable(failure: UnreadableSettingsException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, failure.message ?: "settings file cannot be merged").apply {
            type = URI.create("/problems/settings-unreadable")
            title = "Claude settings file cannot be merged"
        }
}

data class InstallHooksResponse(
    val settingsPath: String,
    val backupPath: String?,
    val added: List<String>,
    val updated: List<String>,
)

data class UninstallHooksResponse(
    val settingsPath: String,
    val backupPath: String?,
    val removed: List<String>,
)

private fun HookInstallResult.toResponse() = InstallHooksResponse(
    settingsPath = settingsPath.toString(),
    backupPath = backupPath?.toString(),
    added = added,
    updated = updated,
)
