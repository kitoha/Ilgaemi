package io.github.kitoha.ilgaemi.vault

data class DirectionAnswers(
    val building: String,
    val mustKeep: String,
    val mustNotDo: String,
)

data class DirectionTask(
    val taskId: String,
    val state: String,
    val answered: Boolean,
)

interface DirectionTasks {

    fun find(projectId: String): DirectionTask?

    fun answer(projectId: String, answers: DirectionAnswers): DirectionTask
}

class NoDirectionTaskException(projectId: String) :
    RuntimeException("프로젝트 '$projectId'에 방향 문서 초안 업무가 없어요")

class DirectionTaskStartedException(taskId: String, state: String) :
    RuntimeException("업무 $taskId 는 이미 '$state' 상태라 답을 바꿀 수 없어요")

class DirectionTaskBusyException(taskId: String) :
    RuntimeException("업무 $taskId 문서가 계속 바뀌고 있어요. 잠시 뒤 다시 시도해 주세요")
