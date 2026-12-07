package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.vault.NoteConflictException
import io.github.kitoha.ilgaemi.vault.NoteOutsideVaultException
import io.github.kitoha.ilgaemi.vault.NoteWrite
import io.github.kitoha.ilgaemi.vault.NoteWriteResult
import io.github.kitoha.ilgaemi.vault.UnknownProjectException
import io.github.kitoha.ilgaemi.vault.VaultNotes
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import org.springframework.stereotype.Component
import java.nio.file.FileAlreadyExistsException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

@Component
class FileVaultNotes(
    private val activeConfig: ActiveConfig,
    private val locks: VaultLocks,
) : VaultNotes {

    override fun write(projectId: String, relativePath: String, change: (String?) -> String): NoteWrite {
        val vault = activeConfig.projects().firstOrNull { it.name == projectId }?.vault
            ?: throw UnknownProjectException(projectId)
        if (!Files.isDirectory(vault)) throw VaultUnavailableException(projectId, vault)
        return locks.withLock(projectId) {
            val target = targetInside(vault.toRealPath(), relativePath)
            repeat(MAX_ATTEMPTS) {
                attempt(target, relativePath, change)?.let { return@withLock it }
            }
            throw NoteConflictException(relativePath)
        }
    }

    private fun targetInside(root: Path, relativePath: String): Path {
        val requested = root.resolve(relativePath).normalize()
        if (!requested.startsWith(root)) throw NoteOutsideVaultException(relativePath)
        val existingParent = generateSequence(requested.parent) { it.parent }
            .first { Files.exists(it, LinkOption.NOFOLLOW_LINKS) }
        if (!existingParent.toRealPath().startsWith(root)) throw NoteOutsideVaultException(relativePath)
        Files.createDirectories(requested.parent)
        if (!Files.exists(requested, LinkOption.NOFOLLOW_LINKS)) return requested
        val real = requested.toRealPath()
        if (!real.startsWith(root)) throw NoteOutsideVaultException(relativePath)
        return real
    }

    private fun attempt(target: Path, relativePath: String, change: (String?) -> String): NoteWrite? {
        val before = if (Files.exists(target)) Files.readAllBytes(target) else null
        val content = change(before?.toString(Charsets.UTF_8))
        val bytes = content.toByteArray(Charsets.UTF_8)
        if (before == null) return create(target, relativePath, bytes, content)
        if (bytes.contentEquals(before)) return NoteWrite(relativePath, NoteWriteResult.UNCHANGED, content)
        val temp = target.resolveSibling(".${target.fileName}${VaultTaskDocuments.TEMP_SUFFIX}")
        try {
            Files.write(temp, bytes)
            Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target))
            if (ContentHash.of(Files.readAllBytes(target)) != ContentHash.of(before)) return null
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
        return NoteWrite(relativePath, NoteWriteResult.UPDATED, content)
    }

    private fun create(target: Path, relativePath: String, bytes: ByteArray, content: String): NoteWrite? = try {
        Files.write(target, bytes, StandardOpenOption.CREATE_NEW)
        NoteWrite(relativePath, NoteWriteResult.CREATED, content)
    } catch (appeared: FileAlreadyExistsException) {
        null
    }

    private companion object {
        const val MAX_ATTEMPTS = 3
    }
}
