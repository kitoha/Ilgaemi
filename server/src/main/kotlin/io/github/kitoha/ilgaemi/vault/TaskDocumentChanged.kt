package io.github.kitoha.ilgaemi.vault

data class TaskDocumentChanged(
    val projectId: String,
    val taskId: TaskId,
    val docPath: String,
    val previousState: String?,
    val state: String,
    val suspectedOverwrite: Boolean,
)
