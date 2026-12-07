package io.github.kitoha.ilgaemi.report

interface DailySummaries {

    fun write(projectId: String): DailySummary
}

data class DailySummary(
    val projectId: String,
    val date: String,
    val path: String,
    val result: String,
    val content: String,
)
