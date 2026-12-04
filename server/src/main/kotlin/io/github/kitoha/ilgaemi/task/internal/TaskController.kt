package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.InvalidTaskRequestException
import io.github.kitoha.ilgaemi.task.RejectCategory
import io.github.kitoha.ilgaemi.task.RejectVerdict
import io.github.kitoha.ilgaemi.task.TaskCommands
import io.github.kitoha.ilgaemi.task.TaskDetail
import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.VerdictCard
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/tasks/{id}")
class TaskController(
    private val commands: TaskCommands,
    private val query: TaskQuery,
    private val doneVerification: DoneVerification,
    private val verdictCards: VerdictCards,
    private val redirection: Redirection,
) {

    @GetMapping
    fun detail(@PathVariable id: String, @RequestParam(required = false) project: String?): TaskDetail {
        val taskId = TaskRequests.taskId(id)
        return query.detail(query.locate(taskId, project), taskId)
    }

    @GetMapping("/verdict-card")
    fun verdictCard(@PathVariable id: String, @RequestParam(required = false) project: String?): VerdictCard {
        val taskId = TaskRequests.taskId(id)
        return verdictCards.card(query.locate(taskId, project), taskId)
    }

    @PostMapping("/approve")
    fun approve(@PathVariable id: String, @RequestParam(required = false) project: String?): TaskDetail {
        val taskId = TaskRequests.taskId(id)
        val projectId = query.locate(taskId, project)
        query.summary(projectId, taskId).approval?.blockedReason?.let { throw ApprovalBlockedException(it) }
        return act(id, projectId) { TaskEvent.Approve }
    }

    @PostMapping("/reject")
    fun reject(
        @PathVariable id: String,
        @RequestParam(required = false) project: String?,
        @RequestBody(required = false) request: RejectRequest?,
    ): TaskDetail = act(id, project) { rejection(request, RejectVerdict.REVISE) }

    @PostMapping("/redirect")
    fun redirect(
        @PathVariable id: String,
        @RequestParam(required = false) project: String?,
        @RequestBody(required = false) request: RejectRequest?,
    ): TaskDetail {
        val event = rejection(request, RejectVerdict.REDIRECT)
        val taskId = TaskRequests.taskId(id)
        val projectId = query.locate(taskId, project)
        redirection.redirect(projectId, taskId, event)
        return query.detail(projectId, taskId)
    }

    @PostMapping("/answer")
    fun answer(
        @PathVariable id: String,
        @RequestParam(required = false) project: String?,
        @RequestBody(required = false) request: AnswerRequest?,
    ): TaskDetail = act(id, project) {
        TaskEvent.Answer(TaskRequests.required(request?.text, "답변 내용(text)이 필요해요"))
    }

    @PostMapping("/verify")
    @ResponseStatus(HttpStatus.ACCEPTED)
    fun verify(@PathVariable id: String, @RequestParam(required = false) project: String?) {
        val taskId = TaskRequests.taskId(id)
        val projectId = query.locate(taskId, project)
        val state = query.stateOf(projectId, taskId)?.let(TaskState::fromLabel)
        if (state != TaskState.REVIEW) throw NotReviewableException(taskId, state)
        doneVerification.requireWorkingDirectory(projectId, taskId)
        doneVerification.reverify(projectId, taskId)
    }

    private fun act(rawId: String, project: String?, event: () -> TaskEvent): TaskDetail {
        val taskId = TaskRequests.taskId(rawId)
        val projectId = query.locate(taskId, project)
        commands.apply(projectId, taskId, event())
        return query.detail(projectId, taskId)
    }

    private fun rejection(request: RejectRequest?, verdict: RejectVerdict): TaskEvent.Reject {
        val reason = TaskRequests.required(request?.reason, "반려 사유(reason)가 필요해요")
        val category = request?.category?.takeIf { it.isNotBlank() }?.let { code ->
            RejectCategory.fromCode(code) ?: throw InvalidTaskRequestException(
                "반려 분류는 ${RejectCategory.entries.joinToString(", ") { it.code }} 중 하나여야 해요: '$code'",
            )
        }
        return TaskEvent.Reject(reason, category, verdict)
    }

    data class RejectRequest(val reason: String? = null, val category: String? = null)

    data class AnswerRequest(val text: String? = null)
}
