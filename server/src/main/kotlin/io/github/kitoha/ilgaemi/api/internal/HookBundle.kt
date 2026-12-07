package io.github.kitoha.ilgaemi.api.internal

enum class HookBundle(val code: String, val required: Boolean, val events: List<String>) {
    RECORD(
        "record",
        true,
        listOf("SessionStart", "UserPromptSubmit", "PostToolUse", "PostToolUseFailure", "SubagentStop", "SessionEnd"),
    ),
    SAFETY("safety", false, listOf("PreToolUse")),
    GATE("gate", false, listOf("Stop"));

    companion object {
        val ALL: Set<HookBundle> = entries.toSet()

        fun fromCode(code: String): HookBundle? = entries.firstOrNull { it.code == code }

        fun of(event: String): HookBundle = entries.first { event in it.events }
    }
}
