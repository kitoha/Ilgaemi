package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.vault.TaskId
import java.time.Instant

interface TaskQuery {

    fun projects(): List<ProjectSummary>

    fun board(projectId: String): Board?

    fun inbox(): Inbox

    fun locate(id: TaskId, projectId: String?): String

    fun summary(projectId: String, id: TaskId): TaskSummary

    fun detail(projectId: String, id: TaskId): TaskDetail

    fun history(projectId: String, filter: HistoryFilter, days: Int): History?

    fun transitionsSince(projectId: String, since: Instant): List<TaskTransition>

    fun stateOf(projectId: String, id: TaskId): String?
}

enum class HistoryFilter(val code: String) {
    ALL("all"),
    DIRECTOR("director"),
    FAILED("failed"),
    APPROVED("approved"),
    ;

    companion object {
        fun fromCode(code: String): HistoryFilter? = entries.firstOrNull { it.code == code }
    }
}

data class History(
    val projectId: String,
    val filter: String,
    val days: Int,
    val counts: Map<String, Int>,
    val items: List<HistoryItem>,
    val error: String? = null,
)

data class HistoryItem(
    val id: Long,
    val at: Long,
    val actor: String,
    val role: String?,
    val taskId: String,
    val taskTitle: String?,
    val from: String,
    val to: String,
    val kind: String,
    val lines: List<SummaryLine>,
    val commit: String?,
    val grade: String?,
    val gradeReason: String?,
)

data class SummaryLine(val label: String, val text: String)

data class ProjectSummary(
    val id: String,
    val total: Int,
    val counts: Map<String, Int>,
    val nextTodo: TaskLink?,
    val error: String? = null,
)

data class Board(
    val projectId: String,
    val tasks: List<TaskSummary>,
    val invalidDocuments: List<DocumentError>,
    val error: String? = null,
)

data class DocumentError(val docPath: String, val reason: String)

data class Inbox(
    val items: List<TaskSummary>,
    val counts: Map<String, Int>,
    val projectErrors: List<ProjectError>,
)

data class ProjectError(val projectId: String, val reason: String)

data class TaskLink(val id: String, val title: String?, val state: String?)

data class TaskSummary(
    val projectId: String,
    val id: String,
    val title: String,
    val state: String,
    val role: String?,
    val docPath: String,
    val deps: List<TaskLink>,
    val waitingSince: Long?,
    val summary: String?,
    val grade: String?,
    val documentError: String?,
    val treeSame: Boolean? = null,
    val approval: Approval? = null,
)

data class Approval(val blockedReason: String?, val newTestBaseline: Int? = null)

data class TaskDetail(
    val task: TaskSummary,
    val body: String,
    val question: Question?,
    val waitingTasks: List<TaskLink>,
    val transitions: List<TransitionView>,
    val verifications: List<VerificationView>,
    val tree: TreeComparison,
    val stopBlocks: Int,
    val gradeVerificationId: String? = null,
    val reviewHold: String? = null,
)

data class Question(val text: String, val options: List<String>)

data class TaskTransition(
    val taskId: String,
    val from: String,
    val to: String,
    val actor: String,
    val reason: String?,
    val at: Long,
)

data class TransitionView(
    val from: String,
    val to: String,
    val actor: String,
    val reason: String?,
    val at: Long,
)

data class VerificationView(
    val id: String,
    val kind: String,
    val grade: String,
    val treeHash: String,
    val exitCode: Int?,
    val testCount: Int?,
    val startedAt: Long,
    val finishedAt: Long?,
    val outputTail: String?,
    val reason: String?,
)

data class TreeComparison(val verified: String?, val current: String?, val folderProblem: String? = null) {
    val same: Boolean
        get() = verified != null && verified == current
}

class TaskNotFoundException(val id: TaskId, val projectId: String?) :
    RuntimeException(
        if (projectId == null) "업무 $id 를 찾을 수 없어요" else "프로젝트 '$projectId'에서 업무 $id 를 찾을 수 없어요",
    )

class AmbiguousTaskException(val id: TaskId, val projectIds: List<String>) :
    RuntimeException("업무 $id 가 여러 프로젝트(${projectIds.joinToString(", ")})에 있어요. project를 붙여 주세요")

class InvalidTaskRequestException(message: String) : RuntimeException(message)
