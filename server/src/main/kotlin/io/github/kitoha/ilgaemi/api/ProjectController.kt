package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.task.Board
import io.github.kitoha.ilgaemi.task.Inbox
import io.github.kitoha.ilgaemi.task.ProjectSummary
import io.github.kitoha.ilgaemi.task.TaskQuery
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RestController
import java.net.URI

@RestController
class ProjectController(private val query: TaskQuery) {

    @GetMapping("/api/projects")
    fun projects(): List<ProjectSummary> = query.projects()

    @GetMapping("/api/projects/{id}/tasks")
    fun board(@PathVariable id: String): ResponseEntity<Any> {
        val board: Board = query.board(id) ?: return unknownProject(id)
        return ResponseEntity.ok(board)
    }

    @GetMapping("/api/inbox")
    fun inbox(): Inbox = query.inbox()

    private fun unknownProject(id: String): ResponseEntity<Any> {
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "등록되지 않은 프로젝트예요: '$id'").apply {
            type = URI.create("/problems/unknown-project")
        }
        return ResponseEntity.status(HttpStatus.NOT_FOUND).body(problem)
    }
}
