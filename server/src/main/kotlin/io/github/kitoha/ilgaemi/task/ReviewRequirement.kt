package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.vault.TaskId

interface ReviewRequirement {

    fun missing(projectId: String, id: TaskId): String?
}

class ReviewMissingException(reason: String) : RuntimeException(reason)
