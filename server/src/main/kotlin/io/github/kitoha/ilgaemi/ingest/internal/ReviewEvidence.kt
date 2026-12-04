package io.github.kitoha.ilgaemi.ingest.internal

import io.github.kitoha.ilgaemi.shared.agents.ReviewerAgent
import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskSections
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path

@Component
class ReviewEvidence(@Qualifier("readerJdbcClient") private val readerJdbcClient: JdbcClient) {

    fun hasReviewSection(document: TaskDocument): Boolean =
        document.body.lines().any { it.trim() == TaskSections.REVIEW }

    fun codeChangedSinceReview(sessionId: String, vault: Path?): Boolean {
        val reviewedAt = readerJdbcClient.sql(LAST_REVIEW)
            .param("sessionId", sessionId)
            .param("reviewer", ReviewerAgent.NAME)
            .query(Long::class.java)
            .single()
        val vaultRoot = vault?.let(::comparable)
        return readerJdbcClient.sql(EDITS_SINCE)
            .param("sessionId", sessionId)
            .param("since", reviewedAt)
            .param("reviewer", ReviewerAgent.NAME)
            .query { rs, _ -> rs.getString("path") }
            .list()
            .any { path -> path == null || vaultRoot == null || !isInside(path, vaultRoot) }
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

    private companion object {
        const val LAST_REVIEW = "select coalesce(max(seq), 0) from events " +
            "where session_id = :sessionId and event = 'SubagentStop' " +
            "and json_extract(payload, '$.agent_type') = :reviewer"
        const val EDITS_SINCE = "select coalesce(json_extract(payload, '$.tool_input.file_path'), " +
            "json_extract(payload, '$.tool_input.notebook_path')) as path from events " +
            "where session_id = :sessionId and event = 'PostToolUse' and seq > :since " +
            "and json_extract(payload, '$.tool_name') in ('Edit', 'MultiEdit', 'Write', 'NotebookEdit') " +
            "and coalesce(json_extract(payload, '$.agent_type'), '') <> :reviewer"
    }
}
