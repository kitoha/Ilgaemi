package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.History
import io.github.kitoha.ilgaemi.task.HistoryFilter
import io.github.kitoha.ilgaemi.task.HistoryItem
import io.github.kitoha.ilgaemi.task.SummaryLine
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.vault.RecordFormat
import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import io.github.kitoha.ilgaemi.verify.FinishedRun
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.VerificationRecords
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration

@Component
class HistoryReader(
    private val documents: TaskDocuments,
    private val verifications: VerificationRecords,
    private val clock: Clock,
    @Qualifier("readerJdbcClient") private val reader: JdbcClient,
) {

    fun read(projectId: String, filter: HistoryFilter, days: Int): History {
        val since = clock.instant().minus(Duration.ofDays(days.toLong())).toEpochMilli()
        val rows = rows(projectId, since)
        var error: String? = null
        val tasks = try {
            documents.scan(projectId).tasks.associateBy { it.document.id.value }
        } catch (unavailable: VaultUnavailableException) {
            error = unavailable.message
            emptyMap()
        }
        val runs = verifications.finishedRuns(projectId)
        val latestReviewIds = rows.filter { it.to == TaskState.REVIEW.label }.groupBy { it.taskId }.mapValues { (_, entries) -> entries.maxOf { it.id } }
        val all = rows.map { row -> item(row, tasks[row.taskId], runs[row.taskId].orEmpty(), latestReviewIds[row.taskId] == row.id) }
        val counts = HistoryFilter.entries.associate { candidate -> candidate.code to all.count { matches(candidate, it) } }
        return History(
            projectId = projectId,
            filter = filter.code,
            days = days,
            counts = counts,
            items = all.filter { matches(filter, it) },
            error = error,
        )
    }

    private fun item(row: Row, stored: StoredTaskDocument?, runs: List<FinishedRun>, readsRecord: Boolean): HistoryItem {
        val kind = kindOf(row)
        val record = if (kind == KIND_REVIEW && readsRecord && stored != null) RecordFormat.summarize(stored.document) else null
        val run = if (row.to in GRADED_STATES) runs.lastOrNull { it.finishedAt <= row.at } else null
        return HistoryItem(
            id = row.id,
            at = row.at,
            actor = row.actor,
            role = stored?.document?.role?.takeIf { row.actor != DIRECTOR_ACTOR },
            taskId = row.taskId,
            taskTitle = stored?.document?.title,
            from = row.from,
            to = row.to,
            kind = kind,
            lines = linesOf(kind, row, record),
            commit = record?.commit,
            grade = run?.grade,
            gradeReason = run?.reason,
        )
    }

    private fun kindOf(row: Row): String = when {
        row.to == TaskState.REVIEW.label -> KIND_REVIEW
        row.to == TaskState.DONE.label -> if (row.from == TaskState.REVIEW.label) KIND_APPROVED else "completed"
        row.to == TaskState.QUESTION.label -> "question"
        row.to == TaskState.BLOCKED.label -> "blocked"
        row.from == TaskState.REVIEW.label && row.to == TaskState.IN_PROGRESS.label -> "rejected"
        row.from == TaskState.QUESTION.label -> "answered"
        row.to == TaskState.WAITING.label -> "waiting"
        row.from == TaskState.WAITING.label -> "released"
        row.to == TaskState.IN_PROGRESS.label -> "started"
        else -> "other"
    }

    private fun linesOf(kind: String, row: Row, record: io.github.kitoha.ilgaemi.vault.RecordSummary?): List<SummaryLine> {
        val reason = row.reason?.trim()?.takeIf { it.isNotEmpty() }
        return when (kind) {
            KIND_REVIEW -> listOfNotNull(
                record?.solution?.let { SummaryLine("해결", it) },
                record?.confirmation?.let { SummaryLine("확인", it) },
            )
            "question" -> listOfNotNull(reason?.let { SummaryLine("질문", it) })
            "blocked" -> listOfNotNull(reason?.let { SummaryLine("문제", it) })
            "rejected" -> listOfNotNull(reason?.let { SummaryLine("반려", it) })
            "answered" -> listOfNotNull(reason?.let { SummaryLine("답변", it) })
            KIND_APPROVED, "completed" -> listOfNotNull(reason?.let { SummaryLine("승인", it) })
            "waiting", "released" -> listOfNotNull(reason?.let { SummaryLine("선행", it) })
            else -> emptyList()
        }
    }

    private fun matches(filter: HistoryFilter, item: HistoryItem): Boolean = when (filter) {
        HistoryFilter.ALL -> true
        HistoryFilter.DIRECTOR -> item.to in DIRECTOR_STATES
        HistoryFilter.FAILED ->
            item.to == TaskState.BLOCKED.label || item.grade == Grade.FAILED.code || item.grade == Grade.INSUFFICIENT.code
        HistoryFilter.APPROVED -> item.kind == KIND_APPROVED
    }

    private fun rows(projectId: String, since: Long): List<Row> =
        reader.sql(
            """
            select id, task_id, from_state, to_state, actor, reason, at from task_transitions
            where project_id = :projectId and at >= :since
            order by at desc, id desc
            limit :limit
            """.trimIndent(),
        )
            .param("projectId", projectId)
            .param("since", since)
            .param("limit", MAX_ITEMS)
            .query { rs, _ ->
                Row(
                    rs.getLong("id"),
                    rs.getString("task_id"),
                    rs.getString("from_state"),
                    rs.getString("to_state"),
                    rs.getString("actor"),
                    rs.getString("reason"),
                    rs.getLong("at"),
                )
            }
            .list()

    private data class Row(val id: Long, val taskId: String, val from: String, val to: String, val actor: String, val reason: String?, val at: Long)

    companion object {
        const val DEFAULT_DAYS = 7
        const val MAX_DAYS = 365
        private const val MAX_ITEMS = 1000
        private const val DIRECTOR_ACTOR = "director"
        private const val KIND_REVIEW = "review"
        private const val KIND_APPROVED = "approved"
        private val GRADED_STATES = setOf(TaskState.REVIEW.label, TaskState.DONE.label)
        private val DIRECTOR_STATES = setOf(TaskState.QUESTION.label, TaskState.BLOCKED.label, TaskState.REVIEW.label)
    }
}
