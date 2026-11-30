package io.github.kitoha.ilgaemi.api.internal

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.info.BuildProperties
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import org.springframework.web.servlet.mvc.method.annotation.ResponseBodyEmitter
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import tools.jackson.databind.ObjectMapper
import java.io.IOException
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

@Component
class StreamHub(
    private val objectMapper: ObjectMapper,
    buildProperties: ObjectProvider<BuildProperties>,
    @Value("\${ilgaemi.stream.ping-interval:15s}") val pingInterval: Duration,
) {

    private val buildId: String = buildProperties.ifAvailable?.get(BUILD_ID_KEY)?.takeIf(String::isNotBlank) ?: DEV_BUILD_ID
    private val clients = ConcurrentHashMap.newKeySet<Client>()
    private val eventIds = AtomicLong()
    private val numbering = ReentrantLock(true)
    private val pinger: ScheduledExecutorService =
        Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("sse-ping").factory())

    init {
        val periodMillis = pingInterval.toMillis()
        pinger.scheduleAtFixedRate(::pingAll, periodMillis, periodMillis, TimeUnit.MILLISECONDS)
    }

    fun connect(): SseEmitter {
        val client = Client(SseEmitter(NO_TIMEOUT))
        client.emitter.onCompletion { remove(client) }
        client.emitter.onTimeout { remove(client) }
        client.emitter.onError { remove(client) }
        val hello = serialize(HELLO, mapOf(BUILD_ID_KEY to buildId))
        numbering.withLock {
            client.send(numbered(hello))
            clients += client
        }
        return client.emitter
    }

    fun broadcast(name: String, data: Any) {
        val event = serialize(name, data)
        numbering.withLock {
            val numberedEvent = numbered(event)
            clients.forEach { client -> client.send(numberedEvent) }
        }
    }

    fun connectedClients(): Int = clients.size

    @EventListener(ContextClosedEvent::class)
    fun completeAll() {
        pinger.shutdownNow()
        clients.toList().forEach { client ->
            remove(client)
            runCatching { client.emitter.complete() }
        }
    }

    private fun pingAll() {
        val ping = SseEmitter.event().name(PING).data(PING_DATA).build()
        clients.forEach { client -> client.send(ping) }
    }

    private fun serialize(name: String, data: Any): Pair<String, String> = name to objectMapper.writeValueAsString(data)

    private fun numbered(event: Pair<String, String>): Set<ResponseBodyEmitter.DataWithMediaType> =
        SseEmitter.event()
            .id(eventIds.incrementAndGet().toString())
            .name(event.first)
            .data(event.second)
            .build()

    private fun remove(client: Client) {
        if (clients.remove(client)) client.sender.shutdown()
    }

    private inner class Client(val emitter: SseEmitter) {

        val sender: ExecutorService = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("sse-send").factory())

        fun send(event: Set<ResponseBodyEmitter.DataWithMediaType>) {
            try {
                sender.execute {
                    try {
                        emitter.send(event)
                    } catch (gone: IOException) {
                        log.debug("sse client went away: {}", gone.message)
                        remove(this)
                    } catch (closed: IllegalStateException) {
                        remove(this)
                    }
                }
            } catch (alreadyRemoved: RejectedExecutionException) {
                log.trace("sse client already removed")
            }
        }
    }

    private companion object {
        const val NO_TIMEOUT = 0L
        const val HELLO = "hello"
        const val PING = "ping"
        const val PING_DATA = "{}"
        const val BUILD_ID_KEY = "buildId"
        const val DEV_BUILD_ID = "dev"
        val log = LoggerFactory.getLogger(StreamHub::class.java)
    }
}
