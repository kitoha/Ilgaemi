package io.github.kitoha.ilgaemi.vault

interface Briefings {

    fun compose(projectId: String, taskId: TaskId?, source: String?): Briefing?
}

data class Briefing(
    val text: String,
    val sections: List<String>,
)
