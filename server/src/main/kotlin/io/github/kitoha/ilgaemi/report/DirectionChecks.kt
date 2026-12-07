package io.github.kitoha.ilgaemi.report

interface DirectionChecks {

    fun request(projectId: String): DirectionCheck
}

data class DirectionCheck(
    val projectId: String,
    val taskId: String,
    val title: String,
    val date: String,
    val created: Boolean,
    val reportPath: String,
)
