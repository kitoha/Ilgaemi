package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.git.GitEnvironment
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Component
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

data class ProcessResult(
    val exitCode: Int?,
    val timedOut: Boolean,
    val elapsed: Duration,
    val standardOutputTail: String,
    val standardErrorTail: String,
    val cancelled: Boolean = false,
)

@Component
class ProcessRunner internal constructor(
    private val clock: Clock,
    private val inheritedEnvironment: Map<String, String>,
) {

    @Autowired
    constructor(clock: Clock) : this(clock, System.getenv())

    constructor() : this(Clock.systemUTC())

    private val running = ConcurrentHashMap.newKeySet<Process>()

    @Volatile
    private var stopping = false

    fun run(
        command: List<String>,
        workingDirectory: Path,
        deadline: Instant,
        environment: Map<String, String> = emptyMap(),
    ): ProcessResult {
        check(!stopping) { "the daemon is shutting down" }
        val startedAt = clock.instant()
        val process = ProcessBuilder(command)
            .directory(workingDirectory.toRealPath().toFile())
            .apply {
                environment().clear()
                environment().putAll(inheritedEnvironment)
                GitEnvironment.clearRepositoryLocal(environment())
                environment().putAll(environment)
            }
            .start()
        running += process
        try {
            process.outputStream.close()
            val standardOutput = drainTail(process.inputStream)
            val standardError = drainTail(process.errorStream)

            val finished = waitUntil(process, deadline) || process.waitFor(0, TimeUnit.NANOSECONDS)
            val endedAt = clock.instant()
            if (!finished) terminateTree(process)

            return ProcessResult(
                exitCode = if (finished) process.exitValue() else null,
                timedOut = !finished,
                elapsed = Duration.between(startedAt, endedAt),
                standardOutputTail = collect(standardOutput, process.inputStream),
                standardErrorTail = collect(standardError, process.errorStream),
                cancelled = stopping,
            )
        } finally {
            running -= process
        }
    }

    fun runningCount(): Int = running.size

    @EventListener(ContextClosedEvent::class)
    fun stopAll() {
        stopping = true
        running.toList().forEach(::terminateTree)
    }

    private fun waitUntil(process: Process, deadline: Instant): Boolean {
        val remaining = Duration.between(clock.instant(), deadline)
        if (remaining.isNegative || remaining.isZero) return false
        return process.waitFor(remaining.toNanos(), TimeUnit.NANOSECONDS)
    }

    private fun terminateTree(process: Process) {
        val descendants = process.descendants().toList()
        descendants.forEach { it.destroyForcibly() }
        process.destroyForcibly()
        process.waitFor(KILL_WAIT_SECONDS, TimeUnit.SECONDS)
    }

    private fun drainTail(stream: InputStream): CompletableFuture<String> =
        CompletableFuture.supplyAsync({
            val tail = TailBuffer(TAIL_BYTES)
            val chunk = ByteArray(CHUNK_BYTES)
            while (true) {
                val read = try {
                    stream.read(chunk)
                } catch (_: java.io.IOException) {
                    -1
                }
                if (read < 0) break
                tail.append(chunk, read)
            }
            tail.text()
        }, Thread::startVirtualThread)

    private fun collect(tail: CompletableFuture<String>, stream: InputStream): String =
        try {
            tail.get(DRAIN_WAIT_SECONDS, TimeUnit.SECONDS)
        } catch (_: TimeoutException) {
            runCatching { stream.close() }
            runCatching { tail.get(DRAIN_WAIT_SECONDS, TimeUnit.SECONDS) }.getOrDefault("")
        }

    private class TailBuffer(private val capacity: Int) {
        private val bytes = ByteArray(capacity)
        private var size = 0
        private var next = 0

        fun append(chunk: ByteArray, length: Int) {
            for (index in maxOf(0, length - capacity) until length) {
                bytes[next] = chunk[index]
                next = (next + 1) % capacity
                if (size < capacity) size++
            }
        }

        fun text(): String {
            val out = ByteArrayOutputStream(size)
            val start = if (size < capacity) 0 else next
            out.write(bytes, start, size - start)
            out.write(bytes, 0, start)
            return String(out.toByteArray(), Charsets.UTF_8)
        }
    }

    private companion object {
        const val TAIL_BYTES = 64 * 1024
        const val CHUNK_BYTES = 8192
        const val KILL_WAIT_SECONDS = 5L
        const val DRAIN_WAIT_SECONDS = 2L
    }
}
