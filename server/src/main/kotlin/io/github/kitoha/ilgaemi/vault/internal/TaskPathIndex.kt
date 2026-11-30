package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.TaskId
import org.springframework.stereotype.Component
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

@Component
class TaskPathIndex {

    private val paths = ConcurrentHashMap<Pair<String, TaskId>, Path>()

    fun get(projectId: String, id: TaskId): Path? = paths[projectId to id]

    fun put(projectId: String, id: TaskId, path: Path) {
        paths[projectId to id] = path
    }

    fun replaceAll(projectId: String, entries: Map<TaskId, Path>) {
        paths.keys.removeIf { it.first == projectId }
        entries.forEach { (id, path) -> paths[projectId to id] = path }
    }
}
