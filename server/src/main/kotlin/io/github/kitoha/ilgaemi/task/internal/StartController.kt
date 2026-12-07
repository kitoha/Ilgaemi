package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.shared.auth.HookToken
import io.github.kitoha.ilgaemi.vault.TaskId
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
class StartController(
    private val hookToken: HookToken,
    private val targets: StartTargets,
) {

    @PostMapping("/api/ant/start", produces = [MediaType.TEXT_PLAIN_VALUE + ";charset=UTF-8"])
    fun start(
        @RequestHeader(HttpHeaders.AUTHORIZATION, required = false) authorization: String?,
        @RequestParam cwd: String,
        @RequestParam(required = false) repository: String?,
        @RequestParam(required = false) task: String?,
        @RequestParam(required = false) project: String?,
    ): String {
        if (!hookToken.matches(authorization)) throw AntUnauthorizedException()
        val requested: TaskId? = task?.takeIf { it.isNotBlank() }?.let(TaskRequests::taskId)
        val target = targets.resolve(
            folders = listOfNotNull(cwd, repository?.takeIf { it.isNotBlank() }),
            requested = requested,
            projectName = project?.takeIf { it.isNotBlank() },
        )
        return listOf(target.task.value, target.project.orEmpty(), target.moveTo?.toString().orEmpty())
            .joinToString("\n", postfix = "\n")
    }
}
