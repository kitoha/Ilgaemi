package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.character.CharacterDecision
import io.github.kitoha.ilgaemi.character.CharacterKind
import io.github.kitoha.ilgaemi.character.InvalidCharacterDecisionException
import io.github.kitoha.ilgaemi.character.RoleCharacter
import io.github.kitoha.ilgaemi.character.RoleCharacterCommands
import io.github.kitoha.ilgaemi.character.RoleCharacterQuery
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import java.net.URI

@RestController
class RoleCharacterController(
    private val query: RoleCharacterQuery,
    private val commands: RoleCharacterCommands,
) {

    @GetMapping("/api/role-characters")
    fun roleCharacters(): RoleCharacterList = list()

    @PutMapping("/api/role-characters")
    fun decide(@RequestBody request: DecisionRequest): RoleCharacterList {
        commands.decide(
            request.decisions.map { decision ->
                CharacterDecision(
                    projectId = decision.projectId,
                    role = decision.role,
                    character = decision.character?.let { code ->
                        CharacterKind.fromCode(code)
                            ?: throw InvalidCharacterDecisionException(
                                "캐릭터는 ${CharacterKind.entries.joinToString(", ") { it.code }} 중 하나여야 해요: '$code'",
                            )
                    },
                )
            },
        )
        return list()
    }

    @ExceptionHandler
    fun invalid(exception: InvalidCharacterDecisionException): ResponseEntity<ProblemDetail> {
        val problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, exception.message ?: "").apply {
            type = URI.create("/problems/invalid-request")
        }
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(problem)
    }

    private fun list() = RoleCharacterList(CharacterKind.entries.map { it.code }, query.all())

    data class RoleCharacterList(val options: List<String>, val roles: List<RoleCharacter>)

    data class DecisionRequest(val decisions: List<Decision>)

    data class Decision(val projectId: String, val role: String, val character: String?)
}
