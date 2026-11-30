package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.vault.TaskDocumentChanged
import io.github.kitoha.ilgaemi.vault.TaskId
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.ApplicationEventPublisher
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.dao.DataAccessException
import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

@Component
class VaultWatcher(
    private val activeConfig: ActiveConfig,
    private val scanner: VaultScanner,
    private val locks: VaultLocks,
    private val writtenHashes: WrittenHashes,
    private val cache: TaskCache,
    private val index: TaskPathIndex,
    private val events: ApplicationEventPublisher,
    @Value("\${ilgaemi.vault.watch-interval:1s}") private val interval: Duration,
    @Value("\${ilgaemi.vault.overwrite-window:5s}") private val overwriteWindow: Duration,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val seen = ConcurrentHashMap<String, MutableMap<Path, Stamp>>()
    private var scheduler: ScheduledExecutorService? = null

    @EventListener(ApplicationReadyEvent::class)
    fun start() {
        if (interval.isZero || interval.isNegative) return
        scheduler = Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("vault-watch").factory()).also {
            it.scheduleWithFixedDelay(::tickSafely, 0, interval.toMillis(), TimeUnit.MILLISECONDS)
        }
    }

    @EventListener(ContextClosedEvent::class)
    fun stop() {
        scheduler?.shutdownNow()
    }

    fun tick() {
        val projects = activeConfig.projects()
        seen.keys.retainAll(projects.map { it.name }.toSet())
        projects.forEach { project -> watch(project.name, project.vault) }
    }

    fun rebuild(): RebuildResult {
        var tasks = 0
        var invalid = 0
        val projects = activeConfig.projects()
        projects.forEach { project ->
            locks.withLock(project.name) {
                val scan = scanner.scan(project.vault)
                cache.clear(project.name)
                scan.tasks.forEach { task ->
                    cache.store(project.name, task.document, task.docPath, task.hash, mtimeOf(task.path))
                }
                index.replaceAll(project.name, scan.tasks.associate { it.document.id to it.path })
                seen.remove(project.name)
                tasks += scan.tasks.size
                invalid += scan.invalid.size
            }
        }
        return RebuildResult(projects.size, tasks, invalid)
    }

    private fun tickSafely() {
        try {
            tick()
        } catch (exception: RuntimeException) {
            log.warn("볼트를 확인하지 못했어요. 다음 확인 때 다시 시도해요", exception)
        }
    }

    private fun watch(projectId: String, vault: Path) {
        if (!Files.isDirectory(vault)) return
        val changes = locks.withLock(projectId) { detect(projectId, vault) }
        changes.forEach { change ->
            if (change.suspectedOverwrite) {
                log.warn(
                    "데몬이 {} 을(를) 쓴 직후 다른 내용이 보여요. 사람의 편집이 덮였을 수 있어요: {}/{}",
                    change.docPath, change.projectId, change.taskId,
                )
            }
            events.publishEvent(change)
        }
    }

    private fun detect(projectId: String, vault: Path): List<TaskDocumentChanged> {
        val known = seen.getOrPut(projectId) { mutableMapOf() }
        val files = scanner.taskFiles(vault)
        known.keys.retainAll(files.toSet())
        val changes = mutableListOf<TaskDocumentChanged>()
        val presentIds = mutableSetOf<String>()

        for (file in files) {
            val stamp = stampOf(file) ?: continue
            val previous = known[file]
            if (previous != null && previous.sameFileAs(stamp)) {
                previous.taskId?.let { presentIds += it }
                continue
            }
            val task = scanner.readTask(vault, file)
            known[file] = stamp.copy(taskId = task?.document?.id?.value)
            if (task == null) continue
            presentIds += task.document.id.value
            change(projectId, task)?.let { changes += it }
        }
        removeMissing(projectId, presentIds)
        return changes
    }

    private fun change(projectId: String, task: VaultScanner.ScannedTask): TaskDocumentChanged? {
        val id = task.document.id
        val cached = cache.find(projectId, id.value)
        if (cached != null && cached.docPath != task.docPath && vaultPathOf(projectId, cached.docPath)?.let(Files::exists) == true) {
            return null
        }
        index.put(projectId, id, task.path)
        if (cached?.contentHash == task.hash) return null
        val ownWrite = writtenHashes.isOwnWrite(task.path, task.hash)
        store(projectId, task)
        if (ownWrite) return null
        return TaskDocumentChanged(
            projectId = projectId,
            taskId = id,
            docPath = task.docPath,
            previousState = cached?.state,
            state = task.document.state,
            suspectedOverwrite = writtenHashes.wroteWithin(task.path, overwriteWindow),
        )
    }

    private fun store(projectId: String, task: VaultScanner.ScannedTask) {
        try {
            cache.store(projectId, task.document, task.docPath, task.hash, mtimeOf(task.path))
        } catch (exception: DataAccessException) {
            log.warn("업무 {}/{} 캐시를 갱신하지 못했어요", projectId, task.document.id, exception)
        }
    }

    private fun removeMissing(projectId: String, presentIds: Set<String>) {
        try {
            cache.removeExcept(projectId, presentIds)
        } catch (exception: DataAccessException) {
            log.warn("프로젝트 {} 에서 사라진 업무를 캐시에서 지우지 못했어요", projectId, exception)
        }
    }

    private fun vaultPathOf(projectId: String, docPath: String): Path? =
        activeConfig.projects().firstOrNull { it.name == projectId }?.vault?.resolve(docPath)

    private fun stampOf(file: Path): Stamp? = try {
        Stamp(Files.getLastModifiedTime(file).toMillis(), Files.size(file), null)
    } catch (gone: IOException) {
        null
    }

    private fun mtimeOf(path: Path): Long = try {
        Files.getLastModifiedTime(path).toMillis()
    } catch (gone: IOException) {
        0L
    }

    private data class Stamp(val mtime: Long, val size: Long, val taskId: String?) {
        fun sameFileAs(other: Stamp) = mtime == other.mtime && size == other.size
    }

    data class RebuildResult(val projects: Int, val tasks: Int, val invalidDocuments: Int)
}
