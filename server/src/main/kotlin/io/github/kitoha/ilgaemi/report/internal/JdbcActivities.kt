package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.report.Activities
import io.github.kitoha.ilgaemi.report.Activity
import io.github.kitoha.ilgaemi.report.ActivityKind
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.VerificationRecords
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.sql.ResultSet

@Repository
class JdbcActivities(
    @Qualifier("readerJdbcClient") private val reader: JdbcClient,
    private val objectMapper: ObjectMapper,
) : Activities {

    override fun ofProject(projectId: String, limit: Int): List<Activity> = read(projectId, null, limit)

    override fun ofTask(projectId: String, taskId: String, limit: Int): List<Activity> = read(projectId, taskId, limit)

    override fun addsLine(event: String, payload: String): Boolean {
        if (event != ToolCall.SUCCESS && event != ToolCall.FAILURE) return false
        val root = try {
            objectMapper.readTree(payload)
        } catch (malformed: JacksonException) {
            return false
        }
        val call = ToolCall(
            event = event,
            tool = root.textAt("/tool_name") ?: return false,
            cwd = root.textAt("/cwd"),
            filePath = root.textAt("/tool_input/file_path") ?: root.textAt("/tool_input/notebook_path"),
            command = root.textAt("/tool_input/command"),
            responseType = root.textAt("/tool_response/type"),
            stdout = root.textAt("/tool_response/stdout"),
            commitSha = root.textAt("/tool_response/gitOperation/commit/sha"),
            commitKind = root.textAt("/tool_response/gitOperation/commit/kind"),
            backgroundTaskId = root.textAt("/tool_response/backgroundTaskId"),
            interrupted = root.at("/tool_response/interrupted").asBoolean(false) || root.at("/is_interrupt").asBoolean(false),
            error = root.textAt("/error"),
        )
        return ToolLines.of(call, NO_ROOT) != null
    }

    private fun read(projectId: String, taskId: String?, limit: Int): List<Activity> =
        ActivityFeed.newestFirst(
            toolEntries(projectId, taskId, limit * EVENTS_PER_LINE) +
                declarationEntries(projectId, taskId, limit) +
                checkEntries(projectId, taskId, limit),
            limit,
        )

    private fun toolEntries(projectId: String, taskId: String?, limit: Int): List<ActivityEntry> {
        val taskFilter = if (taskId == null) "and s.task_id is not null" else "and s.task_id = :taskId"
        return reader.sql(TOOL_EVENTS.replace(TASK_FILTER, taskFilter))
            .param("projectId", projectId)
            .param("limit", limit)
            .withTask(taskId)
            .query { rs, _ -> toolEntry(rs, projectId) }
            .list()
            .filterNotNull()
    }

    private fun toolEntry(rs: ResultSet, projectId: String): ActivityEntry? {
        val call = ToolCall(
            event = rs.getString("event"),
            tool = rs.getString("tool") ?: return null,
            cwd = rs.getString("cwd"),
            filePath = rs.getString("file_path"),
            command = rs.getString("command"),
            responseType = rs.getString("response_type"),
            stdout = rs.getString("stdout"),
            commitSha = rs.getString("commit_sha"),
            commitKind = rs.getString("commit_kind"),
            backgroundTaskId = rs.getString("background_task_id"),
            interrupted = rs.getBoolean("interrupted"),
            error = rs.getString("error"),
        )
        val line = ToolLines.of(call, rs.getString("root_path")) ?: return null
        val eventId = rs.getLong("id")
        return ActivityEntry(
            activity = Activity(
                id = "event-$eventId",
                at = rs.getLong("received_at"),
                kind = line.kind.code,
                text = line.text,
                failed = line.failed,
                count = 1,
                projectId = projectId,
                taskId = rs.getString("task_id"),
                taskTitle = rs.getString("task_title"),
                sessionId = rs.getString("session_id"),
                role = rs.getString("role"),
            ),
            order = eventId,
            editedFile = line.editedFile,
        )
    }

    private fun declarationEntries(projectId: String, taskId: String?, limit: Int): List<ActivityEntry> {
        val taskFilter = if (taskId == null) "" else "and tr.task_id = :taskId"
        return reader.sql(DECLARATIONS.replace(TASK_FILTER, taskFilter))
            .param("projectId", projectId)
            .param("limit", limit)
            .withTask(taskId)
            .query { rs, _ ->
                val id = rs.getLong("id")
                val reason = rs.getString("reason")?.let(ToolLines::firstLine).orEmpty()
                val waiting = rs.getString("to_state") == WAITING_LABEL
                ActivityEntry(
                    activity = Activity(
                        id = "transition-$id",
                        at = rs.getLong("at"),
                        kind = (if (waiting) ActivityKind.WAITING else ActivityKind.QUESTION).code,
                        text = if (waiting) "$reason 완료를 기다려요" else "질문: $reason",
                        failed = false,
                        count = 1,
                        projectId = projectId,
                        taskId = rs.getString("task_id"),
                        taskTitle = rs.getString("task_title"),
                        sessionId = null,
                        role = rs.getString("role"),
                    ),
                    order = id,
                )
            }
            .list()
    }

    private fun checkEntries(projectId: String, taskId: String?, limit: Int): List<ActivityEntry> {
        val taskFilter = if (taskId == null) "" else "and v.task_id = :taskId"
        return reader.sql(CHECKS.replace(TASK_FILTER, taskFilter))
            .param("projectId", projectId)
            .param("baselineNote", "${VerificationRecords.BASELINE_NOTE_PREFIX}%")
            .param("limit", limit)
            .withTask(taskId)
            .query { rs, _ ->
                val grade = Grade.ofCode(rs.getString("grade"))
                val finishedAt = rs.getLong("finished_at")
                ActivityEntry(
                    activity = Activity(
                        id = "verification-${rs.getString("id")}",
                        at = finishedAt,
                        kind = ActivityKind.CHECK.code,
                        text = checkText(
                            kind = rs.getString("kind"),
                            grade = grade,
                            exitCode = rs.getInt("exit_code").takeUnless { rs.wasNull() },
                            firstOutputLine = rs.getString("output_head")?.let(ToolLines::firstLine),
                        ),
                        failed = grade == Grade.FAILED,
                        count = 1,
                        projectId = projectId,
                        taskId = rs.getString("task_id"),
                        taskTitle = rs.getString("task_title"),
                        sessionId = rs.getString("session_id"),
                        role = rs.getString("role"),
                    ),
                    order = finishedAt,
                )
            }
            .list()
    }

    private fun checkText(kind: String, grade: Grade, exitCode: Int?, firstOutputLine: String?): String {
        val name = if (kind == VerificationKind.FAST.code) "빠른 검사" else "전체 검사"
        return when (grade) {
            Grade.VERIFIED -> "$name 통과"
            Grade.FAILED -> "$name 실패" + exitCode?.let { " · 종료 코드 $it" }.orEmpty()
            else -> "$name ${grade.label}" + firstOutputLine?.let { " · $it" }.orEmpty()
        }
    }

    private fun JdbcClient.StatementSpec.withTask(taskId: String?): JdbcClient.StatementSpec =
        if (taskId == null) this else param("taskId", taskId)

    private fun JsonNode.textAt(pointer: String): String? =
        at(pointer).takeIf(JsonNode::isString)?.stringValue()?.takeIf(String::isNotBlank)

    private companion object {
        const val EVENTS_PER_LINE = 5
        const val NO_ROOT = "/"
        const val WAITING_LABEL = "선행 대기"
        const val TASK_FILTER = "{taskFilter}"

        const val TOOL_EVENTS = """
            select e.id, e.event, e.received_at, e.session_id, s.task_id, s.role, t.title as task_title, p.root_path,
                   json_extract(e.payload, '${'$'}.tool_name') as tool,
                   json_extract(e.payload, '${'$'}.cwd') as cwd,
                   coalesce(json_extract(e.payload, '${'$'}.tool_input.file_path'),
                            json_extract(e.payload, '${'$'}.tool_input.notebook_path')) as file_path,
                   json_extract(e.payload, '${'$'}.tool_input.command') as command,
                   json_extract(e.payload, '${'$'}.tool_response.type') as response_type,
                   substr(json_extract(e.payload, '${'$'}.tool_response.stdout'), 1, 4000) as stdout,
                   json_extract(e.payload, '${'$'}.tool_response.gitOperation.commit.sha') as commit_sha,
                   json_extract(e.payload, '${'$'}.tool_response.gitOperation.commit.kind') as commit_kind,
                   json_extract(e.payload, '${'$'}.tool_response.backgroundTaskId') as background_task_id,
                   coalesce(json_extract(e.payload, '${'$'}.tool_response.interrupted'),
                            json_extract(e.payload, '${'$'}.is_interrupt'), 0) as interrupted,
                   substr(json_extract(e.payload, '${'$'}.error'), 1, 200) as error
            from events e
            join sessions s on s.id = e.session_id
            join projects p on p.id = s.project_id
            left join tasks t on t.project_id = s.project_id and t.id = s.task_id
            where s.project_id = :projectId {taskFilter}
              and e.event in ('PostToolUse', 'PostToolUseFailure')
              and json_extract(e.payload, '${'$'}.tool_name') in ('Edit', 'MultiEdit', 'Write', 'NotebookEdit', 'Bash')
            order by e.id desc
            limit :limit
        """

        const val DECLARATIONS = """
            select tr.id, tr.task_id, tr.to_state, tr.reason, tr.at, t.title as task_title, t.role
            from task_transitions tr
            left join tasks t on t.project_id = tr.project_id and t.id = tr.task_id
            where tr.project_id = :projectId {taskFilter}
              and tr.actor = 'ant' and tr.to_state in ('질문 있음', '선행 대기')
            order by tr.at desc, tr.id desc
            limit :limit
        """

        const val CHECKS = """
            select v.id, v.task_id, v.session_id, v.kind, v.grade, v.exit_code, v.finished_at,
                   substr(v.output_tail, 1, 400) as output_head, t.title as task_title, t.role
            from verifications v
            left join tasks t on t.project_id = v.project_id and t.id = v.task_id
            where v.project_id = :projectId {taskFilter}
              and v.finished_at is not null
              and coalesce(v.output_tail, '') not like :baselineNote
            order by v.finished_at desc, v.id desc
            limit :limit
        """
    }
}
