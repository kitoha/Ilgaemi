package io.github.kitoha.ilgaemi.character

enum class CharacterKind(val code: String) {
    CAT("cat"),
    PENGUIN("penguin"),
    SHIBA("shiba"),
    ;

    companion object {
        fun fromCode(code: String): CharacterKind? = entries.firstOrNull { it.code == code }
    }
}

data class RoleCharacter(
    val projectId: String,
    val role: String,
    val character: String,
    val chosen: Boolean,
    val pending: Boolean,
)

data class CharacterDecision(
    val projectId: String,
    val role: String,
    val character: CharacterKind?,
)

class InvalidCharacterDecisionException(message: String) : RuntimeException(message)

interface RoleCharacterQuery {

    fun all(): List<RoleCharacter>
}

interface RoleCharacterCommands {

    fun decide(decisions: List<CharacterDecision>)
}
