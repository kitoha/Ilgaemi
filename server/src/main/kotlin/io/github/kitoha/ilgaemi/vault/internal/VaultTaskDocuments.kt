package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import io.github.kitoha.ilgaemi.vault.CasResult
import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocumentNotFoundException
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.UnknownProjectException
import io.github.kitoha.ilgaemi.vault.VaultScan
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import org.slf4j.LoggerFactory
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption

@Component
class VaultTaskDocuments(
    private val properties: IlgaemiProperties,
    private val scanner: VaultScanner,
    private val locks: VaultLocks,
    private val writtenHashes: WrittenHashes,
    private val cache: TaskCache,
    private val index: TaskPathIndex,
) : TaskDocuments {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun scan(projectId: String): VaultScan {
        val scan = scanner.scan(vaultRoot(projectId))
        index.replaceAll(projectId, scan.tasks.associate { it.document.id to it.path })
        return VaultScan(scan.tasks.map { it.toStored() }, scan.invalid)
    }

    override fun read(projectId: String, id: TaskId): StoredTaskDocument? = locate(projectId, id)?.toStored()

    override fun update(
        projectId: String,
        id: TaskId,
        expectedHash: String,
        change: (TaskDocument) -> TaskDocument,
    ): CasResult {
        vaultRoot(projectId)
        return locks.withLock(projectId) {
            val current = locate(projectId, id) ?: throw TaskDocumentNotFoundException(projectId, id)
            if (current.hash != expectedHash) return@withLock CasResult.Conflict(current.hash)

            val changed = change(current.document)
            require(changed.id == id) { "업무 ID는 바꿀 수 없어요: $id → ${changed.id}" }
            val newBytes = FrontmatterCodec.encode(changed, current.text).toByteArray(Charsets.UTF_8)
            val newHash = ContentHash.of(newBytes)
            if (newHash == current.hash) return@withLock CasResult.Written(newHash)

            val conflictHash = replace(current.path, expectedHash, newBytes, newHash)
            if (conflictHash != null) return@withLock CasResult.Conflict(conflictHash)

            refreshCache(projectId, changed, current.docPath, newHash, current.path)
            CasResult.Written(newHash)
        }
    }

    private fun replace(target: Path, expectedHash: String, bytes: ByteArray, newHash: String): String? {
        val temp = target.resolveSibling(".${target.fileName}$TEMP_SUFFIX")
        try {
            FileChannel.open(
                temp,
                StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE,
            ).use { channel ->
                val buffer = ByteBuffer.wrap(bytes)
                while (buffer.hasRemaining()) channel.write(buffer)
                channel.force(true)
            }
            Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target))

            val hashBeforeMove = ContentHash.of(Files.readAllBytes(target))
            if (hashBeforeMove != expectedHash) return hashBeforeMove

            writtenHashes.record(target, newHash)
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE)
            return null
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun refreshCache(projectId: String, document: TaskDocument, docPath: String, hash: String, path: Path) {
        try {
            cache.store(projectId, document, docPath, hash, Files.getLastModifiedTime(path).toMillis())
        } catch (exception: DataAccessException) {
            log.warn("업무 {}/{} 캐시를 갱신하지 못했어요. 문서는 바뀌었어요", projectId, document.id, exception)
        }
    }

    private fun locate(projectId: String, id: TaskId): VaultScanner.ScannedTask? {
        val root = vaultRoot(projectId)
        index.get(projectId, id)
            ?.let { scanner.readTask(root, it) }
            ?.takeIf { it.document.id == id }
            ?.let { return it }
        val found = scanner.find(root, id) ?: return null
        index.put(projectId, id, found.path)
        return found
    }

    private fun vaultRoot(projectId: String): Path {
        val vault = properties.projects.firstOrNull { it.name == projectId }?.vault
            ?: throw UnknownProjectException(projectId)
        if (!Files.isDirectory(vault)) throw VaultUnavailableException(projectId, vault)
        return vault
    }

    private fun VaultScanner.ScannedTask.toStored() = StoredTaskDocument(document, hash, docPath)

    companion object {
        const val TEMP_SUFFIX = ".ilgaemi-tmp"
    }
}
