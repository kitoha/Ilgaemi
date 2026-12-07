package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.shared.auth.HookToken
import io.github.kitoha.ilgaemi.task.InvalidTaskRequestException
import io.github.kitoha.ilgaemi.task.ReviewMissingException
import io.github.kitoha.ilgaemi.task.ReviewRequirement
import io.github.kitoha.ilgaemi.task.TaskCommands
import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskSummary
import io.github.kitoha.ilgaemi.vault.TaskId
import org.springframework.http.HttpHeaders
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/ant/tasks/{id}")
class AntController(
    private val hookToken: HookToken,
    private val commands: TaskCommands,
    private val query: TaskQuery,
    private val doneVerification: DoneVerification,
    private val reviewRequirement: ReviewRequirement,
) {

    @PostMapping("/claim")
    fun claim(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @PathVariable id: String,
        @RequestParam(required = false) project: String?,
    ): TaskSummary = declare(authorization, id, project) { TaskEvent.Claim }

    @PostMapping("/ask")
    fun ask(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @PathVariable id: String,
        @RequestParam(required = false) project: String?,
        @RequestParam(required = false) reason: String?,
        @RequestParam(name = "option", required = false) options: List<String>?,
    ): TaskSummary = declare(authorization, id, project) {
        TaskEvent.Ask(TaskRequests.required(reason, "질문 내용(reason)이 필요해요"), options.orEmpty())
    }

    @PostMapping("/wait")
    fun wait(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @PathVariable id: String,
        @RequestParam(required = false) project: String?,
        @RequestParam(required = false) on: String?,
    ): TaskSummary = declare(authorization, id, project) {
        TaskEvent.Wait(TaskRequests.taskId(TaskRequests.required(on, "기다릴 업무(on)가 필요해요")))
    }

    @PostMapping("/done")
    fun done(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @PathVariable id: String,
        @RequestParam(required = false) project: String?,
    ): TaskSummary = declare(
        authorization,
        id,
        project,
        beforehand = { projectId, taskId ->
            if (query.stateOf(projectId, taskId) == TaskState.IN_PROGRESS.label) {
                doneVerification.requireWorkingDirectory(projectId, taskId)
                reviewRequirement.missing(projectId, taskId)?.let { throw ReviewMissingException(it) }
            }
        },
        afterwards = { projectId, taskId -> doneVerification.start(projectId, taskId) },
    ) { TaskEvent.Done }

    private fun declare(
        authorization: String?,
        rawId: String,
        project: String?,
        beforehand: (String, TaskId) -> Unit = { _, _ -> },
        afterwards: (String, TaskId) -> Unit = { _, _ -> },
        event: () -> TaskEvent,
    ): TaskSummary {
        if (!hookToken.matches(authorization)) throw AntUnauthorizedException()
        val id = TaskRequests.taskId(rawId)
        val projectId = query.locate(id, project)
        beforehand(projectId, id)
        commands.apply(projectId, id, event())
        afterwards(projectId, id)
        return query.summary(projectId, id)
    }
}

class AntUnauthorizedException : RuntimeException("훅 토큰이 없거나 맞지 않아요")

object TaskRequests {

    fun required(value: String?, message: String): String =
        value?.takeIf { it.isNotBlank() } ?: throw InvalidTaskRequestException(message)

    fun taskId(raw: String): TaskId =
        if (TaskId.isValid(raw)) {
            TaskId.of(raw)
        } else {
            throw InvalidTaskRequestException("업무 ID는 T와 숫자 두 자리 이상이어야 해요: '$raw'")
        }
}
