package io.github.kitoha.ilgaemi.task

enum class TaskState(val label: String) {
    TODO("할 일"),
    QUESTION("질문 있음"),
    WAITING("선행 대기"),
    IN_PROGRESS("진행 중"),
    BLOCKED("막힘"),
    REVIEW("리뷰 대기"),
    DONE("완료"),
    ;

    companion object {
        fun fromLabel(label: String): TaskState? = entries.firstOrNull { it.label == label.trim() }
    }
}
