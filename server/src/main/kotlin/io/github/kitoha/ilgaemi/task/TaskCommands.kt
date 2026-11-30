package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.vault.TaskId
import java.time.Instant

interface TaskCommands {

    fun apply(projectId: String, id: TaskId, event: TaskEvent): TaskChange

    fun releaseDependentsOf(projectId: String, completed: TaskId): List<TaskId>
}

sealed interface TaskChange {
    val id: TaskId
    val state: TaskState

    data class Moved(override val id: TaskId, val from: TaskState, override val state: TaskState, val hash: String) : TaskChange

    data class Kept(override val id: TaskId, override val state: TaskState) : TaskChange
}

data class TaskStateChanged(
    val projectId: String,
    val taskId: TaskId,
    val from: TaskState,
    val to: TaskState,
    val actor: Actor,
    val reason: String?,
    val at: Instant,
)

class InvalidTransitionException(val id: TaskId, val current: TaskState, val event: TaskEvent, why: String) :
    RuntimeException(why)

class UnknownTaskStateException(val id: TaskId, val state: String) :
    RuntimeException("업무 $id 의 state '$state'는 알 수 없는 상태예요")

class TaskDocumentConflictException(val id: TaskId) :
    RuntimeException("업무 $id 문서가 계속 바뀌고 있어요. 잠시 뒤 다시 시도해 주세요")
