package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.vault.TaskId

sealed interface TaskEvent {
    val actor: Actor
    val label: String

    data object Claim : TaskEvent {
        override val actor = Actor.ANT
        override val label = "착수"
    }

    data class Ask(val reason: String, val options: List<String> = emptyList()) : TaskEvent {
        override val actor = Actor.ANT
        override val label = "질문"
    }

    data class Wait(val on: TaskId) : TaskEvent {
        override val actor = Actor.ANT
        override val label = "선행 대기"
    }

    data object Done : TaskEvent {
        override val actor = Actor.ANT
        override val label = "퇴근 선언"
    }

    data class VerifyPassed(val note: String? = null) : TaskEvent {
        override val actor = Actor.SYSTEM
        override val label = "검증 통과"
    }

    data class Fail(val problem: String) : TaskEvent {
        override val actor = Actor.ANT
        override val label = "막힘 보고"
    }

    data object Resolve : TaskEvent {
        override val actor = Actor.ANT
        override val label = "해결"
    }

    data class Answer(val text: String) : TaskEvent {
        override val actor = Actor.DIRECTOR
        override val label = "답변"
    }

    data object DepCompleted : TaskEvent {
        override val actor = Actor.SYSTEM
        override val label = "선행 완료"
    }

    data object Approve : TaskEvent {
        override val actor = Actor.DIRECTOR
        override val label = "승인"
    }

    data class Reject(
        val reason: String,
        val category: RejectCategory? = null,
        val verdict: RejectVerdict = RejectVerdict.REVISE,
    ) : TaskEvent {
        override val actor = Actor.DIRECTOR
        override val label = "반려"
    }
}

enum class Actor(val code: String) {
    ANT("ant"),
    DIRECTOR("director"),
    SYSTEM("system"),
    MANUAL("manual"),
}

enum class RejectVerdict(val label: String) {
    REVISE("고쳐 오기"),
    REDIRECT("방향 고치기"),
}

enum class RejectCategory(val code: String) {
    TEST_MISSING("test-missing"),
    CRITERIA_UNMET("criteria-unmet"),
    DESIGN_MISMATCH("design-mismatch"),
    ;

    companion object {
        fun fromCode(code: String): RejectCategory? = entries.firstOrNull { it.code == code }
    }
}
