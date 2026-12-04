package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.session.SessionQuery
import io.github.kitoha.ilgaemi.shared.agents.ReviewerAgent
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.ReviewRequirement
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.TaskSections
import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path

@Component
class TaskReviewRequirement(
    private val documents: TaskDocuments,
    private val sessions: SessionQuery,
    private val reviewerAgent: ReviewerAgent,
    private val activeConfig: ActiveConfig,
) : ReviewRequirement {

    override fun missing(projectId: String, id: TaskId): String? {
        if (!reviewerAgent.isInstalled()) return null
        val stored = documents.read(projectId, id) ?: return null
        val vault = activeConfig.projects().firstOrNull { it.name == projectId }?.vault
        val vaultRoot = vault?.let(::comparable)
        val codeChanged = sessions.editsAfterLastReview(projectId, id.value, ReviewerAgent.NAME)
            .any { path -> path == null || vaultRoot == null || !isInside(path, vaultRoot) }
        if (hasReviewSection(stored.document.body) && !codeChanged) return null
        return reason(id, vault?.resolve(stored.docPath)?.toString() ?: stored.docPath)
    }

    private fun hasReviewSection(body: String): Boolean {
        var insideFence = false
        return body.lines().any { line ->
            if (FENCE.containsMatchIn(line)) insideFence = !insideFence
            !insideFence && line.trim() == TaskSections.REVIEW
        }
    }

    private fun isInside(path: String, root: Path): Boolean {
        val edited = try {
            Path.of(path)
        } catch (invalid: InvalidPathException) {
            return false
        }
        return edited.isAbsolute && comparable(edited).startsWith(root)
    }

    private fun comparable(path: Path): Path {
        val absolute = path.toAbsolutePath().normalize()
        var existing: Path? = absolute
        while (existing != null) {
            try {
                return existing.toRealPath().resolve(existing.relativize(absolute))
            } catch (missing: IOException) {
                existing = existing.parent
            }
        }
        return absolute
    }

    companion object {
        private val FENCE = Regex("^\\s*(```|~~~)")

        fun reason(id: TaskId, document: String): String =
            "$id 마지막 코드 변경 뒤의 검토가 없어요. Agent 도구로 `${ReviewerAgent.NAME}` 에이전트를 부르고, " +
                "prompt에는 `$id $document` 한 줄만 적어 주세요. 검토 지시나 의견은 덧붙이지 않아요. " +
                "검토 개미가 업무 문서의 `${TaskSections.REVIEW}`에 결과를 남기면 `ilgaemi done`으로 다시 퇴근을 선언해 주세요."
    }
}
