package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.api.internal.InvalidProjectRequestException
import io.github.kitoha.ilgaemi.api.internal.ProjectCandidate
import io.github.kitoha.ilgaemi.api.internal.ProjectConflictException
import io.github.kitoha.ilgaemi.api.internal.ProjectFolder
import io.github.kitoha.ilgaemi.api.internal.ProjectNotRegisteredException
import io.github.kitoha.ilgaemi.api.internal.ProjectRegistrar
import io.github.kitoha.ilgaemi.api.internal.ProjectRequest
import io.github.kitoha.ilgaemi.api.internal.RegisteredProject
import io.github.kitoha.ilgaemi.api.internal.UnusableGitFolderException
import io.github.kitoha.ilgaemi.shared.config.ConfigRejectedException
import io.github.kitoha.ilgaemi.shared.config.UneditableConfigException
import io.github.kitoha.ilgaemi.vault.DirectionAnswers
import io.github.kitoha.ilgaemi.vault.DirectionTask
import io.github.kitoha.ilgaemi.vault.DirectionTaskBusyException
import io.github.kitoha.ilgaemi.vault.DirectionTaskStartedException
import io.github.kitoha.ilgaemi.vault.DirectionTasks
import io.github.kitoha.ilgaemi.vault.NoDirectionTaskException
import io.github.kitoha.ilgaemi.vault.UnknownProjectException
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import java.net.URI

@RestController
class ProjectRegistrationController(
    private val registrar: ProjectRegistrar,
    private val directionTasks: DirectionTasks,
) {

    @GetMapping("/api/project-folders")
    fun folder(@RequestParam path: String): ProjectFolder = registrar.folder(path)

    @GetMapping("/api/project-candidates")
    fun candidates(): List<ProjectCandidate> = registrar.candidates()

    @PostMapping("/api/projects")
    @ResponseStatus(HttpStatus.CREATED)
    fun register(@RequestBody request: ProjectRequest): RegisteredProject = registrar.register(request)

    @PutMapping("/api/projects/{id}")
    fun update(@PathVariable id: String, @RequestBody request: ProjectRequest): RegisteredProject =
        registrar.update(id, request)

    @GetMapping("/api/projects/{id}/direction-task")
    fun directionTask(@PathVariable id: String): DirectionTask =
        directionTasks.find(id) ?: throw NoDirectionTaskException(id)

    @PutMapping("/api/projects/{id}/direction-task")
    fun answerDirection(@PathVariable id: String, @RequestBody request: DirectionAnswersRequest): DirectionTask =
        directionTasks.answer(id, request.toAnswers())

    private fun DirectionAnswersRequest.toAnswers(): DirectionAnswers {
        val answers = listOf(building, mustKeep, mustNotDo).map { it.orEmpty().trim() }
        if (answers.first().isEmpty()) throw InvalidProjectRequestException("무엇을 만드는지(building)는 답해 주세요")
        if (answers.any { it.length > MAX_ANSWER_LENGTH }) {
            throw InvalidProjectRequestException("답 하나는 ${MAX_ANSWER_LENGTH}자를 넘을 수 없어요")
        }
        return DirectionAnswers(answers[0], answers[1], answers[2])
    }

    @ExceptionHandler
    fun noDirectionTask(failure: NoDirectionTaskException) =
        problem(HttpStatus.NOT_FOUND, "/problems/no-direction-task", failure)

    @ExceptionHandler
    fun directionStarted(failure: DirectionTaskStartedException) =
        problem(HttpStatus.CONFLICT, "/problems/invalid-transition", failure)

    @ExceptionHandler
    fun directionBusy(failure: DirectionTaskBusyException) = problem(HttpStatus.CONFLICT, "/problems/conflict", failure)

    @ExceptionHandler
    fun unknownProject(failure: UnknownProjectException) =
        problem(HttpStatus.NOT_FOUND, "/problems/unknown-project", failure)

    @ExceptionHandler
    fun vaultUnavailable(failure: VaultUnavailableException) =
        problem(HttpStatus.CONFLICT, "/problems/vault-unavailable", failure)

    @ExceptionHandler
    fun invalid(failure: InvalidProjectRequestException) = problem(HttpStatus.BAD_REQUEST, "/problems/invalid-request", failure)

    @ExceptionHandler
    fun unknown(failure: ProjectNotRegisteredException) = problem(HttpStatus.NOT_FOUND, "/problems/unknown-project", failure)

    @ExceptionHandler
    fun conflict(failure: ProjectConflictException) = problem(HttpStatus.CONFLICT, "/problems/project-conflict", failure)

    @ExceptionHandler
    fun rejected(failure: ConfigRejectedException) = problem(HttpStatus.CONFLICT, "/problems/project-conflict", failure)

    @ExceptionHandler
    fun uneditable(failure: UneditableConfigException) =
        problem(HttpStatus.CONFLICT, "/problems/config-not-editable", failure)

    @ExceptionHandler
    fun unusableGitFolder(failure: UnusableGitFolderException): ProblemDetail =
        problem(HttpStatus.CONFLICT, failure.problem.type, failure).apply {
            failure.problem.command?.let { setProperty("command", it) }
            failure.problem.repository?.let { setProperty("repository", it) }
        }

    private fun problem(status: HttpStatus, type: String, failure: RuntimeException): ProblemDetail =
        ProblemDetail.forStatusAndDetail(status, failure.message.orEmpty()).apply { this.type = URI.create(type) }

    data class DirectionAnswersRequest(
        val building: String? = null,
        val mustKeep: String? = null,
        val mustNotDo: String? = null,
    )

    private companion object {
        const val MAX_ANSWER_LENGTH = 2000
    }
}
