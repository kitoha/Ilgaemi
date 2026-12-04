package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.vault.DirectionDocumentConflictException
import io.github.kitoha.ilgaemi.vault.DirectionDocumentUnreadableException
import io.github.kitoha.ilgaemi.vault.DirectorMemos
import io.github.kitoha.ilgaemi.vault.UnknownProjectException
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import org.springframework.stereotype.Component
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

@Component
class VaultDirectorMemos(
    private val activeConfig: ActiveConfig,
    private val locks: VaultLocks,
) : DirectorMemos {

    override fun ensureWritable(projectId: String) {
        val vault = vaultOf(projectId)
        locks.withLock(projectId) {
            val target = overviewIn(projectId, vault.toRealPath())
            if (Files.exists(target)) decode(Files.readAllBytes(target))
        }
    }

    override fun append(projectId: String, entry: List<String>) {
        val vault = vaultOf(projectId)
        locks.withLock(projectId) {
            val target = overviewIn(projectId, vault.toRealPath())
            repeat(MAX_ATTEMPTS) {
                if (tryAppend(target, entry)) return@withLock
            }
            throw DirectionDocumentConflictException()
        }
    }

    private fun vaultOf(projectId: String): Path {
        val vault = activeConfig.projects().firstOrNull { it.name == projectId }?.vault
            ?: throw UnknownProjectException(projectId)
        if (!Files.isDirectory(vault)) throw VaultUnavailableException(projectId, vault)
        return vault
    }

    private fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (notUtf8: CharacterCodingException) {
        throw DirectionDocumentUnreadableException()
    }

    private fun overviewIn(projectId: String, root: Path): Path {
        val target = root.resolve(OVERVIEW_FILE)
        if (!Files.exists(target)) return target
        val real = target.toRealPath()
        if (!real.startsWith(root) || !Files.isRegularFile(real)) throw VaultUnavailableException(projectId, target)
        return real
    }

    private fun tryAppend(target: Path, entry: List<String>): Boolean {
        val before = if (Files.exists(target)) Files.readAllBytes(target) else null
        val after = DirectorMemoSection.append(before?.let(::decode), entry).toByteArray(Charsets.UTF_8)
        if (before == null) {
            return try {
                Files.write(target, after, StandardOpenOption.CREATE_NEW)
                true
            } catch (appeared: FileAlreadyExistsException) {
                false
            }
        }
        val temp = target.resolveSibling(".${target.fileName}${VaultTaskDocuments.TEMP_SUFFIX}")
        try {
            Files.write(temp, after)
            Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target))
            if (!Files.readAllBytes(target).contentEquals(before)) return false
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE)
            return true
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private companion object {
        const val OVERVIEW_FILE = "00_개요.md"
        const val MAX_ATTEMPTS = 3
    }
}
