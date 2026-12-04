package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.report.Activities
import io.github.kitoha.ilgaemi.report.Activity
import io.github.kitoha.ilgaemi.task.AmbiguousTaskException
import io.github.kitoha.ilgaemi.task.InvalidTaskRequestException
import io.github.kitoha.ilgaemi.task.TaskNotFoundException
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.vault.TaskId
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URI

private const val MAX_ACTIVITIES = 200
private const val DEFAULT_ACTIVITIES = "50"

@RestController
class ActivityController(private val activities: Activities, private val query: TaskQuery) {

    @GetMapping("/api/projects/{id}/activities")
    fun ofProject(
        @PathVariable id: String,
        @RequestParam(defaultValue = DEFAULT_ACTIVITIES) limit: String,
    ): ResponseEntity<ActivityList> {
        if (query.projects().none { it.id == id }) throw UnknownActivityProjectException(id)
        return ResponseEntity.ok(ActivityList(activities.ofProject(id, parsed(limit))))
    }

    @GetMapping("/api/tasks/{id}/activities")
    fun ofTask(
        @PathVariable id: String,
        @RequestParam(required = false) project: String?,
        @RequestParam(defaultValue = DEFAULT_ACTIVITIES) limit: String,
    ): ResponseEntity<ActivityList> {
        if (!TaskId.isValid(id)) throw InvalidTaskRequestException("업무 ID는 T와 숫자 두 자리 이상이어야 해요: '$id'")
        val projectId = query.locate(TaskId.of(id), project)
        return ResponseEntity.ok(ActivityList(activities.ofTask(projectId, id, parsed(limit))))
    }

    @ExceptionHandler
    fun unknownProject(exception: UnknownActivityProjectException) =
        problem(HttpStatus.NOT_FOUND, "unknown-project", exception)

    @ExceptionHandler
    fun invalidRequest(exception: InvalidTaskRequestException) =
        problem(HttpStatus.BAD_REQUEST, "invalid-request", exception)

    @ExceptionHandler
    fun taskNotFound(exception: TaskNotFoundException) = problem(HttpStatus.NOT_FOUND, "task-not-found", exception)

    @ExceptionHandler
    fun ambiguousTask(exception: AmbiguousTaskException) = problem(HttpStatus.BAD_REQUEST, "ambiguous-task", exception)

    private fun problem(status: HttpStatus, type: String, exception: RuntimeException): ResponseEntity<ProblemDetail> {
        val problem = ProblemDetail.forStatusAndDetail(status, exception.message).apply {
            this.type = URI.create("/problems/$type")
        }
        return ResponseEntity.status(status).body(problem)
    }

    private fun parsed(limit: String): Int =
        limit.toIntOrNull()?.takeIf { it in 1..MAX_ACTIVITIES }
            ?: throw InvalidTaskRequestException("limit은 1~$MAX_ACTIVITIES 사이의 숫자여야 해요: '$limit'")

    data class ActivityList(val activities: List<Activity>)
}

class UnknownActivityProjectException(id: String) : RuntimeException("등록되지 않은 프로젝트예요: '$id'")
