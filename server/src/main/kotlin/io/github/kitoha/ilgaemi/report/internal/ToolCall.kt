package io.github.kitoha.ilgaemi.report.internal

data class ToolCall(
    val event: String,
    val tool: String,
    val cwd: String?,
    val filePath: String?,
    val command: String?,
    val responseType: String?,
    val stdout: String?,
    val commitSha: String?,
    val commitKind: String?,
    val backgroundTaskId: String?,
    val interrupted: Boolean,
    val error: String?,
) {
    val failed: Boolean
        get() = event == FAILURE

    companion object {
        const val SUCCESS = "PostToolUse"
        const val FAILURE = "PostToolUseFailure"
        const val BASH = "Bash"
        val FILE_TOOLS = setOf("Edit", "MultiEdit", "Write", "NotebookEdit")
    }
}
