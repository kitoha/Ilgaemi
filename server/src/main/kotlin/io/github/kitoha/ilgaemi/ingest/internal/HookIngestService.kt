package io.github.kitoha.ilgaemi.ingest.internal

import io.github.kitoha.ilgaemi.session.SessionLinkRequest
import io.github.kitoha.ilgaemi.session.SessionLinker
import io.github.kitoha.ilgaemi.shared.auth.HookToken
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
        val receivedAt = clock.instant()
        hookEventWriter.write(event, payload, body, projectId, link, receivedAt)
        return if (event == STOP) stopGate.decide(payload.sessionId, payload.stopHookActive, receivedAt) else NO_DECISION
    }

    companion object {
        val NO_DECISION: Map<String, Any> = emptyMap()
        private const val SESSION_START = "SessionStart"
        private const val STOP = "Stop"
        private val log = LoggerFactory.getLogger(HookIngestService::class.java)
    }
}
