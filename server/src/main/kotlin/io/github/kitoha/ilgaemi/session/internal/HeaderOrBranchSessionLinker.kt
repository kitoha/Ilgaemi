package io.github.kitoha.ilgaemi.session.internal

import io.github.kitoha.ilgaemi.git.Git
import io.github.kitoha.ilgaemi.session.LinkedTask
import io.github.kitoha.ilgaemi.session.SessionLink
import io.github.kitoha.ilgaemi.session.SessionLinkRequest
import io.github.kitoha.ilgaemi.session.SessionLinker
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.nio.file.Path

@Component
class HeaderOrBranchSessionLinker(
    private val git: Git,
    private val taskDocuments: TaskDocuments,
    private val storedSessions: StoredSessions,
) : SessionLinker {

    override fun linkFor(request: SessionLinkRequest): SessionLink =
        try {
            decide(request)
        } catch (failure: Exception) {
            log.warn("session {} keeps its task link: deciding the link failed", request.sessionId, failure)
            SessionLink.Kept
        }

    private fun decide(request: SessionLinkRequest): SessionLink {
        val requested = taskIdOf(request.requestedTask)
        val stored = storedSessions.find(request.sessionId)
        if (request.starting || stored == null) {
            val branch = branchOf(request.cwd)
            val task = listOfNotNull(requested, branch?.let(::taskIdOfBranch))
                .firstNotNullOfOrNull { candidate -> linkedTask(request.projectId, candidate) }
            return SessionLink.Established(branch, task)
        }
        if (requested == null || requested.value == stored.taskId) return SessionLink.Kept
        return linkedTask(stored.projectId, requested)?.let(SessionLink::Switched) ?: SessionLink.Kept
    }

    private fun linkedTask(projectId: String, id: TaskId): LinkedTask? {
        val stored = taskDocuments.read(projectId, id)
        if (stored == null) {
            log.info("task {} has no document in project {}; not linking", id, projectId)
            return null
        }
        return LinkedTask(id.value, stored.document.role)
    }

    private fun branchOf(cwd: String): String? =
        try {
            git.run(Path.of(cwd), listOf("symbolic-ref", "--quiet", "--short", "HEAD")).ifBlank { null }
        } catch (noBranch: Exception) {
            log.debug("no branch for {}", cwd, noBranch)
            null
        }

    private fun taskIdOf(raw: String?): TaskId? = raw?.trim()?.takeIf(TaskId::isValid)?.let(TaskId::of)

    private fun taskIdOfBranch(branch: String): TaskId? =
        branch.takeIf { it.startsWith(TASK_BRANCH_PREFIX) }?.removePrefix(TASK_BRANCH_PREFIX)?.let(::taskIdOf)

    private companion object {
        const val TASK_BRANCH_PREFIX = "ilgaemi/"
        val log = LoggerFactory.getLogger(HeaderOrBranchSessionLinker::class.java)
    }
}
