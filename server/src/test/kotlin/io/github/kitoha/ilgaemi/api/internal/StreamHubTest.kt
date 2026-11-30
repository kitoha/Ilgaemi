package io.github.kitoha.ilgaemi.api.internal

import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.StaticListableBeanFactory
import org.springframework.boot.info.BuildProperties
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import tools.jackson.databind.ObjectMapper
import java.io.IOException
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

class StreamHubTest {

    private val hub = StreamHub(
        ObjectMapper(),
        StaticListableBeanFactory().getBeanProvider(BuildProperties::class.java),
        Duration.ofHours(1),
        MAX_QUEUED_EVENTS,
    )

    @AfterEach
    fun closeHub() {
        hub.completeAll()
    }

    @Test
    fun `a client whose send fails is completed so its request does not stay open`() {
        val emitter = FailingEmitter()

        hub.connect(emitter)

        await().atMost(Duration.ofSeconds(5)).untilAsserted {
            assertThat(emitter.completedWithError).isInstanceOf(IOException::class.java)
            assertThat(hub.connectedClients()).isZero()
        }
    }

    @Test
    fun `a client that stops taking events is dropped once its queue is full while others keep receiving`() {
        val stuck = StuckEmitter()
        val healthy = RecordingEmitter()
        hub.connect(stuck)
        hub.connect(healthy)
        await().atMost(Duration.ofSeconds(5)).until { stuck.sendsStarted.get() == 1 }

        val broadcasting = Thread.startVirtualThread {
            repeat(MAX_QUEUED_EVENTS + 2) { index ->
                hub.broadcast("session.updated", mapOf("sessionId" to "s-$index"))
                await().atMost(PROGRESS_TIMEOUT).until { healthy.sent.size == 1 + index + 1 }
            }
        }

        assertThat(broadcasting.join(PROGRESS_TIMEOUT)).isTrue()
        assertThat(hub.connectedClients()).isEqualTo(1)
        assertThat(healthy.sent).hasSize(1 + MAX_QUEUED_EVENTS + 2)

        stuck.release.countDown()
        await().atMost(Duration.ofSeconds(5)).untilAsserted {
            assertThat(stuck.completedWithError).isNotNull()
        }
        assertThat(stuck.sendsStarted.get()).isEqualTo(1)
    }

    private open class RecordingEmitter : SseEmitter(0L) {
        val sent = CopyOnWriteArrayList<Set<ResponseBodyEmitter.DataWithMediaType>>()

        @Volatile
        var completedWithError: Throwable? = null

        override fun send(items: Set<ResponseBodyEmitter.DataWithMediaType>) {
            sent += items
        }

        override fun completeWithError(ex: Throwable) {
            completedWithError = ex
        }
    }

    private class FailingEmitter : RecordingEmitter() {
        override fun send(items: Set<ResponseBodyEmitter.DataWithMediaType>) {
            throw IOException("Broken pipe")
        }
    }

    private class StuckEmitter : RecordingEmitter() {
        val sendsStarted = AtomicInteger()
        val release = CountDownLatch(1)

        override fun send(items: Set<ResponseBodyEmitter.DataWithMediaType>) {
            sendsStarted.incrementAndGet()
            release.await()
        }
    }

    private companion object {
        const val MAX_QUEUED_EVENTS = 8
        val PROGRESS_TIMEOUT: Duration = Duration.ofSeconds(30)
    }
}
