package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskState.BLOCKED
import io.github.kitoha.ilgaemi.task.TaskState.DONE
import io.github.kitoha.ilgaemi.task.TaskState.IN_PROGRESS
import io.github.kitoha.ilgaemi.task.TaskState.QUESTION
import io.github.kitoha.ilgaemi.task.TaskState.REVIEW
import io.github.kitoha.ilgaemi.task.TaskState.TODO
import io.github.kitoha.ilgaemi.task.TaskState.WAITING
import io.github.kitoha.ilgaemi.task.Transition
import kotlin.reflect.KClass

object TaskStateMachine {

    private val allowed: Map<TaskState, Map<KClass<out TaskEvent>, TaskState>> = mapOf(
        TODO to mapOf(
            TaskEvent.Claim::class to IN_PROGRESS,
            TaskEvent.Ask::class to QUESTION,
            TaskEvent.Wait::class to WAITING,
        ),
        QUESTION to mapOf(
            TaskEvent.Answer::class to TODO,
        ),
        WAITING to mapOf(
            TaskEvent.DepCompleted::class to TODO,
        ),
        IN_PROGRESS to mapOf(
            TaskEvent.Ask::class to QUESTION,
            TaskEvent.Fail::class to BLOCKED,
            TaskEvent.VerifyPassed::class to REVIEW,
            TaskEvent.Done::class to IN_PROGRESS,
        ),
        BLOCKED to mapOf(
            TaskEvent.Resolve::class to IN_PROGRESS,
            TaskEvent.Answer::class to TODO,
        ),
        REVIEW to mapOf(
            TaskEvent.Approve::class to DONE,
            TaskEvent.Reject::class to TODO,
        ),
        DONE to emptyMap(),
    )

    fun transition(current: TaskState, event: TaskEvent): Transition {
        val next = allowed.getValue(current)[event::class]
            ?: return Transition.Rejected("'${current.label}' 상태에서는 ${event.label}을(를) 할 수 없어요")
        missingText(event)?.let { return Transition.Rejected(it) }
        return Transition.To(next)
    }

    private fun missingText(event: TaskEvent): String? = when (event) {
        is TaskEvent.Ask -> "질문 내용이 필요해요".takeIf { event.reason.isBlank() }
        is TaskEvent.Fail -> "무엇이 막혔는지 적어야 해요".takeIf { event.problem.isBlank() }
        is TaskEvent.Answer -> "답변 내용이 필요해요".takeIf { event.text.isBlank() }
        is TaskEvent.Reject -> "반려 사유가 필요해요".takeIf { event.reason.isBlank() }
        else -> null
    }
}
