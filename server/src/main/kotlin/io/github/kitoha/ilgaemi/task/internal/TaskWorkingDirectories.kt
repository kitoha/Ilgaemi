package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.git.Git
import io.github.kitoha.ilgaemi.git.GitCommandException
import io.github.kitoha.ilgaemi.session.SessionQuery
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.FolderPurpose
import io.github.kitoha.ilgaemi.task.TaskFolder
import io.github.kitoha.ilgaemi.task.TaskFolders
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.verify.RepositoryUnavailableException
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

@Component
class TaskWorkingDirectories(
    private val sessions: SessionQuery,
    private val config: ActiveConfig,
    private val git: Git,
) : TaskFolders {

    override fun find(projectId: String, id: TaskId, purpose: FolderPurpose): TaskFolder = try {
        TaskFolder.Found(requireRepository(projectId, id, purpose))
    } catch (missing: VerificationFolderNotFoundException) {
        TaskFolder.Missing(missing.message.orEmpty())
    } catch (unavailable: RepositoryUnavailableException) {
        TaskFolder.Missing(unavailable.message.orEmpty())
    }

    fun requireRepository(projectId: String, id: TaskId, purpose: FolderPurpose): Path {
        val folder = require(projectId, id, purpose)
        return repositoryRootOf(folder) ?: folder
    }

    fun require(projectId: String, id: TaskId, purpose: FolderPurpose = FolderPurpose.VERIFICATION): Path {
        val root = config.projects().firstOrNull { it.name == projectId }?.root
        val worktrees = root?.let { runCatching { git.run(it, listOf("worktree", "list", "--porcelain")) } }
        worktrees?.getOrNull()?.let { worktreeOnTaskBranch(it, id) }?.let { return it }

        val sessionFolder = sessions.lastWorkingDirectory(projectId, id.value)?.let(Path::of)
        val sessionBranch = sessionFolder?.takeIf(Files::isDirectory)?.let(::currentBranch)
        if (sessionFolder != null && sessionBranch == TaskBranches.of(id)) return sessionFolder

        worktrees?.exceptionOrNull()?.let { throw RepositoryUnavailableException(root, (it as? GitCommandException)?.errorOutput ?: it.message) }
        throw VerificationFolderNotFoundException(id, purpose, causeOf(id, sessionFolder, sessionBranch))
    }

    private fun worktreeOnTaskBranch(listing: String, id: TaskId): Path? {
        val branch = "refs/heads/${TaskBranches.of(id)}"
        return listing.split("\n\n")
            .map { block -> block.lines().associate { line -> line.substringBefore(' ') to line.substringAfter(' ', "") } }
            .firstOrNull { it["branch"] == branch && "prunable" !in it }
            ?.get("worktree")
            ?.let(Path::of)
            ?.takeIf { Files.isDirectory(it) && isCheckoutOfTaskBranch(it, id) }
    }

    private fun isCheckoutOfTaskBranch(worktree: Path, id: TaskId): Boolean =
        currentBranch(worktree) == TaskBranches.of(id) && repositoryRootOf(worktree) == worktree.toRealPath()

    private fun repositoryRootOf(folder: Path): Path? =
        runCatching { Path.of(git.run(folder, listOf("rev-parse", "--show-toplevel"))).toRealPath() }.getOrNull()

    private fun currentBranch(folder: Path): String? =
        runCatching { git.run(folder, listOf("branch", "--show-current")) }.getOrNull()?.takeIf(String::isNotBlank)

    private fun causeOf(id: TaskId, sessionFolder: Path?, sessionBranch: String?): String {
        val branch = TaskBranches.of(id)
        return when {
            sessionFolder == null -> "연결된 세션이 없고 `$branch` worktree도 없어요"
            !Files.isDirectory(sessionFolder) -> "`$branch` worktree가 없고 세션의 마지막 폴더도 없어졌어요: $sessionFolder"
            else -> "작업 폴더가 $branch 브랜치가 아니에요: $sessionFolder (${sessionBranch?.let { "지금 브랜치 $it" } ?: "지금 브랜치 없음"})"
        }
    }
}

object TaskBranches {
    fun of(id: TaskId): String = "ilgaemi/${id.value}"
}

class VerificationFolderNotFoundException(id: TaskId, purpose: FolderPurpose, cause: String) :
    RuntimeException(
        "${purpose.label} 작업 폴더를 찾지 못했어요. $cause. `${TaskBranches.of(id)}` 브랜치의 worktree를 만들거나 " +
            "그 브랜치에서 `ilgaemi start ${id.value}`로 세션을 띄워 주세요. 지금 할 수 없으면 `ilgaemi ask`로 알려 주세요",
    )
