package io.github.kitoha.ilgaemi.session

import java.time.Instant

interface SessionQuery {

    fun recentSessions(): List<SessionSummary>

    fun linkOf(sessionId: String): SessionTaskLink?
}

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
)

data class ToolActivity(
    val tool: String,
    val target: String?,
    val at: Instant,
)

data class SessionTaskLink(val taskId: String, val branch: String?)
