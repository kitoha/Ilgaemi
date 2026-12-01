package io.github.kitoha.ilgaemi.api.internal

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

class DirectorSessionsTest {

    private val clock = MovableClock()
    private val sessions = DirectorSessions(clock)

    @Test
    fun `an open code works once`() {
        val code = sessions.issueOpenCode().code

        val session = sessions.redeem(code)

        assertThat(sessions.isValid(session)).isTrue()
        assertThat(sessions.redeem(code)).isNull()
    }

    @Test
    fun `an open code expires after two minutes`() {
        val code = sessions.issueOpenCode().code

        clock.advance(Duration.ofMinutes(2))

        assertThat(sessions.redeem(code)).isNull()
    }

    @Test
    fun `a session expires after its lifetime`() {
        val session = sessions.redeem(sessions.issueOpenCode().code)

        clock.advance(sessions.sessionLifetime.minusSeconds(1))
        assertThat(sessions.isValid(session)).isTrue()
        clock.advance(Duration.ofSeconds(1))
        assertThat(sessions.isValid(session)).isFalse()
    }

    @Test
    fun `a missing or unknown session is not valid`() {
        assertThat(sessions.isValid(null)).isFalse()
        assertThat(sessions.isValid("")).isFalse()
        assertThat(sessions.isValid("unknown")).isFalse()
    }

    private class MovableClock : Clock() {
        private var now: Instant = Instant.parse("2026-12-01T00:00:00Z")

        fun advance(by: Duration) {
            now = now.plus(by)
        }

        override fun instant(): Instant = now

        override fun getZone() = ZoneOffset.UTC

        override fun withZone(zone: java.time.ZoneId?): Clock = this
    }
}
