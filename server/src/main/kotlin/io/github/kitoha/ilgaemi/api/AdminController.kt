package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.api.internal.HookBundle
import io.github.kitoha.ilgaemi.api.internal.HookSettingsInstaller
import io.github.kitoha.ilgaemi.api.internal.UnreadableSettingsException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.net.URI

@RestController
class AdminController(private val hookSettingsInstaller: HookSettingsInstaller) {

    @PostMapping("/api/admin/install-hooks")
    fun installHooks(@RequestBody(required = false) request: InstallHooksRequest?): InstallHooksResponse {
        val result = hookSettingsInstaller.install(chosen(request))
        return InstallHooksResponse(
            settingsPath = result.settingsPath.toString(),
            backupPath = result.backupPath?.toString(),
            bundles = codes(result.bundles),
            added = result.added,
            updated = result.updated,
            removed = result.removed,
            reviewerAgentPath = result.reviewerAgentPath.toString(),
            reviewerAgent = result.reviewerAgent.code,
            reviewerAgentBackupPath = result.reviewerAgentBackupPath?.toString(),
            reviewerAgentProblem = result.reviewerAgentProblem,
        )
    }

    @PostMapping("/api/admin/install-hooks/preview")
    fun previewHooks(@RequestBody(required = false) request: InstallHooksRequest?): HooksPreviewResponse {
        val preview = hookSettingsInstaller.preview(chosen(request))
        return HooksPreviewResponse(
            settingsPath = preview.settingsPath.toString(),
            bundles = codes(preview.bundles),
            added = preview.added,
            updated = preview.updated,
            removed = preview.removed,
            addition = preview.addition,
            reviewerAgentPath = preview.reviewerAgentPath.toString(),
            reviewerAgent = preview.reviewerAgent.code,
            reviewerAgentProblem = preview.reviewerAgentProblem,
        )
    }

    private fun chosen(request: InstallHooksRequest?): Set<HookBundle>? {
        val codes = request?.bundles ?: return null
        val bundles = codes.map { code ->
            HookBundle.fromCode(code) ?: throw InvalidHookBundlesException(
                "/problems/invalid-request",
                "묶음은 ${HookBundle.entries.joinToString(", ") { it.code }} 중에서 골라요: '$code'",
            )
        }.toSet()
        if (HookBundle.entries.any { it.required && it !in bundles }) {
            throw InvalidHookBundlesException(
                "/problems/record-bundle-required",
                "기록 묶음은 뺄 수 없어요. 다른 묶음은 기록이 있어야 동작해요",
            )
        }
        return bundles
    }

    private fun codes(bundles: Set<HookBundle>): List<String> = HookBundle.entries.filter { it in bundles }.map { it.code }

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

    @ExceptionHandler
    fun invalidBundles(failure: InvalidHookBundlesException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, failure.message.orEmpty()).apply {
            type = URI.create(failure.type)
        }
}

class InvalidHookBundlesException(val type: String, reason: String) : RuntimeException(reason)

data class InstallHooksRequest(val bundles: List<String>? = null)

data class InstallHooksResponse(
    val settingsPath: String,
    val backupPath: String?,
    val bundles: List<String>,
    val added: List<String>,
    val updated: List<String>,
    val removed: List<String>,
    val reviewerAgentPath: String,
    val reviewerAgent: String,
    val reviewerAgentBackupPath: String?,
    val reviewerAgentProblem: String?,
)

data class UninstallHooksResponse(
    val settingsPath: String,
    val backupPath: String?,
    val removed: List<String>,
)

data class HooksPreviewResponse(
    val settingsPath: String,
    val bundles: List<String>,
    val added: List<String>,
    val updated: List<String>,
    val removed: List<String>,
    val addition: String,
    val reviewerAgentPath: String,
    val reviewerAgent: String,
    val reviewerAgentProblem: String?,
)
