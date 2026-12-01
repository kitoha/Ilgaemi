package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.verify.VerificationFinished
import io.github.kitoha.ilgaemi.verify.VerificationStarted
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class VerificationRelay(private val streamHub: StreamHub) {

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(started: VerificationStarted) {
        announce(VERIFICATION_STARTED, started.taskId)
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(finished: VerificationFinished) {
        announce(VERIFICATION_FINISHED, finished.taskId)
    }

    private fun announce(name: String, taskId: String?) {
        if (taskId == null) return
        streamHub.broadcast(name, mapOf("taskId" to taskId))
    }

    private companion object {
        const val VERIFICATION_STARTED = "verification.started"
        const val VERIFICATION_FINISHED = "verification.finished"
    }
}
