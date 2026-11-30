package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.DirectorLogin
import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import io.github.kitoha.ilgaemi.IlgaemiApplication
import io.github.kitoha.ilgaemi.api.internal.StreamHub
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.boot.builder.SpringApplicationBuilder
import org.springframework.boot.web.server.context.WebServerApplicationContext
import org.springframework.context.ConfigurableApplicationContext
import tools.jackson.databind.ObjectMapper
import java.io.InputStream
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.LockSupport
import java.util.stream.Stream
import kotlin.concurrent.thread

class StreamTest {

    @TempDir
    lateinit var userHome: Path

    private val objectMapper = ObjectMapper()

    @Test
    fun `a new connection receives hello with the build id and an event id`() {
        startDaemon().use { context ->
            openStream(context).use { stream ->
                val response = stream.response
                val hello = stream.next()

                assertThat(response.statusCode()).isEqualTo(200)
                assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying {
                    assertThat(it).startsWith("text/event-stream")
                }
                assertThat(hello.name).isEqualTo("hello")
                assertThat(hello.id).isNotBlank()
                assertThat(objectMapper.readTree(hello.data).get("buildId").stringValue()).isNotBlank()
            }
        }
    }

    @Test
    fun `emitters never time out`() {
        startDaemon().use { context ->
            val emitter = context.getBean(StreamHub::class.java).connect()

            assertThat(emitter.timeout).isZero()
        }
    }

    @Test
    fun `the stream is pinged every 15 seconds by default`() {
        startDaemon().use { context ->
            assertThat(context.getBean(StreamHub::class.java).pingInterval).isEqualTo(Duration.ofSeconds(15))
        }
    }

    @Test
    fun `the stream is pinged on the configured interval`() {
        startDaemon("--ilgaemi.stream.ping-interval=100ms").use { context ->
            openStream(context).use { stream ->
                stream.next()

                val pings = List(2) { stream.next() }

                assertThat(pings).allSatisfy { ping ->
                    assertThat(ping.name).isEqualTo("ping")
                    assertThat(ping.data).isNotEmpty()
                }
            }
        }
    }

    @Test
    fun `broadcast events reach every client with increasing ids`() {
        startDaemon().use { context ->
            val hub = context.getBean(StreamHub::class.java)
            openStream(context).use { first ->
                openStream(context).use { second ->
                    first.next()
                    second.next()

                    hub.broadcast("session.updated", mapOf("sessionId" to "s-1"))
                    hub.broadcast("session.updated", mapOf("sessionId" to "s-2"))

                    listOf(first, second).forEach { stream ->
                        val events = List(2) { stream.next() }
                        assertThat(events.map { it.name }).containsOnly("session.updated")
                        assertThat(events.map { objectMapper.readTree(it.data).get("sessionId").stringValue() })
                            .containsExactly("s-1", "s-2")
                        assertThat(events[1].id.toLong()).isGreaterThan(events[0].id.toLong())
                    }
                }
            }
        }
    }

    @Test
    fun `one broadcast carries one id to every client`() {
        startDaemon().use { context ->
            val hub = context.getBean(StreamHub::class.java)
            openStream(context).use { first ->
                openStream(context).use { second ->
                    first.next()
                    second.next()

                    hub.broadcast("session.updated", mapOf("sessionId" to "s-1"))

                    assertThat(first.next().id).isEqualTo(second.next().id)
                }
            }
        }
    }

    @Test
    fun `concurrent broadcasts reach every client in id order`() {
        startDaemon().use { context ->
            val hub = context.getBean(StreamHub::class.java)
            openStream(context).use { first ->
                openStream(context).use { second ->
                    first.next()
                    second.next()

                    val senders = List(BROADCAST_THREADS) { sender ->
                        thread {
                            repeat(BROADCASTS_PER_THREAD) { index ->
                                hub.broadcast("session.updated", mapOf("sessionId" to "s-$sender-$index"))
                            }
                        }
                    }
                    senders.forEach { it.join() }

                    val total = BROADCAST_THREADS * BROADCASTS_PER_THREAD
                    val firstIds = List(total) { first.next().id.toLong() }
                    val secondIds = List(total) { second.next().id.toLong() }
                    assertThat(firstIds).isSorted().doesNotHaveDuplicates()
                    assertThat(secondIds).isEqualTo(firstIds)
                }
            }
        }
    }

    @Test
    fun `hello always comes first even while events are being broadcast`() {
        startDaemon("--ilgaemi.stream.max-queued-events=$UNBOUNDED_FOR_FLOOD").use { context ->
            val hub = context.getBean(StreamHub::class.java)
            val broadcasting = AtomicBoolean(true)
            val broadcaster = thread {
                var index = 0
                while (broadcasting.get()) {
                    hub.broadcast("session.updated", mapOf("sessionId" to "s-${index++}"))
                    LockSupport.parkNanos(BROADCAST_PAUSE_NANOS)
                }
            }
            try {
                repeat(CONNECTIONS_WHILE_BROADCASTING) {
                    openStream(context).use { stream ->
                        val first = stream.next()
                        val second = stream.next()

                        assertThat(first.name).isEqualTo("hello")
                        assertThat(second.id.toLong()).isGreaterThan(first.id.toLong())
                    }
                }
            } finally {
                broadcasting.set(false)
                broadcaster.join()
            }
        }
    }

    @Test
    fun `a client that goes away is removed`() {
        startDaemon("--ilgaemi.stream.ping-interval=50ms").use { context ->
            val hub = context.getBean(StreamHub::class.java)
            val port = (context as WebServerApplicationContext).webServer!!.port

            Socket("127.0.0.1", port).use { socket ->
                socket.getOutputStream().write(
                    "GET /api/stream HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nCookie: ${DirectorLogin.cookie(port, userHome.resolve(".ilgaemi"))}\r\nAccept: text/event-stream\r\n\r\n"
                        .toByteArray(StandardCharsets.US_ASCII),
                )
                socket.getOutputStream().flush()
                readUntil(socket.getInputStream(), "event:hello")
                assertThat(hub.connectedClients()).isEqualTo(1)
            }

            await().atMost(Duration.ofSeconds(5)).untilAsserted {
                assertThat(hub.connectedClients()).isZero()
            }
        }
    }

    @Test
    fun `a stream whose send failed does not hold up shutdown`() {
        val context = startDaemon("--ilgaemi.stream.ping-interval=1h")
        val hub = context.getBean(StreamHub::class.java)
        val port = (context as WebServerApplicationContext).webServer!!.port
        Socket("127.0.0.1", port).use { socket ->
            socket.getOutputStream().write(
                "GET /api/stream HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nCookie: ${DirectorLogin.cookie(port, userHome.resolve(".ilgaemi"))}\r\nAccept: text/event-stream\r\n\r\n"
                    .toByteArray(StandardCharsets.US_ASCII),
            )
            socket.getOutputStream().flush()
            readUntil(socket.getInputStream(), "event:hello")
            socket.setSoLinger(true, 0)
        }

        await().atMost(Duration.ofSeconds(5)).untilAsserted {
            hub.broadcast("session.updated", mapOf("sessionId" to "x".repeat(LARGE_EVENT_CHARS)))
            assertThat(hub.connectedClients()).isZero()
        }
        val started = System.nanoTime()
        context.close()

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5))
    }

    @Test
    fun `shutting down completes open streams`() {
        val context = startDaemon()
        openStream(context).use { stream ->
            stream.next()

            val closing = thread { context.close() }

            assertThat(stream.awaitEnd(Duration.ofSeconds(5))).isTrue()
            closing.join(Duration.ofSeconds(5))
            assertThat(closing.isAlive).isFalse()
        }
    }

    private fun startDaemon(vararg extraArgs: String): ConfigurableApplicationContext =
        SpringApplicationBuilder(IlgaemiApplication::class.java)
            .run("--user.home=$userHome", "--ilgaemi.port=0", *extraArgs)

    private fun openStream(context: ConfigurableApplicationContext): SseStream {
        val port = (context as WebServerApplicationContext).webServer!!.port
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/stream"))
            .asDirector(port, userHome.resolve(".ilgaemi"))
            .header("Accept", "text/event-stream")
            .GET()
            .build()
        val client = HttpClient.newHttpClient()
        val response = client
            .sendAsync(request, HttpResponse.BodyHandlers.ofLines())
            .get(5, TimeUnit.SECONDS)
        return SseStream(client, response)
    }

    private fun readUntil(input: InputStream, marker: String) {
        val seen = StringBuilder()
        val buffer = ByteArray(1024)
        while (!seen.contains(marker)) {
            val read = input.read(buffer)
            check(read >= 0) { "stream ended before $marker: $seen" }
            seen.append(String(buffer, 0, read, StandardCharsets.UTF_8))
        }
    }

    private companion object {
        const val BROADCAST_THREADS = 4
        const val BROADCASTS_PER_THREAD = 50
        const val CONNECTIONS_WHILE_BROADCASTING = 20
        const val BROADCAST_PAUSE_NANOS = 20_000L
        const val LARGE_EVENT_CHARS = 64 * 1024
        const val UNBOUNDED_FOR_FLOOD = Int.MAX_VALUE
    }

    data class SseFrame(val id: String, val name: String, val data: String)

    class SseStream(private val client: HttpClient, val response: HttpResponse<Stream<String>>) : AutoCloseable {

        private val frames = LinkedBlockingQueue<Result<SseFrame?>>()

        private val reader = thread(isDaemon = true) {
            var id = ""
            var name = "message"
            val data = mutableListOf<String>()
            try {
                response.body().forEach { line ->
                    when {
                        line.isEmpty() -> {
                            if (data.isNotEmpty() || name != "message") frames.put(Result.success(SseFrame(id, name, data.joinToString("\n"))))
                            id = ""
                            name = "message"
                            data.clear()
                        }
                        line.startsWith("id:") -> id = line.removePrefix("id:").trim()
                        line.startsWith("event:") -> name = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> data += line.removePrefix("data:").removePrefix(" ")
                    }
                }
                frames.put(Result.success(null))
            } catch (failure: Exception) {
                frames.put(Result.failure(failure))
            }
        }

        fun next(): SseFrame {
            val frame = checkNotNull(frames.poll(5, TimeUnit.SECONDS)) { "no event within 5 seconds" }
            return checkNotNull(frame.getOrThrow()) { "stream ended" }
        }

        fun awaitEnd(timeout: Duration): Boolean {
            val deadline = System.nanoTime() + timeout.toNanos()
            while (System.nanoTime() < deadline) {
                val frame = frames.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) ?: return false
                if (frame.isFailure || frame.getOrNull() == null) return true
            }
            return false
        }

        override fun close() {
            response.body().close()
            client.shutdownNow()
            reader.interrupt()
        }
    }
}
