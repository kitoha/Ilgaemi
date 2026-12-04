package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.InvalidTaskRequestException
import io.github.kitoha.ilgaemi.task.TaskDetail
import io.github.kitoha.ilgaemi.task.TaskNotFoundException
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskDraft
import io.github.kitoha.ilgaemi.vault.TaskId
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
class TaskCreationController(
    private val documents: TaskDocuments,
    private val query: TaskQuery,
) {

    @PostMapping("/api/projects/{id}/tasks")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@PathVariable id: String, @RequestBody request: NewTaskRequest): TaskDetail {
        val title = singleLine(TaskRequests.required(request.title, "업무 제목(title)이 필요해요"), "제목", MAX_TITLE)
        val role = request.role?.takeIf { it.isNotBlank() }?.let { singleLine(it, "역할", MAX_ROLE) }
        val deps = request.deps.orEmpty().distinct().map(TaskRequests::taskId)
        deps.forEach { requireExisting(id, it) }
        val draft = TaskDraft(TaskState.TODO.label, role, deps, TaskNotes.newBody(title, request.description))
        val created = documents.create(id, draft)
        return query.detail(id, created.document.id)
    }

    private fun requireExisting(projectId: String, dep: TaskId) {
        if (documents.read(projectId, dep) == null) throw TaskNotFoundException(dep, projectId)
    }

    private fun singleLine(raw: String, name: String, limit: Int): String {
        val text = raw.trim()
        if (text.any { it.isISOControl() }) throw InvalidTaskRequestException("$name 은(는) 한 줄이어야 해요")
        if (text.length > limit) throw InvalidTaskRequestException("$name 은(는) ${limit}자를 넘을 수 없어요")
        return text
    }

    data class NewTaskRequest(
        val title: String? = null,
        val description: String? = null,
        val role: String? = null,
        val deps: List<String>? = null,
    )

    private companion object {
        const val MAX_TITLE = 200
        const val MAX_ROLE = 40
    }
}
