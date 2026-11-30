package io.github.kitoha.ilgaemi.vault

sealed interface CasResult {
    data class Written(val newHash: String) : CasResult
    data class Conflict(val currentHash: String) : CasResult
}
