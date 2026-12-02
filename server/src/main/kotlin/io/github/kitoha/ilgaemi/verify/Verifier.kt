package io.github.kitoha.ilgaemi.verify

import java.nio.file.Path
import java.time.Duration
import java.time.Instant

interface Verifier {

    fun verify(request: VerificationRequest): Verification

    fun hasCommand(projectId: String, kind: VerificationKind): Boolean

    fun currentGrade(projectId: String, repository: Path, kind: VerificationKind): Grade

    fun acceptTestCountBaseline(projectId: String, taskId: String): List<Verification>
}

data class VerificationRequest(
    val projectId: String,
    val repository: Path,
    val kind: VerificationKind,
    val deadline: Instant,
    val taskId: String? = null,
    val sessionId: String? = null,
) {
    companion object {
        val STOP_HOOK_BUDGET: Duration = Duration.ofSeconds(540)
        val DONE_BUDGET: Duration = Duration.ofMinutes(30)

        fun stopHookDeadline(receivedAt: Instant): Instant = receivedAt.plus(STOP_HOOK_BUDGET)

        fun doneDeadline(declaredAt: Instant): Instant = declaredAt.plus(DONE_BUDGET)
    }
}

data class Verification(
    val id: String,
    val kind: VerificationKind,
    val grade: Grade,
    val treeHash: String,
    val exitCode: Int?,
    val testCount: Int?,
    val elapsed: Duration?,
    val reason: String?,
    val reused: Boolean,
) {
    val testCountDecreased: Boolean
        get() = grade == Grade.INSUFFICIENT && exitCode == 0 && testCount != null
}
