package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.AmbiguousTaskException
import io.github.kitoha.ilgaemi.task.Board
import io.github.kitoha.ilgaemi.task.DocumentError
import io.github.kitoha.ilgaemi.task.History
import io.github.kitoha.ilgaemi.task.HistoryFilter
import io.github.kitoha.ilgaemi.task.Inbox
import io.github.kitoha.ilgaemi.task.ProjectError
import io.github.kitoha.ilgaemi.task.ProjectSummary
import io.github.kitoha.ilgaemi.task.TaskDetail
import io.github.kitoha.ilgaemi.task.TaskLink
import io.github.kitoha.ilgaemi.task.TaskNotFoundException
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskSummary
import io.github.kitoha.ilgaemi.task.TransitionView
import io.github.kitoha.ilgaemi.task.TreeComparison
import io.github.kitoha.ilgaemi.task.VerificationView
import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.VerificationRecord
import io.github.kitoha.ilgaemi.verify.VerificationRecords
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.nio.file.Path

@Component
class TaskReader(
    private val activeConfig: ActiveConfig,
    private val documents: TaskDocuments,
    private val verifications: VerificationRecords,
    private val historyReader: HistoryReader,
    @Qualifier("readerJdbcClient") private val reader: JdbcClient,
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
            tree = treeComparison(records),
            stopBlocks = stopBlocks(projectId, id.value),
        )
    }

    private fun stopBlocks(projectId: String, taskId: String): Int =
        reader.sql("select coalesce(sum(stop_blocks), 0) from sessions where project_id = :projectId and task_id = :taskId")
            .param("projectId", projectId)
            .param("taskId", taskId)
            .query(Int::class.java)
            .single()

    private fun treeComparison(records: List<VerificationRecord>): TreeComparison {
        val lastVerified = records.firstOrNull { it.grade == Grade.VERIFIED.code }
        val current = lastVerified?.let { verifications.currentTree(Path.of(it.repoPath)) }
        return TreeComparison(verified = lastVerified?.treeHash, current = current)
    }

    override fun history(projectId: String, filter: HistoryFilter, days: Int): History? {
        if (projectId !in projectIds()) return null
        return historyReader.read(projectId, filter, days)
    }

    private inner class Snapshot(val projectId: String, val tasks: List<StoredTaskDocument>) {

        private val byId = tasks.associateBy { it.document.id }
        private val latestEntries = latestEntries(projectId)
        private val grades = verifications.latestGrades(projectId)

        private fun treeSameIfReviewable(taskId: String, state: String): Boolean? {
            if (state != TaskState.REVIEW.label || grades[taskId] != Grade.VERIFIED.code) return null
            return treeComparison(verifications.forTask(projectId, taskId)).same
        }

        fun find(id: TaskId): StoredTaskDocument? = byId[id]

        fun summarize(stored: StoredTaskDocument): TaskSummary {
            val document = stored.document
            val entry = latestEntries[document.id.value]?.takeIf { it.to == document.state }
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
                grade = grades[document.id.value],
                treeSame = treeSameIfReviewable(document.id.value, document.state),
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
        private val INBOX_STATES = listOf(TaskState.QUESTION, TaskState.BLOCKED, TaskState.REVIEW)
    }
}
