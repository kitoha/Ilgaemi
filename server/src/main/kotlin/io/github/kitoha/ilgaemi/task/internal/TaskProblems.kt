package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.AmbiguousTaskException
import io.github.kitoha.ilgaemi.task.InvalidTaskRequestException
import io.github.kitoha.ilgaemi.task.InvalidTransitionException
import io.github.kitoha.ilgaemi.task.ReviewMissingException
import io.github.kitoha.ilgaemi.task.TaskDocumentConflictException
import io.github.kitoha.ilgaemi.task.TaskNotFoundException
import io.github.kitoha.ilgaemi.task.UnknownTaskStateException
import io.github.kitoha.ilgaemi.vault.DirectionDocumentConflictException
import io.github.kitoha.ilgaemi.vault.DirectionDocumentUnreadableException
import io.github.kitoha.ilgaemi.vault.TaskDocumentNotFoundException
import io.github.kitoha.ilgaemi.vault.UnknownProjectException
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import io.github.kitoha.ilgaemi.verify.RepositoryUnavailableException
import io.github.kitoha.ilgaemi.verify.UnknownChangedPathException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.net.URI

@RestControllerAdvice(assignableTypes = [AntController::class, TaskController::class, TaskFilesController::class, TaskCreationController::class, StartController::class])
class TaskProblems {

    @ExceptionHandler
    fun invalidTransition(exception: InvalidTransitionException) =
        problem(HttpStatus.CONFLICT, "invalid-transition", exception)

    @ExceptionHandler
    fun notReviewable(exception: NotReviewableException) = problem(HttpStatus.CONFLICT, "invalid-transition", exception)

    @ExceptionHandler
    fun approvalBlocked(exception: ApprovalBlockedException) =
        problem(HttpStatus.CONFLICT, "approval-blocked", exception)

    @ExceptionHandler
    fun conflict(exception: TaskDocumentConflictException) = problem(HttpStatus.CONFLICT, "conflict", exception)

    @ExceptionHandler
    fun reviewMissing(exception: ReviewMissingException) = problem(HttpStatus.CONFLICT, "review-missing", exception)

    @ExceptionHandler
    fun directionConflict(exception: DirectionDocumentConflictException) = problem(HttpStatus.CONFLICT, "conflict", exception)

    @ExceptionHandler
    fun directionUnreadable(exception: DirectionDocumentUnreadableException) =
        problem(HttpStatus.CONFLICT, "direction-document-unreadable", exception)

    @ExceptionHandler
    fun directorMemoNotSaved(exception: DirectorMemoNotSavedException) =
        problem(HttpStatus.INTERNAL_SERVER_ERROR, "director-memo-not-saved", exception)

    @ExceptionHandler
    fun notFound(exception: TaskNotFoundException) = problem(HttpStatus.NOT_FOUND, "task-not-found", exception)

    @ExceptionHandler
    fun documentNotFound(exception: TaskDocumentNotFoundException) =
        problem(HttpStatus.NOT_FOUND, "task-not-found", exception)

    @ExceptionHandler
    fun unknownProject(exception: UnknownProjectException) = problem(HttpStatus.NOT_FOUND, "unknown-project", exception)

    @ExceptionHandler
    fun vaultUnavailable(exception: VaultUnavailableException) =
        problem(HttpStatus.CONFLICT, "vault-unavailable", exception)

    @ExceptionHandler
    fun ambiguous(exception: AmbiguousTaskException) = problem(HttpStatus.BAD_REQUEST, "ambiguous-task", exception)

    @ExceptionHandler
    fun invalidRequest(exception: InvalidTaskRequestException) =
        problem(HttpStatus.BAD_REQUEST, "invalid-request", exception)

    @ExceptionHandler
    fun invalidDocument(exception: UnknownTaskStateException) =
        problem(HttpStatus.CONFLICT, "invalid-document", exception)

    @ExceptionHandler
    fun unknownPath(exception: UnknownChangedPathException) = problem(HttpStatus.BAD_REQUEST, "unknown-path", exception)

    @ExceptionHandler
    fun repositoryUnavailable(exception: RepositoryUnavailableException) =
        problem(HttpStatus.CONFLICT, "repository-unavailable", exception)

    @ExceptionHandler
    fun verificationFolderNotFound(exception: VerificationFolderNotFoundException) =
        problem(HttpStatus.CONFLICT, "verification-folder-not-found", exception)

    @ExceptionHandler
    fun unauthorized(exception: AntUnauthorizedException) = problem(HttpStatus.UNAUTHORIZED, "unauthorized", exception)

    private fun problem(status: HttpStatus, type: String, exception: RuntimeException): ResponseEntity<ProblemDetail> {
        val body = ProblemDetail.forStatusAndDetail(status, exception.message.orEmpty()).apply {
            this.type = URI.create("/problems/$type")
        }
        return ResponseEntity.status(status).body(body)
    }
}
