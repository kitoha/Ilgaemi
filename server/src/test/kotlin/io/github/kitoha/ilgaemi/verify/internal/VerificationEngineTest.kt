package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.git.internal.GitCli
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.Verification
import io.github.kitoha.ilgaemi.verify.VerificationFinished
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.VerificationRequest
import io.github.kitoha.ilgaemi.verify.VerificationStarted
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.jdbc.datasource.DataSourceTransactionManager
import org.sqlite.SQLiteConfig
import org.sqlite.SQLiteDataSource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.Collections
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class VerificationEngineTest {

    @TempDir
    lateinit var scratch: Path

    private lateinit var repository: Path
    private lateinit var runLog: Path
    private lateinit var jdbcClient: JdbcClient
    private lateinit var transactionManager: DataSourceTransactionManager
    private val events: MutableList<Any> = Collections.synchronizedList(mutableListOf())
    private val git = GitCli()
    private val runner = ProcessRunner()
    private val meterRegistry = SimpleMeterRegistry()

    @BeforeEach
    fun setUp() {
        repository = Files.createDirectory(scratch.resolve("repository")).toRealPath()
        runLog = scratch.resolve("runs.log")
        git.run(repository, listOf("init", "-q"))
        Files.writeString(repository.resolve(".gitignore"), "build/\n")
        Files.writeString(repository.resolve("a.txt"), "first\n")
        git.run(repository, listOf("add", "-A"))
        git.run(
            repository,
            listOf("-c", "user.name=ant", "-c", "user.email=ant@example.com", "-c", "commit.gpgsign=false", "commit", "-q", "-m", "init"),
        )

        val dataSource = SQLiteDataSource(SQLiteConfig().apply { setBusyTimeout(5000) }).apply {
            url = "jdbc:sqlite:${scratch.resolve("ilgaemi.db")}"
        }
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate()
        jdbcClient = JdbcClient.create(dataSource)
        transactionManager = DataSourceTransactionManager(dataSource)
    }

    private fun sh(script: String) = listOf("sh", "-c", script)

    private fun logRun(marker: String = "run") = "echo $marker >> '$runLog'"

    private fun runCount(marker: String = "run"): Int =
        if (Files.exists(runLog)) Files.readAllLines(runLog).count { it == marker } else 0

    private fun engine(
        fast: List<String> = sh(logRun()),
        full: List<String> = emptyList(),
        env: Map<String, String> = emptyMap(),
        processRunner: ProcessRunner = runner,
    ): VerificationEngine {
        val properties = IlgaemiProperties(
            home = scratch.resolve(".ilgaemi"),
            db = scratch.resolve("ilgaemi.db"),
            env = env,
            userHome = scratch,
            projects = listOf(
                IlgaemiProperties.Project(
                    name = PROJECT,
                    root = repository,
                    vault = repository.resolve("vault"),
                    verify = IlgaemiProperties.Verify(fast = fast, full = full),
                ),
            ),
        )
        return VerificationEngine(
            VerificationCommands(ActiveConfig(properties)),
            TreeHasher(git),
            processRunner,
            VerificationStore(jdbcClient, jdbcClient),
            transactionManager,
            { event -> events += event },
            Clock.systemUTC(),
            VerificationMetrics(meterRegistry),
            git,
        )
    }

    private fun request(
        kind: VerificationKind = VerificationKind.FAST,
        deadline: Instant = Instant.now().plusSeconds(30),
        repositoryPath: Path = repository,
        projectId: String = PROJECT,
        taskId: String? = "T32",
    ) = VerificationRequest(projectId, repositoryPath, kind, deadline, taskId = taskId, sessionId = "session-1")

    private fun storedRow(id: String): Map<String, Any?> =
        jdbcClient.sql("select * from verifications where id = :id").param("id", id).query().singleRow()

    private fun unfinishedRows(): Int =
        jdbcClient.sql("select count(*) from verifications where finished_at is null").query(Int::class.java).single()

    private fun rowCount(): Int = jdbcClient.sql("select count(*) from verifications").query(Int::class.java).single()

    @Test
    fun `a passing command is verified and stored under its cache key`() {
        val result = engine().verify(request())

        assertThat(result.grade).isEqualTo(Grade.VERIFIED)
        assertThat(result.exitCode).isZero()
        assertThat(result.reused).isFalse()
        assertThat(result.treeHash).isEqualTo(TreeHasher(git).hash(repository))
        val row = storedRow(result.id)
        assertThat(row["repo_path"]).isEqualTo(repository.toString())
        assertThat(row["tree_hash"]).isEqualTo(result.treeHash)
        assertThat(row["kind"]).isEqualTo("fast")
        assertThat(row["command_hash"]).isEqualTo(CommandHash.of(sh(logRun())))
        assertThat(row["grade"]).isEqualTo("verified")
        assertThat(row["exit_code"]).isEqualTo(0)
        assertThat(row["project_id"]).isEqualTo(PROJECT)
        assertThat(row["task_id"]).isEqualTo("T32")
        assertThat(row["session_id"]).isEqualTo("session-1")
        assertThat(row["finished_at"]).isNotNull()
        assertThat(result.id).hasSize(26)
    }

    @Test
    fun `started and finished events are published`() {
        val result = engine().verify(request())

        assertThat(events).hasSize(2)
        assertThat(events[0]).isEqualTo(VerificationStarted(result.id, PROJECT, "T32", "session-1", VerificationKind.FAST))
        assertThat(events[1]).isEqualTo(VerificationFinished(result, PROJECT, "T32", "session-1"))
    }

    @Test
    fun `a non-zero exit is a failure and keeps the output`() {
        val result = engine(fast = sh("echo compiling; echo broken test >&2; exit 2")).verify(request())

        assertThat(result.grade).isEqualTo(Grade.FAILED)
        assertThat(result.exitCode).isEqualTo(2)
        val outputTail = storedRow(result.id)["output_tail"] as String
        assertThat(outputTail).contains("compiling").contains("broken test")
    }

    @Test
    fun `a run past the deadline is insufficient evidence with a reason`() {
        val started = System.nanoTime()
        val result = engine(fast = listOf("sleep", "30")).verify(request(deadline = Instant.now().plusMillis(700)))

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(20))
        assertThat(result.grade).isEqualTo(Grade.INSUFFICIENT)
        assertThat(result.exitCode).isNull()
        assertThat(result.reason).contains("마감")
        assertThat(storedRow(result.id)["grade"]).isEqualTo("insufficient")
        assertThat(storedRow(result.id)["output_tail"] as String).contains("마감")
        assertThat(unfinishedRows()).isZero()
    }

    @Test
    fun `a command that cannot start is insufficient evidence with a reason`() {
        val result = engine(fast = listOf("/nonexistent/ilgaemi-command")).verify(request())

        assertThat(result.grade).isEqualTo(Grade.INSUFFICIENT)
        assertThat(result.reason).contains("실행하지 못함").contains("/nonexistent/ilgaemi-command")
        assertThat(storedRow(result.id)["output_tail"] as String).contains("실행하지 못함")
        assertThat(unfinishedRows()).isZero()
    }

    @Test
    fun `a missing repository folder is insufficient evidence with a reason`() {
        val result = engine().verify(request(repositoryPath = scratch.resolve("gone")))

        assertThat(result.grade).isEqualTo(Grade.INSUFFICIENT)
        assertThat(result.reason).contains("저장소").contains("gone")
        assertThat(storedRow(result.id)["grade"]).isEqualTo("insufficient")
        assertThat(runCount()).isZero()
    }

    @Test
    fun `a project without a command for the kind is insufficient evidence`() {
        val result = engine(full = emptyList()).verify(request(kind = VerificationKind.FULL))

        assertThat(result.grade).isEqualTo(Grade.INSUFFICIENT)
        assertThat(result.reason).contains("검증 명령")
        assertThat(runCount()).isZero()
    }

    @Test
    fun `an unknown project is insufficient evidence`() {
        val result = engine().verify(request(projectId = "elsewhere"))

        assertThat(result.grade).isEqualTo(Grade.INSUFFICIENT)
        assertThat(result.reason).contains("elsewhere")
        assertThat(runCount()).isZero()
    }

    @Test
    fun `a passing record for the same tree, kind and command is reused without running again`() {
        val engine = engine()
        val first = engine.verify(request())

        val second = engine.verify(request())

        assertThat(runCount()).isEqualTo(1)
        assertThat(second.reused).isTrue()
        assertThat(second.id).isEqualTo(first.id)
        assertThat(second.grade).isEqualTo(Grade.VERIFIED)
        assertThat(rowCount()).isEqualTo(1)
    }

    @Test
    fun `a passing record reused by another task is recorded for that task once`() {
        val engine = engine()
        val first = engine.verify(request(taskId = "T10"))
        events.clear()

        val reused = engine.verify(request(taskId = "T11"))
        val again = engine.verify(request(taskId = "T11"))

        assertThat(runCount()).isEqualTo(1)
        assertThat(reused.reused).isTrue()
        assertThat(reused.id).isNotEqualTo(first.id)
        val row = storedRow(reused.id)
        assertThat(row["task_id"]).isEqualTo("T11")
        assertThat(row["grade"]).isEqualTo("verified")
        assertThat(row["exit_code"]).isEqualTo(0)
        assertThat(row["tree_hash"]).isEqualTo(first.treeHash)
        assertThat(row["output_tail"] as String).contains(first.id)
        assertThat(events.filterIsInstance<VerificationFinished>().map { it.taskId }).containsExactly("T11")
        assertThat(again.id).isEqualTo(reused.id)
        assertThat(rowCount()).isEqualTo(2)
    }

    @Test
    fun `a folder inside the repository is verified at the repository root`() {
        val nested = Files.createDirectories(repository.resolve("server/src"))

        val result = engine(fast = sh("pwd >> '$runLog'")).verify(request(repositoryPath = nested))

        assertThat(result.grade).isEqualTo(Grade.VERIFIED)
        assertThat(Files.readAllLines(runLog)).containsExactly(repository.toString())
        assertThat(storedRow(result.id)["repo_path"]).isEqualTo(repository.toString())
    }

    @Test
    fun `approving a decrease makes that count the new baseline`() {
        val countFile = scratch.resolve("test-count")
        val engine = engine(fast = reportingTests(countFile))
        verifyWithTests(engine, countFile, 5, "v1\n")
        val decreased = verifyWithTests(engine, countFile, 3, "v2\n")
        assertThat(decreased.testCountDecreased).isTrue()

        val accepted = engine.acceptTestCountBaseline(PROJECT, "T32")

        assertThat(accepted).singleElement().satisfies({
            assertThat(it.grade).isEqualTo(Grade.VERIFIED)
            assertThat(it.testCount).isEqualTo(3)
            assertThat(storedRow(it.id)["output_tail"] as String).contains(decreased.id)
        })
        assertThat(verifyWithTests(engine, countFile, 3, "v3\n").grade).isEqualTo(Grade.VERIFIED)
        assertThat(verifyWithTests(engine, countFile, 2, "v4\n").grade).isEqualTo(Grade.INSUFFICIENT)
    }

    @Test
    fun `only a decrease is turned into a baseline`() {
        val countFile = scratch.resolve("test-count")
        val passing = engine(fast = reportingTests(countFile))
        verifyWithTests(passing, countFile, 5, "v1\n")
        assertThat(passing.acceptTestCountBaseline(PROJECT, "T32")).isEmpty()

        val failing = engine(fast = sh("exit 3"))
        failing.verify(request())
        val timedOut = engine(fast = sh("sleep 5"))
        Files.writeString(repository.resolve("a.txt"), "slow\n")
        timedOut.verify(request(deadline = Instant.now().plusMillis(300)))

        assertThat(failing.acceptTestCountBaseline(PROJECT, "T32")).isEmpty()
        assertThat(rowCount()).isEqualTo(3)
    }

    @Test
    fun `a changed tree, another kind or another command runs again`() {
        engine(full = sh(logRun("full"))).verify(request())
        Files.writeString(repository.resolve("a.txt"), "changed\n")
        engine(full = sh(logRun("full"))).verify(request())
        engine(full = sh(logRun("full"))).verify(request(kind = VerificationKind.FULL))
        engine(fast = sh(logRun() + "; true")).verify(request())

        assertThat(runCount()).isEqualTo(3)
        assertThat(runCount("full")).isEqualTo(1)
    }

    @Test
    fun `a failed record is not reused`() {
        val engine = engine(fast = sh(logRun() + "; exit 1"))

        engine.verify(request())
        val second = engine.verify(request())

        assertThat(runCount()).isEqualTo(2)
        assertThat(second.grade).isEqualTo(Grade.FAILED)
    }

    @Test
    fun `junit reports written by the run give the test count`() {
        val writeReports = "mkdir -p build/test-results/test && " +
            "echo '<testsuite tests=\"3\"/>' > build/test-results/test/TEST-a.xml && " +
            "echo '<testsuite tests=\"2\"/>' > build/test-results/test/TEST-b.xml"

        val result = engine(fast = sh(writeReports)).verify(request())

        assertThat(result.testCount).isEqualTo(5)
        assertThat(storedRow(result.id)["test_count"]).isEqualTo(5)
    }

    private fun reportingTests(countFile: Path) = sh(
        "mkdir -p build/test-results/test && " +
            "echo \"<testsuite tests=\\\"\$(cat '$countFile')\\\"/>\" > build/test-results/test/TEST-a.xml",
    )

    private fun verifyWithTests(
        engine: VerificationEngine,
        countFile: Path,
        tests: Int,
        content: String,
        taskId: String? = "T32",
    ): Verification {
        Files.writeString(countFile, tests.toString())
        Files.writeString(repository.resolve("a.txt"), content)
        return engine.verify(request(taskId = taskId))
    }

    @Test
    fun `a larger verified count from another task in the same folder is not this task's baseline`() {
        val countFile = scratch.resolve("test-count")
        val engine = engine(fast = reportingTests(countFile))
        assertThat(verifyWithTests(engine, countFile, 120, "task A adds tests\n", taskId = "T10").grade).isEqualTo(Grade.VERIFIED)

        val otherTask = verifyWithTests(engine, countFile, 100, "task B from main\n", taskId = "T11")
        val otherTaskAgain = verifyWithTests(engine, countFile, 100, "task B fixed\n", taskId = "T11")

        assertThat(otherTask.grade).isEqualTo(Grade.VERIFIED)
        assertThat(otherTaskAgain.grade).isEqualTo(Grade.VERIFIED)
        assertThat(verifyWithTests(engine, countFile, 90, "task B drops tests\n", taskId = "T11").grade)
            .isEqualTo(Grade.INSUFFICIENT)
    }

    @Test
    fun `verifications without a task are never compared`() {
        val countFile = scratch.resolve("test-count")
        val engine = engine(fast = reportingTests(countFile))
        verifyWithTests(engine, countFile, 5, "v1\n", taskId = null)

        assertThat(verifyWithTests(engine, countFile, 3, "v2\n", taskId = null).grade).isEqualTo(Grade.VERIFIED)
        assertThat(verifyWithTests(engine, countFile, 1, "v3\n").grade).isEqualTo(Grade.VERIFIED)
    }

    @Test
    fun `fewer tests than the last verified run is insufficient evidence`() {
        val countFile = scratch.resolve("test-count")
        val engine = engine(fast = reportingTests(countFile))
        assertThat(verifyWithTests(engine, countFile, 5, "v1\n").grade).isEqualTo(Grade.VERIFIED)

        val decreased = verifyWithTests(engine, countFile, 3, "v2\n")

        assertThat(decreased.grade).isEqualTo(Grade.INSUFFICIENT)
        assertThat(decreased.exitCode).isZero()
        assertThat(decreased.testCount).isEqualTo(3)
        assertThat(decreased.reason).contains("5").contains("3").contains("줄")
        assertThat(storedRow(decreased.id)["grade"]).isEqualTo("insufficient")
        assertThat(storedRow(decreased.id)["test_count"]).isEqualTo(3)
    }

    @Test
    fun `running again after a decrease still compares with the last verified count`() {
        val countFile = scratch.resolve("test-count")
        val engine = engine(fast = reportingTests(countFile))
        verifyWithTests(engine, countFile, 5, "v1\n")
        verifyWithTests(engine, countFile, 3, "v2\n")

        val again = verifyWithTests(engine, countFile, 3, "v3\n")

        assertThat(again.grade).isEqualTo(Grade.INSUFFICIENT)
    }

    @Test
    fun `the same or more tests stay verified`() {
        val countFile = scratch.resolve("test-count")
        val engine = engine(fast = reportingTests(countFile))
        verifyWithTests(engine, countFile, 5, "v1\n")

        assertThat(verifyWithTests(engine, countFile, 5, "v2\n").grade).isEqualTo(Grade.VERIFIED)
        assertThat(verifyWithTests(engine, countFile, 7, "v3\n").grade).isEqualTo(Grade.VERIFIED)
        assertThat(verifyWithTests(engine, countFile, 6, "v4\n").grade).isEqualTo(Grade.INSUFFICIENT)
    }

    @Test
    fun `an unknown count or another command is not compared`() {
        val countFile = scratch.resolve("test-count")
        verifyWithTests(engine(fast = reportingTests(countFile)), countFile, 5, "v1\n")

        Files.writeString(repository.resolve("a.txt"), "v2\n")
        val withoutReports = engine().verify(request())
        val otherCommand = verifyWithTests(engine(fast = reportingTests(countFile) + listOf("other")), countFile, 1, "v3\n")

        assertThat(withoutReports.grade).isEqualTo(Grade.VERIFIED)
        assertThat(otherCommand.grade).isEqualTo(Grade.VERIFIED)
    }

    @Test
    fun `without junit reports the test count is unknown`() {
        val result = engine().verify(request())

        assertThat(result.testCount).isNull()
        assertThat(storedRow(result.id)["test_count"]).isNull()
    }

    @Test
    fun `configured environment variables reach the command`() {
        val result = engine(fast = sh("echo probe=\$ILGAEMI_PROBE"), env = mapOf("ILGAEMI_PROBE" to "ant"))
            .verify(request())

        assertThat(storedRow(result.id)["output_tail"] as String).contains("probe=ant")
    }

    @Test
    fun `concurrent requests for the same key share one run`() {
        val engine = engine(fast = sh(logRun() + "; sleep 1"))
        val pool = Executors.newVirtualThreadPerTaskExecutor()

        val results = (1..5).map { CompletableFuture.supplyAsync({ engine.verify(request()) }, pool) }
            .map { it.get(30, TimeUnit.SECONDS) }

        assertThat(runCount()).isEqualTo(1)
        assertThat(results.map(Verification::id).toSet()).hasSize(1)
        assertThat(results).noneMatch(Verification::reused)
        assertThat(results).allSatisfy { assertThat(it.grade).isEqualTo(Grade.VERIFIED) }
        assertThat(rowCount()).isEqualTo(1)
    }

    @Test
    fun `different runs on the same repository never overlap`() {
        val busyMarker = scratch.resolve("busy")
        val exclusive = { marker: String -> sh("mkdir '$busyMarker' || exit 9; ${logRun(marker)}; sleep 1; rmdir '$busyMarker'") }
        val engine = engine(fast = exclusive("fast"), full = exclusive("full"))
        val pool = Executors.newVirtualThreadPerTaskExecutor()

        val fast = CompletableFuture.supplyAsync({ engine.verify(request()) }, pool)
        val full = CompletableFuture.supplyAsync({ engine.verify(request(kind = VerificationKind.FULL)) }, pool)

        assertThat(fast.get(30, TimeUnit.SECONDS).grade).isEqualTo(Grade.VERIFIED)
        assertThat(full.get(30, TimeUnit.SECONDS).grade).isEqualTo(Grade.VERIFIED)
        assertThat(runCount("fast") + runCount("full")).isEqualTo(2)
    }

    @Test
    fun `waiting for the repository lock past the deadline is insufficient evidence`() {
        val engine = engine(fast = sh(logRun("fast") + "; sleep 3"), full = sh(logRun("full")))
        val pool = Executors.newVirtualThreadPerTaskExecutor()
        val holder = CompletableFuture.supplyAsync({ engine.verify(request()) }, pool)
        waitUntil { runCount("fast") == 1 }

        val started = System.nanoTime()
        val blocked = engine.verify(request(kind = VerificationKind.FULL, deadline = Instant.now().plusMillis(500)))

        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(2))
        assertThat(blocked.grade).isEqualTo(Grade.INSUFFICIENT)
        assertThat(blocked.reason).contains("잠금")
        assertThat(runCount("full")).isZero()
        assertThat(holder.get(30, TimeUnit.SECONDS).grade).isEqualTo(Grade.VERIFIED)
    }

    @Test
    fun `waiting for a shared run past the deadline is insufficient evidence while the run goes on`() {
        val engine = engine(fast = sh(logRun() + "; sleep 3"))
        val pool = Executors.newVirtualThreadPerTaskExecutor()
        val leader = CompletableFuture.supplyAsync({ engine.verify(request()) }, pool)
        waitUntil { runCount() == 1 }

        val follower = engine.verify(request(deadline = Instant.now().plusMillis(500)))

        assertThat(follower.grade).isEqualTo(Grade.INSUFFICIENT)
        assertThat(follower.reason).contains("같은 검증").contains("마감")
        assertThat(storedRow(follower.id)["grade"]).isEqualTo("insufficient")
        assertThat(leader.get(30, TimeUnit.SECONDS).grade).isEqualTo(Grade.VERIFIED)
        assertThat(runCount()).isEqualTo(1)
    }

    @Test
    fun `a daemon shutdown during a run is insufficient evidence, not a failure`() {
        val stoppingRunner = ProcessRunner()
        val engine = engine(fast = listOf("sleep", "30"), processRunner = stoppingRunner)
        val running = CompletableFuture.supplyAsync { engine.verify(request()) }
        waitUntil { stoppingRunner.runningCount() == 1 }

        stoppingRunner.stopAll()

        val result = running.get(10, TimeUnit.SECONDS)
        assertThat(result.grade).isEqualTo(Grade.INSUFFICIENT)
        assertThat(result.reason).contains("종료")
    }

    @Test
    fun `verifications left unfinished by a previous daemon are closed as insufficient evidence`() {
        jdbcClient.sql(
            "insert into verifications (id, repo_path, tree_hash, kind, command_hash, grade, started_at) " +
                "values ('stale', '/repo', 'tree', 'fast', 'cmd', 'none', 1)",
        ).update()

        VerificationStore(jdbcClient, jdbcClient).closeUnfinished(Instant.ofEpochMilli(5000))

        val row = storedRow("stale")
        assertThat(row["grade"]).isEqualTo("insufficient")
        assertThat((row["finished_at"] as Number).toLong()).isEqualTo(5000L)
        assertThat(row["output_tail"] as String).contains("중단")
    }

    @Test
    fun `current grade follows the latest record for the current tree`() {
        val passing = engine()
        assertThat(passing.currentGrade(PROJECT, repository, VerificationKind.FAST)).isEqualTo(Grade.NONE)

        passing.verify(request())
        assertThat(passing.currentGrade(PROJECT, repository, VerificationKind.FAST)).isEqualTo(Grade.VERIFIED)

        Files.writeString(repository.resolve("a.txt"), "changed\n")
        assertThat(passing.currentGrade(PROJECT, repository, VerificationKind.FAST)).isEqualTo(Grade.NONE)

        val failing = engine(fast = sh("exit 1"))
        failing.verify(request())
        assertThat(failing.currentGrade(PROJECT, repository, VerificationKind.FAST)).isEqualTo(Grade.FAILED)
    }

    @Test
    fun `the stop hook deadline is an absolute 540 seconds after the hook arrived`() {
        val receivedAt = Instant.parse("2026-11-30T05:00:00Z")

        assertThat(VerificationRequest.stopHookDeadline(receivedAt)).isEqualTo(Instant.parse("2026-11-30T05:09:00Z"))
    }

    private fun waitUntil(condition: () -> Boolean) {
        val giveUpAt = System.nanoTime() + Duration.ofSeconds(10).toNanos()
        while (!condition()) {
            check(System.nanoTime() < giveUpAt) { "condition not met in time" }
            Thread.sleep(20)
        }
    }

    private companion object {
        const val PROJECT = "sample"
    }
}
