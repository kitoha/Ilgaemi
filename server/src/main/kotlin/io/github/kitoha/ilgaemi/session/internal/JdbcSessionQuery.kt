package io.github.kitoha.ilgaemi.session.internal

import io.github.kitoha.ilgaemi.session.SessionQuery
import io.github.kitoha.ilgaemi.session.SessionRole
import io.github.kitoha.ilgaemi.session.SessionSummary
import io.github.kitoha.ilgaemi.session.StopGateState
import io.github.kitoha.ilgaemi.session.SessionTaskLink
import io.github.kitoha.ilgaemi.session.ToolActivity
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.sql.ResultSet
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Repository
class JdbcSessionQuery(
    @Qualifier("readerJdbcClient") private val readerJdbcClient: JdbcClient,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
) : SessionQuery {

    override fun recentSessions(): List<SessionSummary> {
        val now = clock.instant()
        return readerJdbcClient.sql(RECENT_SESSIONS)
            .param("endedSince", now.minus(ENDED_SESSIONS_KEPT).toEpochMilli())
            .query { rs, _ -> summaryOf(rs, now) }
            .list()
    }

    override fun stopGateState(sessionId: String): StopGateState? =
        readerJdbcClient.sql("select id, project_id, task_id, cwd, stop_blocks from sessions where id = :id")
            .param("id", sessionId)
            .query { rs, _ ->
                StopGateState(
                    sessionId = rs.getString("id"),
                    projectId = rs.getString("project_id"),
                    taskId = rs.getString("task_id"),
                    cwd = rs.getString("cwd"),
                    stopBlocks = rs.getInt("stop_blocks"),
                )
            }
            .optional()
            .orElse(null)

    override fun editsAfterLastReview(projectId: String, taskId: String, reviewer: String): List<String?> =
        readerJdbcClient.sql(EDITS_AFTER_LAST_REVIEW)
            .param("projectId", projectId)
            .param("taskId", taskId)
            .param("reviewer", reviewer)
            .query { rs, _ -> rs.getString("path") }
            .list()

    override fun lastWorkingDirectory(projectId: String, taskId: String): String? =
        readerJdbcClient.sql(
            "select cwd from sessions where project_id = :projectId and task_id = :taskId order by last_event_at desc, started_at desc limit 1",
        )
            .param("projectId", projectId)
            .param("taskId", taskId)
            .query(String::class.java)
            .optional()
            .orElse(null)

    override fun linkOf(sessionId: String): SessionTaskLink? =
        readerJdbcClient.sql("select task_id, branch from sessions where id = :id and task_id is not null")
            .param("id", sessionId)
            .query { rs, _ -> SessionTaskLink(rs.getString("task_id"), rs.getString("branch")) }
            .optional()
            .orElse(null)

    override fun roles(): List<SessionRole> =
        readerJdbcClient.sql(
            "select project_id, role, min(started_at) as first_seen from sessions where role is not null and role <> '' group by project_id, role",
        )
            .query { rs, _ -> SessionRole(rs.getString("project_id"), rs.getString("role"), Instant.ofEpochMilli(rs.getLong("first_seen"))) }
            .list()

    private fun summaryOf(rs: ResultSet, now: Instant): SessionSummary {
        val startedAt = Instant.ofEpochMilli(rs.getLong("started_at"))
        val endedAt = rs.getLong("ended_at").takeUnless { rs.wasNull() }?.let(Instant::ofEpochMilli)
        return SessionSummary(
            id = rs.getString("id"),
            projectId = rs.getString("project_id"),
            state = rs.getString("state"),
            taskId = rs.getString("task_id"),
            taskTitle = rs.getString("task_title"),
            role = rs.getString("role"),
            branch = rs.getString("branch"),
            startedAt = startedAt,
            lastEventAt = Instant.ofEpochMilli(rs.getLong("last_event_at")),
            endedAt = endedAt,
            elapsedMillis = Duration.between(startedAt, endedAt ?: now).toMillis().coerceAtLeast(0),
            lastTool = lastToolOf(rs),
            filesEditedWithoutTask = rs.getInt("files_edited_without_task"),
            turn = turnOf(rs.getString("state"), rs.getString("last_turn_event")),
        )
    }

    private fun turnOf(state: String, lastTurnEvent: String?): String? = when {
        state != ACTIVE -> null
        lastTurnEvent == null || lastTurnEvent == STOP -> WAITING
        else -> WORKING
    }

    private fun lastToolOf(rs: ResultSet): ToolActivity? {
        val fields = rs.getString("last_tool_fields") ?: return null
        val values = objectMapper.readTree(fields)
        val tool = values.textAt(TOOL_NAME) ?: return null
        val projectRoot = rs.getString("root_path")
        val target = values.textAt(FILE_PATH)?.let { relativeToProject(it, projectRoot) }
            ?: values.textAt(NOTEBOOK_PATH)?.let { relativeToProject(it, projectRoot) }
            ?: values.textAt(COMMAND)?.lineSequence()?.map(String::trim)?.firstOrNull(String::isNotEmpty)
            ?: values.textAt(PATTERN)
            ?: values.textAt(URL)
            ?: values.textAt(DESCRIPTION)
        return ToolActivity(tool, target?.take(MAX_TARGET_LENGTH), Instant.ofEpochMilli(rs.getLong("last_tool_at")))
    }

    private fun relativeToProject(file: String, projectRoot: String): String =
        try {
            val root = Path.of(projectRoot)
            val path = Path.of(file)
            if (path.isAbsolute && path.startsWith(root)) root.relativize(path).joinToString("/") else file
        } catch (invalid: InvalidPathException) {
            file
        }

    private fun JsonNode.textAt(index: Int): String? =
        get(index)?.takeIf(JsonNode::isString)?.stringValue()?.takeIf(String::isNotBlank)

    private companion object {
        const val EDITS_AFTER_LAST_REVIEW =
            "with task_sessions as (select id from sessions where project_id = :projectId and task_id = :taskId), " +
                "last_review as (select coalesce(max(id), 0) as id from events " +
                "where session_id in (select id from task_sessions) and event = 'SubagentStop' " +
                "and json_extract(payload, '$.agent_type') = :reviewer) " +
                "select coalesce(json_extract(payload, '$.tool_input.file_path'), " +
                "json_extract(payload, '$.tool_input.notebook_path')) as path from events " +
                "where session_id in (select id from task_sessions) and event = 'PostToolUse' " +
                "and id > (select id from last_review) " +
                "and json_extract(payload, '$.tool_name') in ('Edit', 'MultiEdit', 'Write', 'NotebookEdit') " +
                "and coalesce(json_extract(payload, '$.agent_type'), '') <> :reviewer " +
                "order by id"
        val ENDED_SESSIONS_KEPT: Duration = Duration.ofHours(24)
        const val MAX_TARGET_LENGTH = 200
        const val TOOL_NAME = 0
        const val FILE_PATH = 1
        const val NOTEBOOK_PATH = 2
        const val COMMAND = 3
        const val PATTERN = 4
        const val URL = 5
        const val DESCRIPTION = 6
        const val ACTIVE = "active"
        const val STOP = "Stop"
        const val WORKING = "working"
        const val WAITING = "waiting"

        const val RECENT_SESSIONS = """
            select s.id, s.project_id, s.state, s.task_id, t.title as task_title, s.role, s.branch,
                   s.started_at, s.last_event_at, s.ended_at, p.root_path,
                   json_extract(e.payload, '${'$'}.tool_name', '${'$'}.tool_input.file_path',
                                '${'$'}.tool_input.notebook_path', '${'$'}.tool_input.command',
                                '${'$'}.tool_input.pattern', '${'$'}.tool_input.url',
                                '${'$'}.tool_input.description') as last_tool_fields,
                   e.received_at as last_tool_at,
                   case when s.task_id is null then (
                     select count(distinct coalesce(
                              json_extract(edit.payload, '${'$'}.tool_input.file_path'),
                              json_extract(edit.payload, '${'$'}.tool_input.notebook_path')))
                     from events edit
                     where edit.session_id = s.id
                       and edit.event = 'PostToolUse'
                       and json_extract(edit.payload, '${'$'}.tool_name') in ('Edit', 'MultiEdit', 'Write', 'NotebookEdit')
                   ) else 0 end as files_edited_without_task,
                   (
                     select turn.event from events turn
                     where turn.session_id = s.id
                       and turn.event in ('UserPromptSubmit', 'PreToolUse', 'PostToolUse', 'PostToolUseFailure', 'Stop')
                     order by turn.seq desc
                     limit 1
                   ) as last_turn_event
            from sessions s
            join projects p on p.id = s.project_id
            left join tasks t on t.project_id = s.project_id and t.id = s.task_id
            left join events e on e.id = (
              select last.id from events last
              where last.session_id = s.id and last.event = 'PostToolUse'
              order by last.seq desc
              limit 1
            )
            where s.state = 'active' or s.ended_at >= :endedSince
            order by case when s.state = 'active' then 0 else 1 end, s.last_event_at desc, s.started_at desc
        """
    }
}
