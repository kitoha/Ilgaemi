package io.github.kitoha.ilgaemi.verify.internal

import java.security.MessageDigest

object CommandHash {

    private const val ARGUMENT_SEPARATOR = '\u0000'

    fun of(command: List<String>): String {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(command.joinToString(ARGUMENT_SEPARATOR.toString()).toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
