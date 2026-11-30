package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.session.SessionUpdated
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class SessionStreamRelay(private val streamHub: StreamHub) {

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun relay(updated: SessionUpdated) {
        streamHub.broadcast(SESSION_UPDATED, mapOf("sessionId" to updated.sessionId))
    }

    private companion object {
        const val SESSION_UPDATED = "session.updated"
    }
}
