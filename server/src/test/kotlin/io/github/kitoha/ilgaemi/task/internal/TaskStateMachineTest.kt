package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.RejectCategory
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
import io.github.kitoha.ilgaemi.vault.TaskId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.Arguments
import org.junit.jupiter.params.provider.MethodSource

class TaskStateMachineTest {

    @ParameterizedTest(name = "{0} + {1} → {2}")
    @MethodSource("everyStateAndEvent")
    fun `every state and event follows the transition table`(current: TaskState, event: TaskEvent, expected: TaskState?) {
        val result = TaskStateMachine.transition(current, event)

        if (expected == null) {
            assertThat(result).isInstanceOf(Transition.Rejected::class.java)
            assertThat((result as Transition.Rejected).why).contains(current.label).contains(event.label)
        } else {
            assertThat(result).isEqualTo(Transition.To(expected))
        }
    }

    @Test
    fun `the table covers all seven states and eleven events`() {
        assertThat(TaskState.entries).hasSize(7)
        assertThat(sampleEvents.map { it::class }.toSet()).isEqualTo(TaskEvent::class.sealedSubclasses.toSet())
        assertThat(everyStateAndEvent().count()).isEqualTo(77)
        assertThat(allowedRows).hasSize(13)
    }

    @Test
    fun `text events need non blank text even when the state allows them`() {
        assertThat(TaskStateMachine.transition(TODO, TaskEvent.Ask("  ")))
            .isEqualTo(Transition.Rejected("질문 내용이 필요해요"))
        assertThat(TaskStateMachine.transition(IN_PROGRESS, TaskEvent.Fail("")))
            .isEqualTo(Transition.Rejected("무엇이 막혔는지 적어야 해요"))
        assertThat(TaskStateMachine.transition(QUESTION, TaskEvent.Answer("\n")))
            .isEqualTo(Transition.Rejected("답변 내용이 필요해요"))
        assertThat(TaskStateMachine.transition(REVIEW, TaskEvent.Reject(" ", RejectCategory.TEST_MISSING)))
            .isEqualTo(Transition.Rejected("반려 사유가 필요해요"))
    }

    @Test
    fun `states read from documents by their korean label`() {
        assertThat(TaskState.entries.map { TaskState.fromLabel(it.label) }).isEqualTo(TaskState.entries)
        assertThat(TaskState.fromLabel(" 진행 중 ")).isEqualTo(IN_PROGRESS)
        assertThat(TaskState.fromLabel("진행중")).isNull()
    }

    companion object {
        private val sampleEvents: List<TaskEvent> = listOf(
            TaskEvent.Claim,
            TaskEvent.Ask("범위가 애매해요", listOf("A", "B")),
            TaskEvent.Wait(TaskId.of("T18")),
            TaskEvent.Done,
            TaskEvent.VerifyPassed(),
            TaskEvent.Fail("빌드가 깨져요"),
            TaskEvent.Resolve,
            TaskEvent.Answer("A로 가요"),
            TaskEvent.DepCompleted,
            TaskEvent.Approve,
            TaskEvent.Reject("테스트가 없어요", RejectCategory.TEST_MISSING),
        )

        private val allowedRows: Map<Pair<TaskState, String>, TaskState> = mapOf(
            (TODO to "Claim") to IN_PROGRESS,
            (TODO to "Ask") to QUESTION,
            (TODO to "Wait") to WAITING,
            (QUESTION to "Answer") to TODO,
            (WAITING to "DepCompleted") to TODO,
            (IN_PROGRESS to "Ask") to QUESTION,
            (IN_PROGRESS to "Fail") to BLOCKED,
            (IN_PROGRESS to "VerifyPassed") to REVIEW,
            (IN_PROGRESS to "Done") to IN_PROGRESS,
            (BLOCKED to "Resolve") to IN_PROGRESS,
            (BLOCKED to "Answer") to TODO,
            (REVIEW to "Approve") to DONE,
            (REVIEW to "Reject") to TODO,
        )

        @JvmStatic
        fun everyStateAndEvent(): List<Arguments> = TaskState.entries.flatMap { state ->
            sampleEvents.map { event ->
                Arguments.of(state, event, allowedRows[state to event::class.simpleName])
            }
        }
    }
}
