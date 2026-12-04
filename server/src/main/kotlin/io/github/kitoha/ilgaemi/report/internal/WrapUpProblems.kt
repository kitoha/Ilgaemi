package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.vault.NoteConflictException
import io.github.kitoha.ilgaemi.vault.NoteOutsideVaultException
import io.github.kitoha.ilgaemi.vault.UnknownProjectException
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import java.net.URI

@RestControllerAdvice(assignableTypes = [DailySummaryController::class, DirectionCheckController::class])
class WrapUpProblems {

    @ExceptionHandler
    fun unknownProject(exception: UnknownProjectException) = problem(HttpStatus.NOT_FOUND, "unknown-project", exception)

    @ExceptionHandler
    fun vaultUnavailable(exception: VaultUnavailableException) =
        problem(HttpStatus.CONFLICT, "vault-unavailable", exception)

    @ExceptionHandler
    fun conflict(exception: NoteConflictException) = problem(HttpStatus.CONFLICT, "conflict", exception)

    @ExceptionHandler
    fun outsideVault(exception: NoteOutsideVaultException) =
        problem(HttpStatus.CONFLICT, "outside-vault", exception)

    private fun problem(status: HttpStatus, type: String, exception: RuntimeException): ResponseEntity<ProblemDetail> {
        val body = ProblemDetail.forStatusAndDetail(status, exception.message.orEmpty()).apply {
            this.type = URI.create("/problems/$type")
        }
        return ResponseEntity.status(status).body(body)
    }
}
