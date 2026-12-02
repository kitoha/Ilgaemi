package io.github.kitoha.ilgaemi.verify

import java.nio.file.Path

interface VerificationRecords {

    fun forTask(projectId: String, taskId: String): List<VerificationRecord>

    fun latestGrades(projectId: String): Map<String, String>

    fun currentTree(repository: Path): String?

    fun finishedRuns(projectId: String): Map<String, List<FinishedRun>>
}

data class FinishedRun(val finishedAt: Long, val grade: String, val reason: String?)

data class VerificationRecord(
    val id: String,
    val kind: String,
    val grade: String,
    val repoPath: String,
    val treeHash: String,
    val exitCode: Int?,
    val testCount: Int?,
    val startedAt: Long,
    val finishedAt: Long?,
    val outputTail: String? = null,
    val reason: String? = null,
) {
    val testCountDecreased: Boolean
        get() = grade == Grade.INSUFFICIENT.code && exitCode == 0 && testCount != null
}
