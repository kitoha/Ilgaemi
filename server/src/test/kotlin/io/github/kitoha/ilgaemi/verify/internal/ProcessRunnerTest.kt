package io.github.kitoha.ilgaemi.verify.internal

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.time.Instant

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
            val handle = ProcessHandle.of(pid)
            assertThat(handle.map { it.isAlive }.orElse(false)).describedAs("pid $pid").isFalse()
        }
    }
}
