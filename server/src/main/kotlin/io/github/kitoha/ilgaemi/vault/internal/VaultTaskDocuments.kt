package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.vault.CasResult
import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocumentChanged
import io.github.kitoha.ilgaemi.vault.TaskDocumentNotFoundException
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskDraft
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.UnknownProjectException
import io.github.kitoha.ilgaemi.vault.VaultScan
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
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
    private val activeConfig: ActiveConfig,
    private val scanner: VaultScanner,
    private val locks: VaultLocks,
    private val writtenHashes: WrittenHashes,
    private val cache: TaskCache,
    private val index: TaskPathIndex,
    private val events: ApplicationEventPublisher,
) : TaskDocuments {

    private val log = LoggerFactory.getLogger(javaClass)

    override fun scan(projectId: String): VaultScan {
        val scan = scanner.scan(vaultRoot(projectId))
        index.replaceAll(projectId, scan.tasks.associate { it.document.id to it.path })
        return VaultScan(scan.tasks.map { it.toStored() }, scan.invalid)
    }

    override fun read(projectId: String, id: TaskId): StoredTaskDocument? = locate(projectId, id)?.toStored()

    override fun create(projectId: String, draft: TaskDraft): StoredTaskDocument {
        val root = vaultRoot(projectId)
        val created = locks.withLock(projectId) { write(projectId, root, draft) }
        events.publishEvent(
            TaskDocumentChanged(
                projectId = projectId,
                taskId = created.document.id,
                docPath = created.docPath,
                previousState = null,
                state = created.document.state,
                suspectedOverwrite = false,
            ),
        )
        return created
    }

    private fun write(projectId: String, root: Path, draft: TaskDraft): StoredTaskDocument {
        val tasksDir = tasksDirectory(projectId, root)
        val id = NextTaskId.after(scanner.scan(root), scanner.taskFiles(root))
        val document = TaskDocument(id = id, state = draft.state, role = draft.role, deps = draft.deps, body = draft.body)
        val bytes = FrontmatterCodec.encode(document).toByteArray(Charsets.UTF_8)
        val hash = ContentHash.of(bytes)
        val fileName = TaskFileName.of(id, document.title)
        val target = tasksDir.resolve(fileName)
        val temp = tasksDir.resolve(".$fileName$TEMP_SUFFIX")
        try {
            writeDurably(temp, bytes)
            writtenHashes.record(target, hash)
            Files.move(temp, target)
        } finally {
            Files.deleteIfExists(temp)
        }
        val docPath = "${VaultScanner.TASKS_DIR}/$fileName"
        index.put(projectId, id, target)
        refreshCache(projectId, document, docPath, hash, target)
        return StoredTaskDocument(document, hash, docPath)
    }

    private fun tasksDirectory(projectId: String, root: Path): Path {
        val realRoot = root.toRealPath()
        val tasksDir = realRoot.resolve(VaultScanner.TASKS_DIR)
        if (!Files.exists(tasksDir)) Files.createDirectory(tasksDir)
        if (!Files.isDirectory(tasksDir) || !tasksDir.toRealPath().startsWith(realRoot)) {
            throw VaultUnavailableException(projectId, tasksDir)
        }
        return tasksDir
    }

    private fun writeDurably(file: Path, bytes: ByteArray) {
        FileChannel.open(
            file,
            StandardOpenOption.CREATE,
            StandardOpenOption.TRUNCATE_EXISTING,
            StandardOpenOption.WRITE,
        ).use { channel ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) channel.write(buffer)
            channel.force(true)
        }
    }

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
            writeDurably(temp, bytes)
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
        val vault = activeConfig.projects().firstOrNull { it.name == projectId }?.vault
            ?: throw UnknownProjectException(projectId)
        if (!Files.isDirectory(vault)) throw VaultUnavailableException(projectId, vault)
        return vault
    }

    private fun VaultScanner.ScannedTask.toStored() = StoredTaskDocument(document, hash, docPath)

    companion object {
        const val TEMP_SUFFIX = ".ilgaemi-tmp"
    }
}
