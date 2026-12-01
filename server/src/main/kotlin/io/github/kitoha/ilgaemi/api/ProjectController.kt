package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.task.Board
import io.github.kitoha.ilgaemi.session.SessionAttention
import io.github.kitoha.ilgaemi.session.SessionAttentions
import io.github.kitoha.ilgaemi.task.ProjectError
import io.github.kitoha.ilgaemi.task.TaskSummary
import io.github.kitoha.ilgaemi.task.History
import io.github.kitoha.ilgaemi.task.HistoryFilter
import io.github.kitoha.ilgaemi.task.Inbox
import io.github.kitoha.ilgaemi.task.ProjectSummary
import io.github.kitoha.ilgaemi.task.TaskQuery
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URI

private const val MAX_HISTORY_DAYS = 365

@RestController
class ProjectController(
    private val query: TaskQuery,
    private val sessionAttentions: SessionAttentions,
) {

    @GetMapping("/api/projects")
    fun projects(): List<ProjectSummary> = query.projects()

    @GetMapping("/api/projects/{id}/tasks")
    fun board(@PathVariable id: String): ResponseEntity<Any> {
        val board: Board = query.board(id) ?: return unknownProject(id)
        return ResponseEntity.ok(board)
    }

    @GetMapping("/api/projects/{id}/history")
    fun history(
        @PathVariable id: String,
        @RequestParam(defaultValue = "all") filter: String,
        @RequestParam(defaultValue = "7") days: String,
    ): ResponseEntity<Any> {
        val parsedFilter = HistoryFilter.fromCode(filter)
            ?: return invalidRequest("filter는 ${HistoryFilter.entries.joinToString(", ") { it.code }} 중 하나여야 해요: '$filter'")
        val parsedDays = days.toIntOrNull()?.takeIf { it in 1..MAX_HISTORY_DAYS }
            ?: return invalidRequest("days는 1~$MAX_HISTORY_DAYS 사이의 숫자여야 해요: '$days'")
        val history: History = query.history(id, parsedFilter, parsedDays) ?: return unknownProject(id)
        return ResponseEntity.ok(history)
    }

    @GetMapping("/api/inbox")
    fun inbox(): InboxResponse {
        val inbox = query.inbox()
        return InboxResponse(inbox.items, inbox.counts, inbox.projectErrors, sessionAttentions.current().map(::AttentionItem))
    }

    private fun invalidRequest(detail: String): ResponseEntity<Any> {
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail).apply {
            type = URI.create("/problems/invalid-request")
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(problem)
    }

    private fun unknownProject(id: String): ResponseEntity<Any> {
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "등록되지 않은 프로젝트예요: '$id'").apply {
            type = URI.create("/problems/unknown-project")
        }
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem)
    }
}

data class InboxResponse(
    val items: List<TaskSummary>,
    val counts: Map<String, Int>,
    val projectErrors: List<ProjectError>,
    val attention: List<AttentionItem>,
)

data class AttentionItem(
    val kind: String,
    val sessionId: String,
    val projectId: String,
    val taskId: String?,
    val role: String?,
    val reason: String,
    val at: Long,
) {
    constructor(source: SessionAttention) : this(
        source.kind.code,
        source.sessionId,
        source.projectId,
        source.taskId,
        source.role,
        source.reason,
        source.at.toEpochMilli(),
    )
}
