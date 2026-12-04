package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.ingest.HookEventStored
import io.github.kitoha.ilgaemi.report.Activities
import io.github.kitoha.ilgaemi.task.Actor
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskStateChanged
import io.github.kitoha.ilgaemi.verify.VerificationFinished
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class ActivityRelay(private val streamHub: StreamHub, private val activities: Activities) {

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(stored: HookEventStored) {
        if (activities.addsLine(stored.event, stored.payload)) announce(stored.projectId)
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(change: TaskStateChanged) {
        if (change.actor == Actor.ANT && (change.to == TaskState.QUESTION || change.to == TaskState.WAITING)) {
            announce(change.projectId)
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(finished: VerificationFinished) {
        announce(finished.projectId)
    }

    private fun announce(projectId: String) {
        streamHub.broadcast(ACTIVITY_UPDATED, mapOf("projectId" to projectId))
    }

    private companion object {
        const val ACTIVITY_UPDATED = "activity.updated"
    }
}
