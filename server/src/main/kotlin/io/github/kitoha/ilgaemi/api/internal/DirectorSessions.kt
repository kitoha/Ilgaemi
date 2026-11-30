package io.github.kitoha.ilgaemi.api.internal

import org.springframework.stereotype.Component
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.HexFormat
import java.util.concurrent.ConcurrentHashMap

@Component
class DirectorSessions(private val clock: Clock) {

    private val openCodes = ConcurrentHashMap<String, Instant>()
    private val sessions = ConcurrentHashMap<String, Instant>()
    private val random = SecureRandom()

    val sessionLifetime: Duration = SESSION_LIFETIME

    fun issueOpenCode(): IssuedCode {
        forgetExpired()
        val code = randomSecret()
        val expiresAt = clock.instant().plus(OPEN_CODE_LIFETIME)
        openCodes[fingerprint(code)] = expiresAt
        return IssuedCode(code, expiresAt)
    }

    fun redeem(code: String): String? {
        val expiresAt = openCodes.remove(fingerprint(code)) ?: return null
        if (!clock.instant().isBefore(expiresAt)) return null
        val session = randomSecret()
        sessions[fingerprint(session)] = clock.instant().plus(SESSION_LIFETIME)
        return session
    }

    fun isValid(session: String?): Boolean {
        if (session.isNullOrEmpty()) return false
        val key = fingerprint(session)
        val expiresAt = sessions[key] ?: return false
        if (clock.instant().isBefore(expiresAt)) return true
        sessions.remove(key, expiresAt)
        return false
    }

    private fun forgetExpired() {
        val now = clock.instant()
        openCodes.entries.removeIf { !now.isBefore(it.value) }
        sessions.entries.removeIf { !now.isBefore(it.value) }
    }

    private fun randomSecret(): String = HexFormat.of().formatHex(ByteArray(SECRET_BYTES).also(random::nextBytes))

    private fun fingerprint(secret: String): String =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()))

    data class IssuedCode(val code: String, val expiresAt: Instant)

    companion object {
        const val COOKIE_NAME = "ilgaemi_director"
        val OPEN_CODE_LIFETIME: Duration = Duration.ofMinutes(2)
        val SESSION_LIFETIME: Duration = Duration.ofDays(30)
        private const val SECRET_BYTES = 32
    }
}
