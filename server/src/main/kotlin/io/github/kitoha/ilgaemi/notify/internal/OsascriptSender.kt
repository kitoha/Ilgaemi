package io.github.kitoha.ilgaemi.notify.internal

import io.github.kitoha.ilgaemi.notify.Notification
import io.github.kitoha.ilgaemi.notify.NotificationSender
import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import org.springframework.stereotype.Component
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit

@Component
class OsascriptSender(properties: IlgaemiProperties) : NotificationSender {

    private val osascript: Path = Path.of(properties.notifications.osascript)

    override fun send(notification: Notification) {
        if (!Files.isExecutable(osascript)) return
        val process = ProcessBuilder(command(notification))
            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        if (!process.waitFor(TIMEOUT.toMillis(), TimeUnit.MILLISECONDS)) {
            process.destroyForcibly()
            error("$osascript 가 ${TIMEOUT.toSeconds()}초 안에 끝나지 않았어요")
        }
        check(process.exitValue() == 0) { "$osascript 가 종료 코드 ${process.exitValue()}로 끝났어요" }
    }

    fun command(notification: Notification): List<String> = listOf(
        osascript.toString(),
        "-e", "on run argv",
        "-e", "display notification (item 1 of argv) with title (item 2 of argv)",
        "-e", "end run",
        notification.body,
        notification.title,
    )

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(10)
    }
}
