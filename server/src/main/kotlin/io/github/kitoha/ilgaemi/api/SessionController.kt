package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.session.SessionQuery
import io.github.kitoha.ilgaemi.session.SessionSummary
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

@RestController
class SessionController(private val sessionQuery: SessionQuery) {

    @GetMapping("/api/sessions")
    fun sessions(): SessionList = SessionList(sessionQuery.recentSessions())

    data class SessionList(val sessions: List<SessionSummary>)
}
