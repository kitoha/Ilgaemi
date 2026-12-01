package io.github.kitoha.ilgaemi.verify.internal

import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class ProcessRunnerTest {

    @TempDir
    lateinit var directory: Path

    private val runner = ProcessRunner()

    private fun inSeconds(seconds: Long) = Instant.now().plusSeconds(seconds)

    @Test
    fun `runs the argv without shell interpretation`() {
        val result = runner.run(listOf("echo", "\$HOME; echo injected | cat *"), directory, inSeconds(10))

        assertThat(result.exitCode).isZero()
        assertThat(result.timedOut).isFalse()
        assertThat(result.standardOutputTail.trim()).isEqualTo("\$HOME; echo injected | cat *")
    }

    @Test
    fun `reports a non-zero exit code and stderr`() {
        val result = runner.run(listOf("sh", "-c", "echo oops >&2; exit 3"), directory, inSeconds(10))

        assertThat(result.exitCode).isEqualTo(3)
        assertThat(result.standardErrorTail.trim()).isEqualTo("oops")
    }

    @Test
    fun `runs in the given working directory`() {
        val result = runner.run(listOf("pwd"), directory, inSeconds(10))

        assertThat(result.standardOutputTail.trim()).isEqualTo(directory.toRealPath().toString())
    }

    @Test
    fun `passes only the configured environment additions`() {
        val result = runner.run(
            listOf("sh", "-c", "echo \$ILGAEMI_PROBE"),
            directory,
            inSeconds(10),
            environment = mapOf("ILGAEMI_PROBE" to "ant"),
        )

        assertThat(result.standardOutputTail.trim()).isEqualTo("ant")
    }

    @Test
    fun `keeps only the last 64KB of output`() {
        val result = runner.run(
            listOf("sh", "-c", "head -c 200000 /dev/zero | tr '\\0' 'a'; printf END"),
            directory,
            inSeconds(20),
        )

        assertThat(result.exitCode).isZero()
        assertThat(result.standardOutputTail.toByteArray()).hasSize(64 * 1024)
        assertThat(result.standardOutputTail).endsWith("aaaEND")
    }

    @Test
    fun `does not deadlock when both streams fill up`() {
        val result = runner.run(
            listOf("sh", "-c", "head -c 300000 /dev/zero >&2; head -c 300000 /dev/zero"),
            directory,
            inSeconds(20),
        )

        assertThat(result.exitCode).isZero()
    }

    @Test
    fun `stops the process at the deadline`() {
        val started = System.nanoTime()
        val result = runner.run(listOf("sleep", "60"), directory, Instant.now().plusMillis(500))
        val elapsed = Duration.ofNanos(System.nanoTime() - started)

        assertThat(result.timedOut).isTrue()
        assertThat(result.exitCode).isNull()
        assertThat(elapsed).isLessThan(Duration.ofSeconds(10))
    }

    @Test
    fun `an already passed deadline kills the process right away`() {
        val result = runner.run(listOf("sleep", "60"), directory, Instant.now().minusSeconds(1))

        assertThat(result.timedOut).isTrue()
    }

    @Test
    fun `no child or grandchild survives the deadline`() {
        val pidFile = directory.resolve("pids")
        val script = "sh -c 'sleep 300 & echo \$! >> $pidFile; wait' & echo \$! >> $pidFile; sleep 300 & echo \$! >> $pidFile; wait"

        val result = runner.run(listOf("sh", "-c", script), directory, Instant.now().plusSeconds(2))

        assertThat(result.timedOut).isTrue()
        val pids = Files.readAllLines(pidFile).map { it.trim().toLong() }
        assertThat(pids).hasSize(3)
        pids.forEach { pid ->
            await().atMost(Duration.ofSeconds(10)).untilAsserted {
                assertThat(ProcessHandle.of(pid).map { it.isAlive }.orElse(false)).describedAs("pid $pid").isFalse()
            }
        }
    }

    @Test
    fun `a process that ends right at the deadline reports its exit code instead of a timeout`() {
        val deadline = Instant.now().plusSeconds(30)
        val clockThatReachesTheDeadlineLate = object : Clock() {
            private val calls = AtomicInteger()
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId): Clock = this
            override fun instant(): Instant =
                if (calls.incrementAndGet() == 1) {
                    Instant.now()
                } else {
                    Thread.sleep(500)
                    deadline.plusMillis(1)
                }
        }
        val lateRunner = ProcessRunner(clockThatReachesTheDeadlineLate)

        val result = lateRunner.run(listOf("sh", "-c", "exit 4"), directory, deadline)

        assertThat(result.timedOut).isFalse()
        assertThat(result.exitCode).isEqualTo(4)
    }

    @Test
    fun `elapsed time leaves out waiting for output held open by a leftover child`() {
        val started = System.nanoTime()
        val result = runner.run(listOf("sh", "-c", "sleep 3 & echo started"), directory, inSeconds(20))
        val wallTime = Duration.ofNanos(System.nanoTime() - started)

        assertThat(result.exitCode).isZero()
        assertThat(wallTime).isGreaterThanOrEqualTo(Duration.ofMillis(1500))
        assertThat(result.elapsed).isLessThan(Duration.ofMillis(1000))
    }

    @Test
    fun `elapsed time of a timed out run ends at the deadline`() {
        val result = runner.run(listOf("sleep", "60"), directory, Instant.now().plusMillis(500))

        assertThat(result.timedOut).isTrue()
        assertThat(result.elapsed).isLessThan(Duration.ofMillis(1500))
    }

    @Test
    fun `a missing command throws so the caller can record why`() {
        assertThatThrownBy { runner.run(listOf("/nonexistent/ilgaemi-probe"), directory, inSeconds(10)) }
            .isInstanceOf(java.io.IOException::class.java)
    }

    @Test
    fun `a missing working directory throws so the caller can record why`() {
        assertThatThrownBy { runner.run(listOf("true"), directory.resolve("gone"), inSeconds(10)) }
            .isInstanceOf(java.io.IOException::class.java)
    }

    @Test
    fun `repository variables inherited by the daemon are not passed to the command`() {
        val inheritingRunner = ProcessRunner(
            Clock.systemUTC(),
            System.getenv() + mapOf("GIT_DIR" to "/elsewhere/.git", "GIT_WORK_TREE" to "/elsewhere"),
        )

        val result = inheritingRunner.run(
            listOf("sh", "-c", "echo \"[\${GIT_DIR:-}][\${GIT_WORK_TREE:-}][\$ILGAEMI_PROBE]\""),
            directory,
            inSeconds(10),
            environment = mapOf("ILGAEMI_PROBE" to "ant"),
        )

        assertThat(result.standardOutputTail.trim()).isEqualTo("[][][ant]")
    }

    @Test
    fun `stopping all runs ends a running tree and marks the run as cancelled`() {
        val running = CompletableFuture.supplyAsync { runner.run(listOf("sleep", "60"), directory, inSeconds(60)) }
        waitUntil { runner.runningCount() == 1 }

        runner.stopAll()

        val result = running.get(10, TimeUnit.SECONDS)
        assertThat(result.cancelled).isTrue()
        assertThat(result.timedOut).isFalse()
        assertThatThrownBy { runner.run(listOf("true"), directory, inSeconds(10)) }
            .isInstanceOf(IllegalStateException::class.java)
    }

    private fun waitUntil(condition: () -> Boolean) {
        val giveUpAt = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        while (!condition()) {
            check(System.nanoTime() < giveUpAt) { "condition not met in time" }
            Thread.sleep(20)
        }
    }
}
