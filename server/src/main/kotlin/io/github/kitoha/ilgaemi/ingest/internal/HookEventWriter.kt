package io.github.kitoha.ilgaemi.ingest.internal

import io.github.kitoha.ilgaemi.ingest.HookEventStored
import io.github.kitoha.ilgaemi.session.SessionActivity
import io.github.kitoha.ilgaemi.session.SessionLink
import io.github.kitoha.ilgaemi.session.SessionRecorder
import io.github.kitoha.ilgaemi.vault.Briefing
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import tools.jackson.databind.ObjectMapper
import java.time.Instant

@Component
class HookEventWriter(
    private val jdbcClient: JdbcClient,
    private val sessionRecorder: SessionRecorder,
    private val objectMapper: ObjectMapper,
    private val eventPublisher: ApplicationEventPublisher,
) {

    @Transactional
    fun write(
        event: String,
        payload: HookPayload,
        raw: String,
        projectId: String,
        link: SessionLink,
        receivedAt: Instant,
    ) {
        val inserted = jdbcClient.sql(INSERT_EVENT)
            .param("sessionId", payload.sessionId)
            .param("event", event)
            .param("toolUseId", payload.toolUseId)
            .param("receivedAt", receivedAt.toEpochMilli())
            .param("payload", raw)
            .update()
        if (inserted == 0) return
        eventPublisher.publishEvent(HookEventStored(projectId, event, raw))
        sessionRecorder.record(
            SessionActivity(
                sessionId = payload.sessionId,
                projectId = projectId,
                cwd = payload.cwd,
                kind = sessionKindOf(event),
                source = payload.source,
                at = receivedAt,
                link = link,
            ),
        )
    }

    @Transactional
    fun writeBriefingDelivered(sessionId: String, source: String?, briefing: Briefing, receivedAt: Instant) {
        val payload = linkedMapOf<String, Any?>(
            "source" to source,
            "sections" to briefing.sections,
            "characters" to briefing.text.length,
        )
        jdbcClient.sql(INSERT_EVENT)
            .param("sessionId", sessionId)
            .param("event", BRIEFING_DELIVERED)
            .param("toolUseId", null)
            .param("receivedAt", receivedAt.toEpochMilli())
            .param("payload", objectMapper.writeValueAsString(payload))
            .update()
    }

    private fun sessionKindOf(event: String): SessionActivity.Kind =
        when (event) {
            "SessionStart" -> SessionActivity.Kind.STARTED
            "UserPromptSubmit" -> SessionActivity.Kind.PROMPTED
            "PostToolUse" -> SessionActivity.Kind.TOOL_USED
            "SessionEnd" -> SessionActivity.Kind.ENDED
            else -> SessionActivity.Kind.OTHER
        }

    private companion object {
        const val BRIEFING_DELIVERED = "BriefingDelivered"
        const val INSERT_EVENT = """
            insert into events (session_id, seq, event, tool_use_id, received_at, payload)
            values (
              :sessionId,
              (select coalesce(max(seq), 0) + 1 from events where session_id = :sessionId),
              :event, :toolUseId, :receivedAt, :payload
            )
            on conflict (tool_use_id, event) where tool_use_id is not null do nothing
        """
    }
}
