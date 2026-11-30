package io.github.kitoha.ilgaemi.shared.auth

import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HexFormat

abstract class LocalSecret(secretFile: Path) {

    private val expected: ByteArray = loadOrCreate(secretFile).toByteArray()

    fun value(): String = String(expected)

    fun matches(authorization: String?): Boolean {
        val presented = authorization
            ?.takeIf { it.startsWith(BEARER_PREFIX) }
            ?.removePrefix(BEARER_PREFIX)
            ?.trim()
            ?: return false
        return MessageDigest.isEqual(presented.toByteArray(), expected)
    }

    private fun loadOrCreate(secretFile: Path): String {
        readExisting(secretFile)?.let { return it }
        Files.createDirectories(secretFile.parent)
        val tempFile = Files.createTempFile(secretFile.parent, ".${secretFile.fileName}", ".ilgaemi-tmp", OWNER_ONLY)
        Files.writeString(tempFile, generate())
        try {
            Files.createLink(secretFile, tempFile)
        } catch (alreadyCreated: FileAlreadyExistsException) {
            Unit
        } finally {
            Files.deleteIfExists(tempFile)
        }
        return checkNotNull(readExisting(secretFile)) { "secret file is empty: $secretFile" }
    }

    private fun readExisting(secretFile: Path): String? =
        secretFile.takeIf(Files::exists)?.let(Files::readString)?.trim()?.takeIf(String::isNotEmpty)

    private companion object {
        const val BEARER_PREFIX = "Bearer "
        const val SECRET_BYTES = 32
        val OWNER_ONLY = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))

        fun generate(): String = HexFormat.of().formatHex(ByteArray(SECRET_BYTES).also(SecureRandom()::nextBytes))
    }
}
