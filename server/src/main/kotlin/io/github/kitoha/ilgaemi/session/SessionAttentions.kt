package io.github.kitoha.ilgaemi.session

import java.time.Instant

interface SessionAttentions {

    fun current(): List<SessionAttention>
}

data class SessionAttention(
    val kind: Kind,
    val sessionId: String,
    val projectId: String,
    val taskId: String?,
    val role: String?,
    val reason: String,
    val at: Instant,
) {
    enum class Kind(val code: String) {
        RECORD_MISSING("record-missing"),
        DISCONNECTED("disconnected"),
    }
}
