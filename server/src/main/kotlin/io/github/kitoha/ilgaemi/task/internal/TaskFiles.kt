package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.FolderPurpose
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.verify.BaseCommit
import io.github.kitoha.ilgaemi.verify.ChangedFile
import io.github.kitoha.ilgaemi.verify.ChangedFiles
import io.github.kitoha.ilgaemi.verify.FileDiff
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.VerificationRecords
import org.springframework.stereotype.Component
import java.nio.file.Path

data class TaskFileList(
    val projectId: String,
    val taskId: String,
    val repository: String,
    val base: BaseCommit,
    val tree: String,
    val verifiedTree: String?,
    val files: List<ChangedFile>,
)

@Component
class TaskFiles(
    private val workingDirectories: TaskWorkingDirectories,
    private val records: VerificationRecords,
    private val changedFiles: ChangedFiles,
) {

    fun list(projectId: String, taskId: TaskId): TaskFileList {
        val workplace = workplaceOf(projectId, taskId)
        val base = changedFiles.defaultBase(workplace.repository)
        val listed = changedFiles.list(workplace.repository, base.commit, workplace.verifiedTree)
        return TaskFileList(
            projectId = projectId,
            taskId = taskId.value,
            repository = workplace.repository.toString(),
            base = base,
            tree = listed.tree,
            verifiedTree = workplace.verifiedTree,
            files = listed.files,
        )
    }

    fun diff(projectId: String, taskId: TaskId, path: String): FileDiff {
        val repository = workplaceOf(projectId, taskId).repository
        return changedFiles.diff(repository, changedFiles.defaultBase(repository).commit, path)
    }

    private fun workplaceOf(projectId: String, taskId: TaskId): Workplace {
        val repository = workingDirectories.requireRepository(projectId, taskId, FolderPurpose.CHANGED_FILES)
        val verifiedTree = records.forTask(projectId, taskId.value)
            .firstOrNull { it.kind == VerificationKind.FULL.code && it.grade == Grade.VERIFIED.code && Path.of(it.repoPath) == repository }
            ?.treeHash
        return Workplace(repository, verifiedTree)
    }

    private class Workplace(val repository: Path, val verifiedTree: String?)
}
