package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.TaskDocument
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

@Repository
class TaskCache(private val jdbcClient: JdbcClient) {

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
