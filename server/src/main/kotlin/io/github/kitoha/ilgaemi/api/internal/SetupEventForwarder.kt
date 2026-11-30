package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.shared.config.SetupUpdated
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class SetupEventForwarder(private val streamHub: StreamHub) {

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    fun forward(event: SetupUpdated) {
        streamHub.broadcast(EVENT_NAME, emptyMap<String, String>())
    }

    private companion object {
        const val EVENT_NAME = "setup.updated"
    }
}
