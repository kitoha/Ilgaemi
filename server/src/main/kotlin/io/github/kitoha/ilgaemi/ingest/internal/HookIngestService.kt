package io.github.kitoha.ilgaemi.ingest.internal

import io.github.kitoha.ilgaemi.session.SessionLink
import io.github.kitoha.ilgaemi.session.SessionLinkRequest
import io.github.kitoha.ilgaemi.session.SessionLinker
import io.github.kitoha.ilgaemi.shared.auth.HookToken
import io.github.kitoha.ilgaemi.vault.Briefing
import io.github.kitoha.ilgaemi.vault.Briefings
import io.github.kitoha.ilgaemi.vault.TaskId
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import tools.jackson.databind.ObjectMapper
import java.time.Clock

@Service
class HookIngestService(
    private val hookToken: HookToken,
    private val projectResolver: ProjectResolver,
    private val sessionLinker: SessionLinker,
    private val hookEventWriter: HookEventWriter,
    private val briefings: Briefings,
    private val preToolUseGuard: PreToolUseGuard,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
    private val stopGate: StopGate,
) {

    fun handle(event: String, authorization: String?, requestedTask: String?, body: String): Map<String, Any> {
        if (!hookToken.matches(authorization)) {
            log.warn("hook {} rejected: missing or wrong token", event)
            return NO_DECISION
        }
        val payload = HookPayload.parse(objectMapper, body)
        if (payload == null) {
            log.warn("hook {} ignored: body has no session_id or cwd", event)
            return NO_DECISION
        }
        val projectId = projectResolver.projectIdFor(payload.cwd)
        if (projectId == null) {
            log.debug("hook {} ignored: {} is not under a registered project", event, payload.cwd)
            return NO_DECISION
        }
        val link = sessionLinker.linkFor(
            SessionLinkRequest(
                sessionId = payload.sessionId,
                projectId = projectId,
                cwd = payload.cwd,
                requestedTask = requestedTask,
                starting = event == SESSION_START,
            ),
        )
        val briefing = if (event == SESSION_START) briefingFor(projectId, payload, link) else null
        val receivedAt = clock.instant()
        hookEventWriter.write(event, payload, body, projectId, link, receivedAt)
        if (event == STOP) return stopGate.decide(payload.sessionId, payload.stopHookActive, receivedAt)
        if (event == PreToolUseGuard.PRE_TOOL_USE) return preToolUseGuard.decide(projectId, payload.sessionId, body)
        if (briefing == null) return NO_DECISION
        hookEventWriter.writeBriefingDelivered(payload.sessionId, payload.source, briefing, receivedAt)
        return sessionStartResponse(briefing)
    }

    private fun briefingFor(projectId: String, payload: HookPayload, link: SessionLink): Briefing? =
        try {
            briefings.compose(projectId, linkedTaskId(link), payload.source)
        } catch (failure: Exception) {
            log.warn("session {} starts without a briefing: composing it failed", payload.sessionId, failure)
            null
        }

    private fun linkedTaskId(link: SessionLink): TaskId? {
        val id = when (link) {
            is SessionLink.Established -> link.task?.id
            is SessionLink.Switched -> link.task.id
            SessionLink.Kept -> null
        }
        return id?.takeIf(TaskId::isValid)?.let(TaskId::of)
    }

    private fun sessionStartResponse(briefing: Briefing): Map<String, Any> =
        mapOf(
            "hookSpecificOutput" to mapOf(
                "hookEventName" to SESSION_START,
                "additionalContext" to briefing.text,
            ),
        )

    companion object {
        val NO_DECISION: Map<String, Any> = emptyMap()
        private const val SESSION_START = "SessionStart"
        private const val STOP = "Stop"
        private val log = LoggerFactory.getLogger(HookIngestService::class.java)
    }
}
