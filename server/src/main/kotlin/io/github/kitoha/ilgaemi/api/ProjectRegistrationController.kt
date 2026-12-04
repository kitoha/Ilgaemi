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
class ProjectRegistrationController(private val registrar: ProjectRegistrar) {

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
}
