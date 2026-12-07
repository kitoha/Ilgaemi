package io.github.kitoha.ilgaemi.report

interface Activities {

    fun ofProject(projectId: String, limit: Int): List<Activity>

    fun ofTask(projectId: String, taskId: String, limit: Int): List<Activity>

    fun addsLine(event: String, payload: String): Boolean
}

data class Activity(
    val id: String,
    val at: Long,
    val kind: String,
    val text: String,
    val failed: Boolean,
    val count: Int,
    val projectId: String,
    val taskId: String?,
    val taskTitle: String?,
    val sessionId: String?,
    val role: String?,
)

enum class ActivityKind(val code: String) {
    FILE("file"),
    COMMAND("command"),
    COMMIT("commit"),
    QUESTION("question"),
    WAITING("waiting"),
    CLOCK_OUT("clock-out"),
    CHECK("check"),
}
