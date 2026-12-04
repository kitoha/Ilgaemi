package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.InvalidTransitionException
import io.github.kitoha.ilgaemi.task.TaskCommands
import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.task.TaskNotFoundException
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.Transition
import io.github.kitoha.ilgaemi.task.UnknownTaskStateException
import io.github.kitoha.ilgaemi.vault.DirectorMemos
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

@Component
class Redirection(
    private val documents: TaskDocuments,
    private val commands: TaskCommands,
    private val memos: DirectorMemos,
    private val clock: Clock,
) {

    fun redirect(projectId: String, id: TaskId, event: TaskEvent.Reject) {
        val document = documents.read(projectId, id)?.document ?: throw TaskNotFoundException(id, projectId)
        val current = TaskState.fromLabel(document.state) ?: throw UnknownTaskStateException(id, document.state)
        val refused = TaskStateMachine.transition(current, event) as? Transition.Rejected
        if (refused != null) throw InvalidTransitionException(id, current, event, refused.why)
        val today = LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault())
        memos.append(projectId, TaskNotes.listEntry("$today · ${id.value} ${document.title}: ", event.reason))
        commands.apply(projectId, id, event)
    }
}
