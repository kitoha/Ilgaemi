package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.InvalidTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.extension
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.streams.asSequence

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
            val real = file.toRealPath()
            if (!real.startsWith(root)) {
                log.warn("볼트 밖을 가리키는 업무 문서는 읽지 않아요: {}", file)
                continue
            }
            val docPath = root.relativize(file).joinToString("/")
            when (val read = read(real, docPath)) {
                null -> Unit
                is ReadResult.Invalid -> invalid += read.document
                is ReadResult.Task -> {
                    val firstPath = firstPathById.putIfAbsent(read.task.document.id, docPath)
                    if (firstPath == null) {
                        tasks += read.task
                    } else {
                        invalid += InvalidTaskDocument(docPath, "id ${read.task.document.id}가 $firstPath 와 겹쳐요")
                    }
                }
            }
        }
        return Scan(tasks, invalid)
    }

    fun find(vaultRoot: Path, id: TaskId): ScannedTask? = scan(vaultRoot).tasks.firstOrNull { it.document.id == id }

    private fun candidates(tasksDir: Path): List<Path> = Files.walk(tasksDir).use { paths ->
        paths.asSequence()
            .filter { path -> tasksDir.relativize(path).none { it.name.startsWith(".") } }
            .filter { it.isRegularFile() && it.extension == MARKDOWN }
            .sortedBy { tasksDir.relativize(it).joinToString("/") }
            .toList()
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
