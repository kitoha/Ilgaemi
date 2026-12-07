package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import io.github.kitoha.ilgaemi.task.InvalidTaskRequestException
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.VaultUnavailableException
import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path

data class StartTarget(val task: TaskId, val project: String?, val moveTo: Path?)

@Component
class StartTargets(
    private val activeConfig: ActiveConfig,
    private val documents: TaskDocuments,
) {

    fun resolve(folders: List<String>, requested: TaskId?, projectName: String?): StartTarget {
        val projects = activeConfig.projects()
        if (projects.isEmpty() && requested != null && projectName == null) return StartTarget(requested, null, null)
        val here = folders.firstNotNullOfOrNull { folder -> containing(projects, folder) }
        val chosen = projectName?.let { named(projects, it, requested) }
            ?: here
            ?: holding(projects, requested)
        val task = requested ?: nextTodo(chosen.name)
        return StartTarget(task, chosen.name, chosen.root.takeIf { here?.name != chosen.name })
    }

    private fun named(
        projects: List<IlgaemiProperties.Project>,
        name: String,
        requested: TaskId?,
    ): IlgaemiProperties.Project {
        val project = projects.firstOrNull { it.name == name }
            ?: refuse("등록되지 않은 프로젝트예요: '$name'. 등록된 프로젝트: ${names(projects)}")
        if (requested != null && documents.read(name, requested) == null) refuse("프로젝트 $name 에 업무 $requested 가 없어요")
        return project
    }

    private fun holding(projects: List<IlgaemiProperties.Project>, requested: TaskId?): IlgaemiProperties.Project {
        if (requested == null) {
            refuse(
                "지금 폴더는 등록된 프로젝트가 아니에요. 프로젝트 폴더에서 치거나 " +
                    "ilgaemi start <업무ID> 또는 ilgaemi start --project 이름으로 알려 주세요. 등록된 프로젝트: ${names(projects)}",
            )
        }
        val found = projects.filter { holds(it.name, requested) }
        return when (found.size) {
            0 -> refuse("업무 $requested 가 있는 등록된 프로젝트를 찾지 못했어요")
            1 -> found.single()
            else -> refuse(
                "업무 $requested 가 여러 프로젝트에 있어요 (${names(found)}). " +
                    "ilgaemi start $requested --project 이름으로 골라 주세요",
            )
        }
    }

    private fun holds(projectId: String, id: TaskId): Boolean = try {
        documents.read(projectId, id) != null
    } catch (unavailable: VaultUnavailableException) {
        false
    }

    private fun nextTodo(projectId: String): TaskId {
        val tasks = documents.scan(projectId).tasks.map { it.document }
        val done = tasks.filter { it.state == TaskState.DONE.label }.map { it.id }.toSet()
        return tasks
            .filter { it.state == TaskState.TODO.label && done.containsAll(it.deps) }
            .map { it.id }
            .minByOrNull { it.value.drop(1).toBigInteger() }
            ?: refuse("프로젝트 $projectId 에 지금 시작할 수 있는 할 일이 없어요")
    }

    private fun containing(projects: List<IlgaemiProperties.Project>, folder: String): IlgaemiProperties.Project? {
        val real = realPathOf(folder) ?: return null
        return projects
            .mapNotNull { project -> realPathOf(project.root.toString())?.let { root -> project to root } }
            .filter { (_, root) -> real.startsWith(root) }
            .maxByOrNull { (_, root) -> root.nameCount }
            ?.first
    }

    private fun realPathOf(raw: String): Path? =
        try {
            Path.of(raw).takeIf(Path::isAbsolute)?.toRealPath()
        } catch (invalid: InvalidPathException) {
            null
        } catch (missing: IOException) {
            null
        }

    private fun names(projects: List<IlgaemiProperties.Project>): String = projects.joinToString(", ") { it.name }

    private fun refuse(message: String): Nothing = throw InvalidTaskRequestException(message)
}
