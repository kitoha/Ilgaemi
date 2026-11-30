package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.InvalidTaskRequestException
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.verify.FileDiff
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/tasks/{id}/files")
class TaskFilesController(
    private val query: TaskQuery,
    private val files: TaskFiles,
) {

    @GetMapping
    fun list(@PathVariable id: String, @RequestParam(required = false) project: String?): TaskFileList {
        val taskId = TaskRequests.taskId(id)
        return files.list(query.locate(taskId, project), taskId)
    }

    @GetMapping("/diff")
    fun diff(
        @PathVariable id: String,
        @RequestParam(required = false) project: String?,
        @RequestParam(required = false) path: String?,
    ): FileDiff {
        val taskId = TaskRequests.taskId(id)
        val requested = path ?: throw InvalidTaskRequestException("diff를 볼 파일 경로(path)가 필요해요")
        return files.diff(query.locate(taskId, project), taskId, requested)
    }
}
