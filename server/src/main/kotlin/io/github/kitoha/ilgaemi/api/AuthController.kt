package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.api.internal.DirectorSessions
import jakarta.servlet.http.HttpServletRequest
import org.springframework.http.CacheControl
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseCookie
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.net.URI
import java.net.URLEncoder

@RestController
class AuthController(private val directorSessions: DirectorSessions) {

    @PostMapping("/api/auth/open-url")
    fun openUrl(@RequestParam(required = false) next: String?, request: HttpServletRequest): ResponseEntity<OpenUrlResponse> {
        val issued = directorSessions.issueOpenCode()
        val nextQuery = next?.let { "&next=" + URLEncoder.encode(it, Charsets.UTF_8) }.orEmpty()
        val url = "http://127.0.0.1:${request.localPort}$OPEN_PATH?code=${issued.code}$nextQuery"
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(OpenUrlResponse(url, issued.expiresAt.toEpochMilli()))
    }

    @GetMapping(OPEN_PATH)
    fun open(@RequestParam(required = false) code: String?, @RequestParam(required = false) next: String?): ResponseEntity<Void> {
        val session = code?.let(directorSessions::redeem)
            ?: return ResponseEntity.status(HttpStatus.SEE_OTHER).location(URI.create(AUTH_REQUIRED_PATH)).build()
        val cookie = ResponseCookie.from(DirectorSessions.COOKIE_NAME, session)
            .httpOnly(true)
            .sameSite("Strict")
            .path("/")
            .maxAge(directorSessions.sessionLifetime)
            .build()
        return ResponseEntity.status(HttpStatus.SEE_OTHER)
            .header(HttpHeaders.SET_COOKIE, cookie.toString())
            .cacheControl(CacheControl.noStore())
            .location(screenWithin(next))
            .build()
    }

    private fun screenWithin(next: String?): URI {
        val isLocalPath = next != null &&
            next.startsWith("/") &&
            !next.startsWith("//") &&
            next.none { it == '\\' || it.isISOControl() }
        return if (isLocalPath) runCatching { URI(next) }.getOrDefault(HOME) else HOME
    }

    private companion object {
        const val OPEN_PATH = "/api/auth/open"
        const val AUTH_REQUIRED_PATH = "/auth-required"
        val HOME: URI = URI.create("/")
    }
}

data class OpenUrlResponse(val url: String, val expiresAt: Long)
