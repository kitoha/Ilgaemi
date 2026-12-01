package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.task.TaskStateChanged
import io.github.kitoha.ilgaemi.vault.TaskDocumentChanged
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener

@Component
class TaskUpdatesRelay(private val streamHub: StreamHub) {

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(change: TaskStateChanged) {
        streamHub.broadcast(TASK_UPDATED, mapOf("taskId" to change.taskId.value, "projectId" to change.projectId))
    }

    @EventListener
    fun on(change: TaskDocumentChanged) {
        streamHub.broadcast(TASK_UPDATED, mapOf("taskId" to change.taskId.value, "projectId" to change.projectId))
    }

    private companion object {
        const val TASK_UPDATED = "task.updated"
    }
}
