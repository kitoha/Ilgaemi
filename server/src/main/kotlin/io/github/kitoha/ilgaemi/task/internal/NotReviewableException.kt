package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.vault.TaskId

class NotReviewableException(val id: TaskId, val current: TaskState?) :
    RuntimeException("리뷰 대기 업무만 다시 검증할 수 있어요: $id 는 '${current?.label ?: "알 수 없는 상태"}'예요")
