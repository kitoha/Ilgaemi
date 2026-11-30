package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.Actor
import io.github.kitoha.ilgaemi.task.TaskCommands
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskStateChanged
import io.github.kitoha.ilgaemi.vault.TaskDocumentChanged
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component
import java.time.Clock

@Component
class ManualEdits(
    private val transitionLog: TransitionLog,
    private val commands: TaskCommands,
    private val clock: Clock,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    @EventListener
    fun on(change: TaskDocumentChanged) {
        val previous = change.previousState ?: return
        if (previous == change.state) return
        val from = TaskState.fromLabel(previous)
        val to = TaskState.fromLabel(change.state)
        if (from == null || to == null) {
            log.warn("업무 {}/{} 상태가 '{}' → '{}'로 바뀌었지만 알 수 없는 상태라 전이로 기록하지 않아요", change.projectId, change.taskId, previous, change.state)
            return
        }
        try {
            transitionLog.record(TaskStateChanged(change.projectId, change.taskId, from, to, Actor.MANUAL, reasonOf(change), clock.instant()))
        } catch (exception: DataAccessException) {
            log.warn("업무 {}/{} 수동 전이를 기록하지 못했어요", change.projectId, change.taskId, exception)
        }
        if (to == TaskState.DONE) commands.releaseDependentsOf(change.projectId, change.taskId)
    }

    private fun reasonOf(change: TaskDocumentChanged): String? =
        if (change.suspectedOverwrite) "데몬이 문서를 쓴 직후에 바뀌었어요. 덮인 편집이 없는지 확인해 주세요" else null
}
