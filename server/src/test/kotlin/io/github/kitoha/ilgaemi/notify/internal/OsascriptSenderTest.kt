package io.github.kitoha.ilgaemi.notify.internal

import io.github.kitoha.ilgaemi.notify.Notification
import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.nio.file.Path

class OsascriptSenderTest {

    private val notification = Notification("질문이 있어요 · alpha", "T10 \"따옴표\" 업무", "alpha", "T10")

    @Test
    fun `title and body are passed as arguments, never inside the script`() {
        val command = sender("/usr/bin/osascript").command(notification)

        assertThat(command.takeLast(2)).containsExactly(notification.body, notification.title)
        assertThat(command.dropLast(2)).noneMatch { it.contains("T10") }
    }

    @Test
    fun `a machine without osascript is left alone`() {
        assertThatCode { sender("/nonexistent/osascript").send(notification) }.doesNotThrowAnyException()
    }

    @Test
    fun `a failing osascript is reported to the caller`() {
        assertThatThrownBy { sender("/usr/bin/false").send(notification) }.hasMessageContaining("종료 코드")
    }

    private fun sender(osascript: String) = OsascriptSender(
        IlgaemiProperties(
            home = Path.of("/tmp"),
            db = Path.of("/tmp/unused.db"),
            userHome = Path.of("/tmp"),
            notifications = IlgaemiProperties.Notifications(osascript = osascript),
        ),
    )
}
