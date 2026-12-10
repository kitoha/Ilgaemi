package io.github.kitoha.ilgaemi.session

import java.time.Instant

interface SessionQuery {

    fun recentSessions(): List<SessionSummary>

    fun stopGateState(sessionId: String): StopGateState?

    fun lastWorkingDirectory(projectId: String, taskId: String): String?

    fun linkOf(sessionId: String): SessionTaskLink?

    fun roles(): List<SessionRole>

    fun editsAfterLastReview(projectId: String, taskId: String, reviewer: String): List<String?>
}

data class SessionRole(val projectId: String, val role: String, val firstSeenAt: Instant)

data class StopGateState(
    val sessionId: String,
    val projectId: String,
    val taskId: String?,
    val cwd: String,
    val stopBlocks: Int,
)

data class SessionSummary(
    val id: String,
    val projectId: String,
    val state: String,
    val taskId: String?,
    val taskTitle: String?,
    val role: String?,
    val branch: String?,
    val startedAt: Instant,
    val lastEventAt: Instant,
    val endedAt: Instant?,
    val elapsedMillis: Long,
    val lastTool: ToolActivity?,
    val filesEditedWithoutTask: Int,
    val turn: String?,
)

data class ToolActivity(
    val tool: String,
    val target: String?,
    val at: Instant,
)

data class SessionTaskLink(val taskId: String, val branch: String?)
