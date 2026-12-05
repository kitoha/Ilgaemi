package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.AmbiguousTaskException
import io.github.kitoha.ilgaemi.task.Approval
import io.github.kitoha.ilgaemi.task.Board
import io.github.kitoha.ilgaemi.task.DocumentError
import io.github.kitoha.ilgaemi.task.FolderPurpose
import io.github.kitoha.ilgaemi.task.History
import io.github.kitoha.ilgaemi.task.HistoryFilter
import io.github.kitoha.ilgaemi.task.Inbox
import io.github.kitoha.ilgaemi.task.ProjectError
import io.github.kitoha.ilgaemi.task.ProjectSummary
import io.github.kitoha.ilgaemi.task.ReviewRequirement
import io.github.kitoha.ilgaemi.task.TaskDetail
import io.github.kitoha.ilgaemi.task.TaskFolder
import io.github.kitoha.ilgaemi.task.TaskFolders
import io.github.kitoha.ilgaemi.task.TaskLink
import io.github.kitoha.ilgaemi.task.TaskNotFoundException
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskSummary
import io.github.kitoha.ilgaemi.task.TaskTransition
import io.github.kitoha.ilgaemi.task.TransitionView
import io.github.kitoha.ilgaemi.task.TreeComparison
import io.github.kitoha.ilgaemi.task.VerificationView
import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.VerificationRecord
import io.github.kitoha.ilgaemi.verify.VerificationRecords
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.nio.file.Path
import java.time.Instant

@Component
class TaskReader(
    private val activeConfig: ActiveConfig,
    private val documents: TaskDocuments,
    private val verifications: VerificationRecords,
    private val historyReader: HistoryReader,
    private val folders: TaskFolders,
    @Qualifier("readerJdbcClient") private val reader: JdbcClient,
    private val reviewRequirement: ReviewRequirement,
) : TaskQuery {

    override fun projects(): List<ProjectSummary> = projectIds().map { projectId ->
        val tasks = try {
            documents.scan(projectId).tasks
        } catch (unavailable: VaultUnavailableException) {
            return@map ProjectSummary(projectId, 0, emptyMap(), null, unavailable.message)
        }
        ProjectSummary(
            id = projectId,
            total = tasks.size,
            counts = TaskState.entries.associate { state -> state.label to tasks.count { it.document.state == state.label } },
            nextTodo = tasks.firstOrNull { it.document.state == TaskState.TODO.label }?.let { it.link() },
        )
    }

    override fun board(projectId: String): Board? {
        if (projectId !in projectIds()) return null
        val scan = try {
            documents.scan(projectId)
        } catch (unavailable: VaultUnavailableException) {
            return Board(projectId, emptyList(), emptyList(), unavailable.message)
        }
        val snapshot = Snapshot(projectId, scan.tasks)
        return Board(
            projectId = projectId,
            tasks = scan.tasks.map { snapshot.summarize(it) },
            invalidDocuments = scan.invalid.map { DocumentError(it.docPath, it.reason) },
        )
    }

    override fun inbox(): Inbox {
        val projectErrors = mutableListOf<ProjectError>()
        val items = projectIds().flatMap { projectId ->
            val tasks = try {
                documents.scan(projectId).tasks
            } catch (unavailable: VaultUnavailableException) {
                projectErrors += ProjectError(projectId, unavailable.message.orEmpty())
                return@flatMap emptyList()
            }
            val snapshot = Snapshot(projectId, tasks)
            snapshot.tasks
                .filter { TaskState.fromLabel(it.document.state) in INBOX_STATES }
                .map { snapshot.summarize(it) }
        }.sortedWith(compareBy(nullsFirst()) { it.waitingSince })
        return Inbox(
            items = items,
            counts = INBOX_STATES.associate { state -> state.label to items.count { it.state == state.label } },
            projectErrors = projectErrors,
        )
    }

    override fun locate(id: TaskId, projectId: String?): String {
        if (projectId != null) {
            if (projectId !in projectIds() || documents.read(projectId, id) == null) throw TaskNotFoundException(id, projectId)
            return projectId
        }
        val found = projectIds().filter { projectId ->
            try {
                documents.read(projectId, id) != null
            } catch (unavailable: VaultUnavailableException) {
                false
            }
        }
        return when (found.size) {
            0 -> throw TaskNotFoundException(id, null)
            1 -> found.single()
            else -> throw AmbiguousTaskException(id, found)
        }
    }

    override fun summary(projectId: String, id: TaskId): TaskSummary {
        val snapshot = Snapshot(projectId, documents.scan(projectId).tasks)
        return snapshot.summarize(snapshot.find(id) ?: throw TaskNotFoundException(id, projectId))
    }

    override fun stateOf(projectId: String, id: TaskId): String? = documents.read(projectId, id)?.document?.state

    override fun detail(projectId: String, id: TaskId): TaskDetail {
        val snapshot = Snapshot(projectId, documents.scan(projectId).tasks)
        val stored = snapshot.find(id) ?: throw TaskNotFoundException(id, projectId)
        val records = verifications.forTask(projectId, id.value)
        val evidence = evidenceOf(projectId, id, stored.document.state, records)
        return TaskDetail(
            task = snapshot.summarize(stored),
            body = stored.document.body,
            question = TaskNotes.question(stored.document.body)
                .takeIf { stored.document.state == TaskState.QUESTION.label },
            waitingTasks = snapshot.tasks.filter { id in it.document.deps }.map { it.link() },
            transitions = transitions(projectId, id.value),
            verifications = records.map {
                VerificationView(it.id, it.kind, it.grade, it.treeHash, it.exitCode, it.testCount, it.startedAt, it.finishedAt, it.outputTail, it.reason)
            },
            tree = treeComparison(evidence),
            stopBlocks = stopBlocks(projectId, id.value),
            gradeVerificationId = evidence.gradeRecord?.id,
            reviewHold = reviewHold(projectId, id, stored.document.state, records),
        )
    }

    private fun reviewHold(projectId: String, id: TaskId, state: String, records: List<VerificationRecord>): String? {
        if (state != TaskState.IN_PROGRESS.label) return null
        val lastFull = records.filter { it.kind == VerificationKind.FULL.code && it.finishedAt != null }.maxByOrNull { it.startedAt }
        if (lastFull == null || (lastFull.grade != Grade.VERIFIED.code && !lastFull.testCountDecreased)) return null
        reviewRequirement.missing(projectId, id) ?: return null
        return REVIEW_HOLD
    }

    private fun stopBlocks(projectId: String, taskId: String): Int =
        reader.sql("select coalesce(sum(stop_blocks), 0) from sessions where project_id = :projectId and task_id = :taskId")
            .param("projectId", projectId)
            .param("taskId", taskId)
            .query(Int::class.java)
            .single()

    private fun evidenceOf(projectId: String, id: TaskId, state: String, records: List<VerificationRecord>): Evidence {
        val reviewable = state == TaskState.REVIEW.label
        val verifying = records.any { it.kind == VerificationKind.FULL.code && it.finishedAt == null }
        if (state == TaskState.DONE.label || (!reviewable && records.isEmpty())) return Evidence(records, verifying)
        return when (val folder = folders.find(projectId, id, FolderPurpose.APPROVAL)) {
            is TaskFolder.Found -> Evidence(records.filter { Path.of(it.repoPath) == folder.repository }, verifying)
            is TaskFolder.Missing -> Evidence(emptyList(), verifying, folder.reason.takeIf { reviewable })
        }
    }

    private fun approvalOf(evidence: Evidence, comparison: TreeComparison?): Approval =
        ApprovalRules.judge(evidence.verifying, evidence.folderProblem, evidence.gradeRecord, evidence.passedTrees) {
            evidence.gradeRecord?.let { record ->
                comparison?.current?.takeIf { record.grade == Grade.VERIFIED.code }
                    ?: verifications.currentTree(Path.of(record.repoPath))
            }
        }

    private fun treeComparison(evidence: Evidence): TreeComparison {
        val baseline = evidence.comparisonBaseline
        val current = baseline?.let { verifications.currentTree(Path.of(it.repoPath)) }
        return TreeComparison(verified = baseline?.treeHash, current = current, folderProblem = evidence.folderProblem)
    }

    private class Evidence(records: List<VerificationRecord>, val verifying: Boolean, val folderProblem: String? = null) {

        val fullRecords: List<VerificationRecord> = records.filter { it.kind == VerificationKind.FULL.code }

        val gradeRecord: VerificationRecord? = fullRecords.firstOrNull { it.finishedAt != null }

        val passedTrees: Set<String> = fullRecords.filter { it.grade == Grade.VERIFIED.code }.map { it.treeHash }.toSet()

        val comparisonBaseline: VerificationRecord? = ApprovalRules.comparisonBaseline(fullRecords)
    }

    override fun history(projectId: String, filter: HistoryFilter, days: Int): History? {
        if (projectId !in projectIds()) return null
        return historyReader.read(projectId, filter, days)
    }

    override fun transitionsSince(projectId: String, since: Instant): List<TaskTransition> =
        reader.sql(
            """
            select task_id, from_state, to_state, actor, reason, at from task_transitions
            where project_id = :projectId and at >= :since
            order by at, id
            """.trimIndent(),
        )
            .param("projectId", projectId)
            .param("since", since.toEpochMilli())
            .query { rs, _ ->
                TaskTransition(
                    rs.getString("task_id"),
                    rs.getString("from_state"),
                    rs.getString("to_state"),
                    rs.getString("actor"),
                    rs.getString("reason"),
                    rs.getLong("at"),
                )
            }
            .list()

    private inner class Snapshot(val projectId: String, val tasks: List<StoredTaskDocument>) {

        private val byId = tasks.associateBy { it.document.id }
        private val latestEntries = latestEntries(projectId)
        private val grades = verifications.latestGrades(projectId)

        fun find(id: TaskId): StoredTaskDocument? = byId[id]

        fun summarize(stored: StoredTaskDocument): TaskSummary {
            val document = stored.document
            val entry = latestEntries[document.id.value]?.takeIf { it.to == document.state }
            val closed = document.state == TaskState.DONE.label
            val reviewing = document.state == TaskState.REVIEW.label
            val evidence = if (reviewing || (!closed && grades.containsKey(document.id.value))) {
                evidenceOf(projectId, document.id, document.state, verifications.forTask(projectId, document.id.value))
            } else {
                null
            }
            val grade = if (closed) grades[document.id.value] else evidence?.gradeRecord?.grade
            val comparison = evidence
                ?.takeIf { reviewing && grade == Grade.VERIFIED.code }
                ?.let { treeComparison(it) }
            return TaskSummary(
                projectId = projectId,
                id = document.id.value,
                title = document.title,
                state = document.state,
                role = document.role,
                docPath = stored.docPath,
                deps = document.deps.map { dep -> byId[dep]?.link() ?: TaskLink(dep.value, null, null) },
                waitingSince = entry?.at,
                summary = entry?.reason,
                grade = grade,
                treeSame = comparison?.same,
                approval = evidence?.takeIf { reviewing }?.let { approvalOf(it, comparison) },
                documentError = if (TaskState.fromLabel(document.state) == null) {
                    "state '${document.state}'는 알 수 없는 상태예요. ${TaskState.entries.joinToString(" | ") { it.label }} 중 하나로 고쳐 주세요"
                } else {
                    null
                },
            )
        }
    }

    private fun StoredTaskDocument.link() = TaskLink(document.id.value, document.title, document.state)

    private fun latestEntries(projectId: String): Map<String, TransitionView> =
        reader.sql(
            """
            select t.task_id, t.from_state, t.to_state, t.actor, t.reason, t.at
            from task_transitions t
            where t.project_id = :projectId
              and t.id = (select max(l.id) from task_transitions l where l.project_id = t.project_id and l.task_id = t.task_id)
            """.trimIndent(),
        )
            .param("projectId", projectId)
            .query { rs, _ ->
                rs.getString("task_id") to TransitionView(
                    rs.getString("from_state"),
                    rs.getString("to_state"),
                    rs.getString("actor"),
                    rs.getString("reason"),
                    rs.getLong("at"),
                )
            }
            .list()
            .toMap()

    private fun transitions(projectId: String, taskId: String): List<TransitionView> =
        reader.sql(
            """
            select from_state, to_state, actor, reason, at from task_transitions
            where project_id = :projectId and task_id = :taskId
            order by id desc
            """.trimIndent(),
        )
            .param("projectId", projectId)
            .param("taskId", taskId)
            .query { rs, _ ->
                TransitionView(rs.getString("from_state"), rs.getString("to_state"), rs.getString("actor"), rs.getString("reason"), rs.getLong("at"))
            }
            .list()

    private fun projectIds(): List<String> = activeConfig.projects().map { it.name }

    companion object {
        const val REVIEW_HOLD =
            "전체 검사는 통과했지만 마지막 코드 변경 뒤 검토가 없어서 리뷰 대기로 옮기지 않았어요. 개미가 검토를 받고 다시 퇴근을 선언하면 옮겨져요."
        private val INBOX_STATES = listOf(TaskState.QUESTION, TaskState.BLOCKED, TaskState.REVIEW)
    }
}
