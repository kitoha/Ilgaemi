package io.github.kitoha.ilgaemi.ingest.internal

object HookEvents {

    private const val OTHER = "other"

    private val KNOWN = setOf(
        "SessionStart",
        "SessionEnd",
        "UserPromptSubmit",
        "PreToolUse",
        "PostToolUse",
        "PostToolUseFailure",
        "PermissionRequest",
        "Notification",
        "Stop",
        "SubagentStart",
        "SubagentStop",
        "PreCompact",
    )

    fun metricTag(event: String): String = event.takeIf(KNOWN::contains) ?: OTHER
}
