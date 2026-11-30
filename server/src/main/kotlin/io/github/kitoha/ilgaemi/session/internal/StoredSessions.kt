package io.github.kitoha.ilgaemi.session.internal

import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

@Repository
class StoredSessions(@Qualifier("readerJdbcClient") private val readerJdbcClient: JdbcClient) {

    fun find(sessionId: String): StoredSession? =
        readerJdbcClient.sql("select project_id, task_id from sessions where id = :id")
            .param("id", sessionId)
            .query { rs, _ -> StoredSession(rs.getString("project_id"), rs.getString("task_id")) }
            .optional()
            .orElse(null)

    data class StoredSession(val projectId: String, val taskId: String?)
}
