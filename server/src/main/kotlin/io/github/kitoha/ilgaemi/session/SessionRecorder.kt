package io.github.kitoha.ilgaemi.session

import java.time.Instant

interface SessionRecorder {

    fun record(activity: SessionActivity)

    fun recordStopBlock(sessionId: String): Int
}

data class SessionActivity(
    val sessionId: String,
    val projectId: String,
    val cwd: String,
    val kind: Kind,
    val source: String?,
    val at: Instant,
    val link: SessionLink = SessionLink.Kept,
) {
    enum class Kind { STARTED, PROMPTED, TOOL_USED, ENDED, OTHER }
}
