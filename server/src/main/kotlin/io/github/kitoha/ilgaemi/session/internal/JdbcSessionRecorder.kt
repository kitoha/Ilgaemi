package io.github.kitoha.ilgaemi.session.internal

import io.github.kitoha.ilgaemi.session.SessionActivity
import io.github.kitoha.ilgaemi.session.SessionActivity.Kind
import io.github.kitoha.ilgaemi.session.SessionRecorder
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository

@Repository
class JdbcSessionRecorder(private val jdbcClient: JdbcClient) : SessionRecorder {

    override fun record(activity: SessionActivity) {
        val endedAt = activity.at.toEpochMilli().takeIf { activity.kind == Kind.ENDED }
        jdbcClient.sql(INSERT_OR_UPDATE + UPDATES.getValue(activity.kind))
            .param("id", activity.sessionId)
            .param("projectId", activity.projectId)
            .param("cwd", activity.cwd)
            .param("state", if (activity.kind == Kind.ENDED) STATE_ENDED else STATE_ACTIVE)
            .param("source", activity.source)
            .param("at", activity.at.toEpochMilli())
            .param("endedAt", endedAt)
            .update()
    }

    private companion object {
        const val STATE_ACTIVE = "active"
        const val STATE_ENDED = "ended"

        const val INSERT_OR_UPDATE = """
            insert into sessions (id, project_id, cwd, state, source, started_at, last_event_at, ended_at)
            values (:id, :projectId, :cwd, :state, :source, :at, :at, :endedAt)
            on conflict (id) do update set last_event_at = excluded.last_event_at
        """

        val UPDATES = mapOf(
            Kind.STARTED to ", cwd = excluded.cwd, source = excluded.source, state = '$STATE_ACTIVE', ended_at = null",
            Kind.PROMPTED to ", stop_blocks = 0",
            Kind.ENDED to ", state = '$STATE_ENDED', ended_at = excluded.ended_at",
            Kind.OTHER to "",
        )
    }
}
