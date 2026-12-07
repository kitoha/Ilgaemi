package io.github.kitoha.ilgaemi.task

data class VerdictCard(
    val task: TaskSummary,
    val solutions: List<SolutionItem>,
    val confirmations: List<String>,
    val review: List<String>?,
    val next: List<NextTaskDraft>,
    val changes: ChangedAreas,
    val evidence: VerdictEvidence,
    val approvable: Boolean,
    val blockedReason: String?,
)

data class SolutionItem(val text: String, val commit: String?)

data class NextTaskDraft(val text: String, val title: String, val description: String)

data class ChangedAreas(val areas: List<ChangedArea>, val total: Int, val problem: String?)

data class ChangedArea(val path: String, val files: Int)

data class VerdictEvidence(
    val grade: String?,
    val gradeReason: String?,
    val testCount: Int?,
    val verifiedTree: String?,
    val currentTree: String?,
    val treeSame: Boolean,
    val folderProblem: String?,
)
