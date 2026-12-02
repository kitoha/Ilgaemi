package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.git.Git
import io.github.kitoha.ilgaemi.session.SessionQuery
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.vault.TaskId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path

@Component
class TaskWorkingDirectories(
    private val sessions: SessionQuery,
    private val config: ActiveConfig,
    private val git: Git,
) {

    private val log = LoggerFactory.getLogger(javaClass)

    fun find(projectId: String, id: TaskId): Path? =
        sessionFolder(projectId, id) ?: worktreeOnTaskBranch(projectId, id)

    fun require(projectId: String, id: TaskId): Path =
        find(projectId, id) ?: throw VerificationFolderNotFoundException(id)

    private fun sessionFolder(projectId: String, id: TaskId): Path? =
        sessions.lastWorkingDirectory(projectId, id.value)
            ?.let(Path::of)
            ?.takeIf(Files::isDirectory)

    private fun worktreeOnTaskBranch(projectId: String, id: TaskId): Path? {
        val root = config.projects().firstOrNull { it.name == projectId }?.root ?: return null
        val listing = try {
            git.run(root, listOf("worktree", "list", "--porcelain"))
        } catch (exception: RuntimeException) {
            log.warn("프로젝트 {} 의 worktree 목록을 읽지 못했어요", projectId, exception)
            return null
        }
        val branch = "refs/heads/${TaskBranches.of(id)}"
        return listing.split("\n\n")
            .map { block -> block.lines().associate { line -> line.substringBefore(' ') to line.substringAfter(' ', "") } }
            .firstOrNull { it["branch"] == branch }
            ?.get("worktree")
            ?.let(Path::of)
            ?.takeIf(Files::isDirectory)
    }
}

object TaskBranches {
    fun of(id: TaskId): String = "ilgaemi/${id.value}"
}

class VerificationFolderNotFoundException(val id: TaskId, purpose: String = "이 업무를 검증할") :
    RuntimeException(
        "$purpose 작업 폴더를 찾지 못했어요. `ilgaemi start ${id.value}`로 띄운 세션이나 `${TaskBranches.of(id)}` worktree가 필요해요",
    ) {

    companion object {
        fun forChangedFiles(id: TaskId) = VerificationFolderNotFoundException(id, "이 업무의 변경 파일을 볼")
    }
}
