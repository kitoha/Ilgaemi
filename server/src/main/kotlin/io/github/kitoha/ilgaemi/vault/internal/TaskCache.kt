package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.TaskDocument
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

@Repository
class TaskCache(private val jdbcClient: JdbcClient) {

    fun find(projectId: String, id: String): Cached? =
        jdbcClient.sql("select state, doc_path, content_hash from tasks where project_id = :projectId and id = :id")
            .param("projectId", projectId)
            .param("id", id)
            .query { rs, _ -> Cached(rs.getString("state"), rs.getString("doc_path"), rs.getString("content_hash")) }
            .optional()
            .orElse(null)

    @Transactional
    fun removeExcept(projectId: String, keptIds: Set<String>) {
        val stale = jdbcClient.sql("select id from tasks where project_id = :projectId")
            .param("projectId", projectId)
            .query(String::class.java)
            .list()
            .filterNot { it in keptIds }
        stale.forEach { id ->
            jdbcClient.sql("delete from task_deps where project_id = :projectId and task_id = :id")
                .param("projectId", projectId).param("id", id).update()
            jdbcClient.sql("delete from tasks where project_id = :projectId and id = :id")
                .param("projectId", projectId).param("id", id).update()
        }
    }

    @Transactional
    fun clear(projectId: String) {
        jdbcClient.sql("delete from task_deps where project_id = :projectId").param("projectId", projectId).update()
        jdbcClient.sql("delete from tasks where project_id = :projectId").param("projectId", projectId).update()
    }

    data class Cached(val state: String, val docPath: String, val contentHash: String)

    @Transactional
    fun store(projectId: String, document: TaskDocument, docPath: String, contentHash: String, mtime: Long) {
        jdbcClient.sql(
            """
            insert into tasks (project_id, id, title, state, role, doc_path, content_hash, mtime)
            values (:projectId, :id, :title, :state, :role, :docPath, :contentHash, :mtime)
            on conflict (project_id, id) do update set
              title = excluded.title,
              state = excluded.state,
              role = excluded.role,
              doc_path = excluded.doc_path,
              content_hash = excluded.content_hash,
              mtime = excluded.mtime
            """.trimIndent(),
        )
            .param("projectId", projectId)
            .param("id", document.id.value)
            .param("title", document.title)
            .param("state", document.state)
            .param("role", document.role)
            .param("docPath", docPath)
            .param("contentHash", contentHash)
            .param("mtime", mtime)
            .update()
        jdbcClient.sql("delete from task_deps where project_id = :projectId and task_id = :id")
            .param("projectId", projectId)
            .param("id", document.id.value)
            .update()
        document.deps.distinct().forEach { dep ->
            jdbcClient.sql("insert into task_deps (project_id, task_id, depends_on) values (:projectId, :id, :dep)")
                .param("projectId", projectId)
                .param("id", document.id.value)
                .param("dep", dep.value)
                .update()
        }
    }
}
