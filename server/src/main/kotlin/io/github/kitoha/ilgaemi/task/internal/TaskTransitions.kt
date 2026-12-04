package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.InvalidTaskRequestException
import io.github.kitoha.ilgaemi.task.InvalidTransitionException
import io.github.kitoha.ilgaemi.task.TaskChange
import io.github.kitoha.ilgaemi.task.TaskCommands
import io.github.kitoha.ilgaemi.task.TaskDocumentConflictException
import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.task.TaskNotFoundException
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskStateChanged
import io.github.kitoha.ilgaemi.task.Transition
import io.github.kitoha.ilgaemi.task.UnknownTaskStateException
import io.github.kitoha.ilgaemi.vault.CasResult
import io.github.kitoha.ilgaemi.vault.TaskDocumentNotFoundException
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.verify.Verifier
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

@Service
class TaskTransitions(
    private val documents: TaskDocuments,
    private val transitionLog: TransitionLog,
    private val clock: Clock,
    private val verifier: Verifier,
) : TaskCommands {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun apply(projectId: String, id: TaskId, event: TaskEvent): TaskChange =
        applyWithReason(projectId, id, event, reasonOf(event))

    override fun releaseDependentsOf(projectId: String, completed: TaskId): List<TaskId> {
        val tasks = documents.scan(projectId).tasks.map { it.document }
        val stateById = tasks.associate { it.id to TaskState.fromLabel(it.state) }
        return tasks
            .filter { stateById[it.id] == TaskState.WAITING && completed in it.deps }
            .filter { waiting -> waiting.deps.all { stateById[it] == TaskState.DONE } }
            .mapNotNull { waiting -> release(projectId, waiting.id, completed) }
    }

    private fun release(projectId: String, id: TaskId, completed: TaskId): TaskId? = try {
        applyWithReason(projectId, id, TaskEvent.DepCompleted, "선행 $completed 완료")
        id
    } catch (exception: RuntimeException) {
        log.warn("선행 {} 이(가) 끝났지만 {}/{} 의 선행 대기를 풀지 못했어요", completed, projectId, id, exception)
        null
    }

    private fun applyWithReason(projectId: String, id: TaskId, event: TaskEvent, reason: String?): TaskChange {
        if (event is TaskEvent.Wait) checkWaitTarget(projectId, id, event.on)
        repeat(MAX_ATTEMPTS) {
            val stored = documents.read(projectId, id) ?: throw TaskDocumentNotFoundException(projectId, id)
            val current = TaskState.fromLabel(stored.document.state)
                ?: throw UnknownTaskStateException(id, stored.document.state)
            val next = when (val transition = TaskStateMachine.transition(current, event)) {
                is Transition.Rejected -> {
                    log.info("업무 {}/{} 전이를 거부했어요: {} ({})", projectId, id, transition.why, event.actor.code)
                    throw InvalidTransitionException(id, current, event, transition.why)
                }
                is Transition.To -> transition.next
            }
            if (next == current) return TaskChange.Kept(id, current)

            when (val written = documents.update(projectId, id, stored.hash) { TaskNotes.annotate(it.copy(state = next.label), event, today()) }) {
                is CasResult.Conflict -> return@repeat
                is CasResult.Written -> {
                    record(TaskStateChanged(projectId, id, current, next, event.actor, reason, clock.instant()))
                    if (event == TaskEvent.Approve) acceptTestCountBaseline(projectId, id)
                    if (next == TaskState.DONE) releaseDependentsOf(projectId, id)
                    return TaskChange.Moved(id, current, next, written.newHash)
                }
            }
        }
        throw TaskDocumentConflictException(id)
    }

    private fun today(): LocalDate = LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault())

    private fun acceptTestCountBaseline(projectId: String, id: TaskId) {
        try {
            verifier.acceptTestCountBaseline(projectId, id.value).forEach { baseline ->
                log.info("업무 {}/{} 승인으로 테스트 수 기준을 {}개로 다시 잡았어요", projectId, id, baseline.testCount)
            }
        } catch (exception: RuntimeException) {
            log.warn("업무 {}/{} 는 승인됐지만 테스트 수 기준을 다시 잡지 못했어요", projectId, id, exception)
        }
    }

    private fun checkWaitTarget(projectId: String, id: TaskId, on: TaskId) {
        if (on == id) throw InvalidTaskRequestException("업무가 자기 자신을 기다릴 수는 없어요")
        val target = documents.read(projectId, on) ?: throw TaskNotFoundException(on, projectId)
        if (TaskState.fromLabel(target.document.state) == TaskState.DONE) {
            throw InvalidTaskRequestException("$on 은(는) 이미 완료됐어요. 기다리지 말고 착수해 주세요")
        }
    }

    private fun record(change: TaskStateChanged) {
        try {
            transitionLog.record(change)
        } catch (exception: DataAccessException) {
            log.warn("업무 {}/{} 전이 기록을 남기지 못했어요. 문서는 바뀌었어요", change.projectId, change.taskId, exception)
        }
    }

    private fun reasonOf(event: TaskEvent): String? = when (event) {
        is TaskEvent.Ask -> event.reason
        is TaskEvent.Wait -> "선행 ${event.on}"
        is TaskEvent.Fail -> event.problem
        is TaskEvent.Answer -> event.text
        is TaskEvent.Reject -> event.reason
        is TaskEvent.VerifyPassed -> event.note
        else -> null
    }

    companion object {
        private const val MAX_ATTEMPTS = 3
    }
}
