package io.github.kitoha.ilgaemi.vault.internal

import java.security.MessageDigest
import java.util.HexFormat

object ContentHash {

    fun of(bytes: ByteArray): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
}
