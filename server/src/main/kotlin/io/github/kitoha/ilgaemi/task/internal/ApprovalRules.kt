package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.Approval
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.VerificationRecord

object ApprovalRules {

    fun judge(verifying: Boolean, folderProblem: String?, gradeRecord: VerificationRecord?, currentTree: () -> String?): Approval {
        if (verifying) return blocked("검증 중이에요. 끝나면 승인할 수 있는지 알려 드려요.")
        if (folderProblem != null) return blocked(folderProblem)
        if (gradeRecord == null) return blocked(NOT_VERIFIED)
        val newTestBaseline = gradeRecord.testCount.takeIf { gradeRecord.testCountDecreased }
        if (gradeRecord.grade != Grade.VERIFIED.code && newTestBaseline == null) return blocked(reasonFor(gradeRecord.grade))
        if (currentTree() != gradeRecord.treeHash) return blocked("검증한 뒤 파일이 바뀌었어요. 다시 검증해야 승인할 수 있어요.")
        return Approval(blockedReason = null, newTestBaseline = newTestBaseline)
    }

    private fun reasonFor(grade: String): String = when (grade) {
        Grade.FAILED.code -> "검증이 실패해서 승인할 수 없어요."
        Grade.INSUFFICIENT.code -> "근거 부족이라 승인할 수 없어요."
        else -> NOT_VERIFIED
    }

    private fun blocked(reason: String) = Approval(blockedReason = reason)

    private const val NOT_VERIFIED = "아직 검증하지 않았어요. 검증해야 승인할 수 있어요."
}
