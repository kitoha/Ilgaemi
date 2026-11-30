package io.github.kitoha.ilgaemi.shared.auth

import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.springframework.stereotype.Component
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.attribute.PosixFilePermissions
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.HexFormat

@Component
class HookToken(properties: IlgaemiProperties) {

    private val expected: ByteArray = loadOrCreate(properties.home.resolve(FILE_NAME)).toByteArray()

    fun value(): String = String(expected)

    fun matches(authorization: String?): Boolean {
        val presented = authorization
            ?.takeIf { it.startsWith(BEARER_PREFIX) }
            ?.removePrefix(BEARER_PREFIX)
            ?.trim()
            ?: return false
        return MessageDigest.isEqual(presented.toByteArray(), expected)
    }

    private fun loadOrCreate(tokenFile: Path): String {
        readExisting(tokenFile)?.let { return it }
        Files.createDirectories(tokenFile.parent)
        val tempFile = Files.createTempFile(tokenFile.parent, ".hook-token", ".ilgaemi-tmp", OWNER_ONLY)
        Files.writeString(tempFile, generate())
        try {
            Files.move(tempFile, tokenFile, StandardCopyOption.ATOMIC_MOVE)
        } catch (alreadyCreated: FileAlreadyExistsException) {
            Files.deleteIfExists(tempFile)
        }
        return checkNotNull(readExisting(tokenFile)) { "hook token file is empty: $tokenFile" }
    }

    private fun readExisting(tokenFile: Path): String? =
        tokenFile.takeIf(Files::exists)?.let(Files::readString)?.trim()?.takeIf(String::isNotEmpty)

    private fun generate(): String =
        HexFormat.of().formatHex(ByteArray(TOKEN_BYTES).also(SecureRandom()::nextBytes))

    private companion object {
        const val FILE_NAME = "hook-token"
        const val BEARER_PREFIX = "Bearer "
        const val TOKEN_BYTES = 32
        val OWNER_ONLY = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------"))
    }
}
