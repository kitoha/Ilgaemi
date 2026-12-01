package io.github.kitoha.ilgaemi.session.internal

import io.github.kitoha.ilgaemi.session.SessionActivity
import io.github.kitoha.ilgaemi.session.SessionActivity.Kind
import io.github.kitoha.ilgaemi.session.SessionLink
import io.github.kitoha.ilgaemi.session.SessionRecorder
import io.github.kitoha.ilgaemi.session.SessionUpdated
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

@Repository
class JdbcSessionRecorder(
    private val jdbcClient: JdbcClient,
    private val eventPublisher: ApplicationEventPublisher,
) : SessionRecorder {

    override fun record(activity: SessionActivity) {
        val endedAt = activity.at.toEpochMilli().takeIf { activity.kind == Kind.ENDED }
        val link = activity.link
        val task = when (link) {
            is SessionLink.Established -> link.task
            is SessionLink.Switched -> link.task
            SessionLink.Kept -> null
        }
        jdbcClient.sql(INSERT_OR_UPDATE + KIND_UPDATES.getValue(activity.kind) + linkUpdates(link))
            .param("id", activity.sessionId)
            .param("projectId", activity.projectId)
            .param("cwd", activity.cwd)
            .param("state", if (activity.kind == Kind.ENDED) STATE_ENDED else STATE_ACTIVE)
            .param("source", activity.source)
            .param("at", activity.at.toEpochMilli())
            .param("endedAt", endedAt)
            .param("taskId", task?.id)
            .param("role", task?.role)
            .param("branch", (link as? SessionLink.Established)?.branch)
            .update()
        if (activity.kind != Kind.OTHER || link != SessionLink.Kept) {
            eventPublisher.publishEvent(SessionUpdated(activity.sessionId))
        }
    }

    override fun recordStopBlock(sessionId: String): Int =
        jdbcClient.sql("update sessions set stop_blocks = stop_blocks + 1 where id = :id returning stop_blocks")
            .param("id", sessionId)
            .query(Int::class.java)
            .optional()
            .orElse(0)

    private fun linkUpdates(link: SessionLink): String =
        when (link) {
            is SessionLink.Established -> "$TASK_UPDATE, branch = excluded.branch"
            is SessionLink.Switched -> TASK_UPDATE
            SessionLink.Kept -> ""
        }

    private companion object {
        const val STATE_ACTIVE = "active"
        const val STATE_ENDED = "ended"

        const val INSERT_OR_UPDATE = """
            insert into sessions (id, project_id, task_id, role, cwd, branch, state, source, started_at, last_event_at, ended_at)
            values (:id, :projectId, :taskId, :role, :cwd, :branch, :state, :source, :at, :at, :endedAt)
            on conflict (id) do update set last_event_at = excluded.last_event_at
        """

        const val TASK_UPDATE = ", task_id = excluded.task_id, role = excluded.role"

        val KIND_UPDATES = mapOf(
            Kind.STARTED to ", project_id = excluded.project_id, cwd = excluded.cwd, source = excluded.source, " +
                "state = '$STATE_ACTIVE', ended_at = null",
            Kind.PROMPTED to ", stop_blocks = 0",
            Kind.TOOL_USED to "",
            Kind.ENDED to ", state = '$STATE_ENDED', ended_at = excluded.ended_at",
            Kind.OTHER to "",
        )
    }
}
