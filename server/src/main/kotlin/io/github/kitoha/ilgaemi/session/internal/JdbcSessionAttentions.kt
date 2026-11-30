package io.github.kitoha.ilgaemi.session.internal

import io.github.kitoha.ilgaemi.session.SessionAttention
import io.github.kitoha.ilgaemi.session.SessionAttentions
import io.github.kitoha.ilgaemi.vault.RecordFormat
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Repository
class JdbcSessionAttentions(
    @Qualifier("readerJdbcClient") private val readerJdbcClient: JdbcClient,
    private val taskDocuments: TaskDocuments,
    private val clock: Clock,
) : SessionAttentions {

    override fun current(): List<SessionAttention> {
        val now = clock.instant()
        return (recordMissing(now) + disconnected(now)).sortedByDescending { it.at }
    }

    private fun recordMissing(now: Instant): List<SessionAttention> {
        val ended = readerJdbcClient.sql(ENDED_SESSIONS)
            .param("endedSince", now.minus(LOOKBACK).toEpochMilli())
            .query { rs, _ ->
                EndedSession(
                    id = rs.getString("id"),
                    projectId = rs.getString("project_id"),
                    taskId = rs.getString("task_id"),
                    role = rs.getString("role"),
                    endedAt = Instant.ofEpochMilli(rs.getLong("ended_at")),
                    filesEditedWithoutTask = rs.getInt("files_edited_without_task"),
                )
            }
            .list()
        val latestPerTask = ended.filter { it.taskId != null }.distinctBy { it.projectId to it.taskId }
        val taskless = ended.filter { it.taskId == null && it.filesEditedWithoutTask > 0 }
        return latestPerTask.mapNotNull(::missingRecordOfTask) + taskless.map(::editedWithoutTask)
    }

    private fun missingRecordOfTask(session: EndedSession): SessionAttention? {
        val taskId = session.taskId?.takeIf(TaskId::isValid)?.let(TaskId::of) ?: return null
        val stored = try {
            taskDocuments.read(session.projectId, taskId)
        } catch (failure: Exception) {
            log.warn("cannot read {} of {} to check the record", taskId, session.projectId, failure)
            null
        } ?: return null
        val reason = RecordFormat.check(stored.document).reason ?: return null
        return SessionAttention(SessionAttention.Kind.RECORD_MISSING, session.id, session.projectId, session.taskId, session.role, reason, session.endedAt)
    }

    private fun editedWithoutTask(session: EndedSession) =
        SessionAttention(
            SessionAttention.Kind.RECORD_MISSING,
            session.id,
            session.projectId,
            null,
            session.role,
            "업무 없이 파일 ${session.filesEditedWithoutTask}개를 고치고 끝났어요. 기록할 업무가 없어요.",
            session.endedAt,
        )

    private fun disconnected(now: Instant): List<SessionAttention> =
        readerJdbcClient.sql(SILENT_SESSIONS)
            .param("silentBefore", now.minus(SILENCE).toEpochMilli())
            .query { rs, _ ->
                SessionAttention(
                    kind = SessionAttention.Kind.DISCONNECTED,
                    sessionId = rs.getString("id"),
                    projectId = rs.getString("project_id"),
                    taskId = rs.getString("task_id"),
                    role = rs.getString("role"),
                    reason = "${SILENCE.toMinutes()}분 넘게 아무 신호가 없는데 끝났다는 알림도 없었어요.",
                    at = Instant.ofEpochMilli(rs.getLong("last_event_at")),
                )
            }
            .list()

    private data class EndedSession(
        val id: String,
        val projectId: String,
        val taskId: String?,
        val role: String?,
        val endedAt: Instant,
        val filesEditedWithoutTask: Int,
    )

    private companion object {
        val LOOKBACK: Duration = Duration.ofDays(7)
        val SILENCE: Duration = Duration.ofMinutes(30)
        val log = LoggerFactory.getLogger(JdbcSessionAttentions::class.java)

        const val ENDED_SESSIONS = """
            select s.id, s.project_id, s.task_id, s.role, s.ended_at,
                   case when s.task_id is null then (
                     select count(distinct coalesce(
                              json_extract(edit.payload, '${'$'}.tool_input.file_path'),
                              json_extract(edit.payload, '${'$'}.tool_input.notebook_path')))
                     from events edit
                     where edit.session_id = s.id
                       and edit.event = 'PostToolUse'
                       and json_extract(edit.payload, '${'$'}.tool_name') in ('Edit', 'MultiEdit', 'Write', 'NotebookEdit')
                   ) else 0 end as files_edited_without_task
            from sessions s
            where s.state = 'ended' and s.ended_at >= :endedSince
            order by s.ended_at desc
        """

        const val SILENT_SESSIONS = """
            select id, project_id, task_id, role, last_event_at
            from sessions
            where state = 'active' and last_event_at < :silentBefore
            order by last_event_at desc
        """
    }
}
