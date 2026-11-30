package io.github.kitoha.ilgaemi.vault

data class TaskDocument(
    val id: TaskId,
    val state: String,
    val schema: Int = 1,
    val role: String? = null,
    val deps: List<TaskId> = emptyList(),
    val body: String = "",
) {
    val title: String
        get() = body.lineSequence()
            .map { it.trimEnd('\r') }
            .firstOrNull { it.startsWith("# ") }
            ?.removePrefix("# ")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: id.value
}
