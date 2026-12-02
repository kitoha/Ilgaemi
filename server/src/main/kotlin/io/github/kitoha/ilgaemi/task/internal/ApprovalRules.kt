package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.Approval
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.VerificationRecord

object ApprovalRules {

    fun judge(
        verifying: Boolean,
        folderProblem: String?,
        gradeRecord: VerificationRecord?,
        passedTrees: Set<String>,
        currentTree: () -> String?,
    ): Approval {
        if (verifying) return blocked("검증 중이에요. 끝나면 승인할 수 있는지 알려 드려요.")
        if (folderProblem != null) return blocked(folderProblem)
        if (gradeRecord == null) return blocked(NOT_VERIFIED)
        val newTestBaseline = gradeRecord.testCount.takeIf { gradeRecord.testCountDecreased }
        val tree by lazy(currentTree)
        val earlierPassedTrees = passedTrees - gradeRecord.treeHash
        val revertedToPass = { earlierPassedTrees.isNotEmpty() && tree in earlierPassedTrees }
        if (gradeRecord.grade != Grade.VERIFIED.code && newTestBaseline == null) {
            return blocked(if (revertedToPass()) REVERTED_TO_PASS else reasonFor(gradeRecord.grade))
        }
        if (tree != gradeRecord.treeHash) return blocked(if (revertedToPass()) REVERTED_TO_PASS else CHANGED_AFTER_VERIFICATION)
        return Approval(blockedReason = null, newTestBaseline = newTestBaseline)
    }

    fun comparisonBaseline(fullRecords: List<VerificationRecord>): VerificationRecord? =
        fullRecords.firstOrNull { it.finishedAt != null }?.takeIf { it.testCountDecreased }
            ?: fullRecords.firstOrNull { it.grade == Grade.VERIFIED.code }

    private fun reasonFor(grade: String): String = when (grade) {
        Grade.FAILED.code -> "검증이 실패해서 승인할 수 없어요."
        Grade.INSUFFICIENT.code -> "근거 부족이라 승인할 수 없어요."
        else -> NOT_VERIFIED
    }

    private fun blocked(reason: String) = Approval(blockedReason = reason)

    private const val NOT_VERIFIED = "아직 검증하지 않았어요. 검증해야 승인할 수 있어요."
    private const val CHANGED_AFTER_VERIFICATION = "검증한 뒤 파일이 바뀌었어요. 다시 검증해야 승인할 수 있어요."
    private const val REVERTED_TO_PASS = "예전에 통과한 상태로 되돌려서 다시 검증해도 새 기록이 남지 않아요. 반려하거나 파일을 바꾼 뒤 다시 검증해 주세요."
}
