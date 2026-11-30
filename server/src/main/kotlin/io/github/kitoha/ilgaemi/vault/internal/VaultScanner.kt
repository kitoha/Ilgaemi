package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.InvalidTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

@Component
class VaultScanner {

    private val log = LoggerFactory.getLogger(javaClass)

    fun scan(vaultRoot: Path): Scan {
        val root = vaultRoot.toRealPath()
        val tasksDir = root.resolve(TASKS_DIR)
        if (!Files.isDirectory(tasksDir)) return Scan(emptyList(), emptyList())

        val tasks = mutableListOf<ScannedTask>()
        val invalid = mutableListOf<InvalidTaskDocument>()
        val firstPathById = mutableMapOf<TaskId, String>()

        for (file in candidates(tasksDir)) {
            val read = try {
                readWithin(root, file)
            } catch (gone: NoSuchFileException) {
                log.debug("스캔하는 사이 업무 문서가 사라졌어요: {}", file)
                continue
            }
            when (read) {
                null -> Unit
                is ReadResult.Invalid -> invalid += read.document
                is ReadResult.Task -> {
                    val firstPath = firstPathById.putIfAbsent(read.task.document.id, read.task.docPath)
                    if (firstPath == null) {
                        tasks += read.task
                    } else {
                        invalid += InvalidTaskDocument(read.task.docPath, "id ${read.task.document.id}가 $firstPath 와 겹쳐요")
                    }
                }
            }
        }
        return Scan(tasks, invalid)
    }

    fun find(vaultRoot: Path, id: TaskId): ScannedTask? = scan(vaultRoot).tasks.firstOrNull { it.document.id == id }

    fun readTask(vaultRoot: Path, file: Path): ScannedTask? = try {
        (readWithin(vaultRoot.toRealPath(), file) as? ReadResult.Task)?.task
    } catch (gone: NoSuchFileException) {
        null
    }

    fun taskFiles(vaultRoot: Path): List<Path> {
        val tasksDir = vaultRoot.toRealPath().resolve(TASKS_DIR)
        if (!Files.isDirectory(tasksDir)) return emptyList()
        return candidates(tasksDir)
    }

    private fun readWithin(root: Path, file: Path): ReadResult? {
        val real = file.toRealPath()
        if (!real.startsWith(root)) {
            log.warn("볼트 밖을 가리키는 업무 문서는 읽지 않아요: {}", file)
            return null
        }
        return read(real, root.relativize(file).joinToString("/"))
    }

    private fun candidates(tasksDir: Path): List<Path> {
        val found = mutableListOf<Path>()
        Files.walkFileTree(
            tasksDir,
            object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult =
                    if (dir != tasksDir && dir.name.startsWith(".")) FileVisitResult.SKIP_SUBTREE else FileVisitResult.CONTINUE

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    if (!file.name.startsWith(".") && file.extension == MARKDOWN && file.isRegularFile()) found.add(file)
                    return FileVisitResult.CONTINUE
                }

                override fun visitFileFailed(file: Path, exc: IOException): FileVisitResult {
                    log.debug("업무 폴더 일부를 읽지 못해 건너뛰어요: {}", file, exc)
                    return FileVisitResult.CONTINUE
                }
            },
        )
        return found.sortedBy { tasksDir.relativize(it).joinToString("/") }
    }

    private fun read(path: Path, docPath: String): ReadResult? {
        val bytes = Files.readAllBytes(path)
        val text = bytes.toString(Charsets.UTF_8)
        val document = try {
            FrontmatterCodec.decode(text) ?: return null
        } catch (exception: InvalidFrontmatterException) {
            return ReadResult.Invalid(InvalidTaskDocument(docPath, exception.message.orEmpty()))
        }
        return ReadResult.Task(ScannedTask(document, ContentHash.of(bytes), path, docPath, text))
    }

    private sealed interface ReadResult {
        data class Task(val task: ScannedTask) : ReadResult
        data class Invalid(val document: InvalidTaskDocument) : ReadResult
    }

    data class Scan(val tasks: List<ScannedTask>, val invalid: List<InvalidTaskDocument>)

    data class ScannedTask(
        val document: TaskDocument,
        val hash: String,
        val path: Path,
        val docPath: String,
        val text: String,
    )

    companion object {
        const val TASKS_DIR = "업무"
        private const val MARKDOWN = "md"
    }
}
