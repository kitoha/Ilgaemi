package io.github.kitoha.ilgaemi.verify.internal

import io.github.kitoha.ilgaemi.git.internal.GitCli
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.shared.config.IlgaemiProperties
import io.github.kitoha.ilgaemi.verify.Grade
import io.github.kitoha.ilgaemi.verify.Verification
import io.github.kitoha.ilgaemi.verify.VerificationKind
import io.github.kitoha.ilgaemi.verify.VerificationRequest
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.flywaydb.core.Flyway
import org.junit.jupiter.api.AfterEach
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
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class VerificationConcurrencyTest {

    @TempDir
    lateinit var scratch: Path

    private lateinit var runLog: Path
    private lateinit var jdbcClient: JdbcClient
    private lateinit var transactionManager: DataSourceTransactionManager
    private val git = GitCli()
    private val meterRegistry = SimpleMeterRegistry()
    private val pool: ExecutorService = Executors.newVirtualThreadPerTaskExecutor()

    @BeforeEach
    fun setUp() {
        runLog = scratch.resolve("runs.log")
        val dataSource = SQLiteDataSource(SQLiteConfig().apply { setBusyTimeout(5000) }).apply {
            url = "jdbc:sqlite:${scratch.resolve("ilgaemi.db")}"
        }
        Flyway.configure().dataSource(dataSource).locations("classpath:db/migration").load().migrate()
        jdbcClient = JdbcClient.create(dataSource)
        transactionManager = DataSourceTransactionManager(dataSource)
    }

    @AfterEach
    fun stopPool() {
        pool.shutdownNow()
    }

    private fun repository(name: String): Path {
        val repository = Files.createDirectory(scratch.resolve(name)).toRealPath()
        git.run(repository, listOf("init", "-q"))
        Files.writeString(repository.resolve("a.txt"), "$name\n")
        return repository
    }

    private fun engine(repositories: List<Path>, command: List<String>): VerificationEngine {
        val properties = IlgaemiProperties(
            home = scratch.resolve(".ilgaemi"),
            db = scratch.resolve("ilgaemi.db"),
            userHome = scratch,
            projects = repositories.map { repository ->
                IlgaemiProperties.Project(
                    name = repository.fileName.toString(),
                    root = repository,
                    vault = repository.resolve("vault"),
                    verify = IlgaemiProperties.Verify(fast = command),
                )
            },
        )
        return VerificationEngine(
            VerificationCommands(ActiveConfig(properties)),
            TreeHasher(git),
            ProcessRunner(),
            VerificationStore(jdbcClient, jdbcClient),
            transactionManager,
            {},
            Clock.systemUTC(),
            VerificationMetrics(meterRegistry),
            git,
        )
    }

    private fun loggedSleep(seconds: Int) = listOf("sh", "-c", "pwd >> '$runLog'; sleep $seconds")

    private fun runs(): List<String> = if (Files.exists(runLog)) Files.readAllLines(runLog) else emptyList()

    private fun request(repository: Path, deadline: Instant = Instant.now().plusSeconds(60)) =
        VerificationRequest(repository.fileName.toString(), repository, VerificationKind.FAST, deadline)

    private fun startTogether(requests: List<VerificationRequest>, engine: VerificationEngine): List<CompletableFuture<Verification>> {
        val gate = CountDownLatch(1)
        val futures = requests.map { request ->
            CompletableFuture.supplyAsync({
                gate.await()
                engine.verify(request)
            }, pool)
        }
        gate.countDown()
        return futures
    }

    private fun cacheCount(result: CacheResult): Double =
        meterRegistry.get(VerificationMetrics.CACHE_METRIC).tag("result", result.tag).counter().count()

    @Test
    fun `fifty requests for the same key run the command once`() {
        val repository = repository("solo")
        val engine = engine(listOf(repository), loggedSleep(1))

        val results = startTogether(List(REQUESTS) { request(repository) }, engine).map { it.get(60, TimeUnit.SECONDS) }

        assertThat(runs()).hasSize(1)
        assertThat(results).allSatisfy { assertThat(it.grade).isEqualTo(Grade.VERIFIED) }
        assertThat(results.map(Verification::id).toSet()).hasSize(1)
        assertThat(jdbcClient.sql("select count(*) from verifications").query(Int::class.java).single()).isEqualTo(1)
        assertThat(cacheCount(CacheResult.MISS)).isEqualTo(1.0)
        assertThat(cacheCount(CacheResult.SHARED) + cacheCount(CacheResult.HIT)).isEqualTo(REQUESTS - 1.0)
    }

    @Test
    fun `different repositories run side by side, each once`() {
        val repositories = (1..4).map { repository("repo$it") }
        val engine = engine(repositories, loggedSleep(2))
        val requests = repositories.flatMap { repository -> List(10) { request(repository) } }

        val started = System.nanoTime()
        val results = startTogether(requests, engine).map { it.get(60, TimeUnit.SECONDS) }
        val wallTime = Duration.ofNanos(System.nanoTime() - started)

        assertThat(runs()).containsExactlyInAnyOrderElementsOf(repositories.map(Path::toString))
        assertThat(results).allSatisfy { assertThat(it.grade).isEqualTo(Grade.VERIFIED) }
        assertThat(wallTime).isLessThan(Duration.ofSeconds(6))
    }

    @Test
    fun `requests whose deadline passes while a run is going give up as insufficient evidence`() {
        val repository = repository("slow")
        val engine = engine(listOf(repository), loggedSleep(3))
        val leader = CompletableFuture.supplyAsync({ engine.verify(request(repository)) }, pool)
        while (runs().isEmpty()) Thread.sleep(20)

        val started = System.nanoTime()
        val shortDeadline = Instant.now().plusMillis(500)
        val followers = startTogether(List(20) { request(repository, shortDeadline) }, engine).map { it.get(10, TimeUnit.SECONDS) }
        val waited = Duration.ofNanos(System.nanoTime() - started)

        assertThat(followers).allSatisfy { assertThat(it.grade).isEqualTo(Grade.INSUFFICIENT) }
        assertThat(waited).isLessThan(Duration.ofSeconds(2))
        assertThat(leader.get(30, TimeUnit.SECONDS).grade).isEqualTo(Grade.VERIFIED)
        assertThat(runs()).hasSize(1)
    }

    @Test
    fun `durations are timed with percentiles and the cache hit ratio is collected`() {
        val repository = repository("metrics")
        val engine = engine(listOf(repository), listOf("true"))

        repeat(4) { engine.verify(request(repository)) }

        val timer = meterRegistry.get(VerificationMetrics.DURATION_METRIC).tag("kind", "fast").timer()
        assertThat(timer.count()).isEqualTo(4)
        val percentiles = timer.takeSnapshot().percentileValues().map { it.percentile() }
        assertThat(percentiles).containsExactly(0.5, 0.95, 0.99)
        assertThat(cacheCount(CacheResult.MISS)).isEqualTo(1.0)
        assertThat(cacheCount(CacheResult.HIT)).isEqualTo(3.0)
        assertThat(meterRegistry.get(VerificationMetrics.HIT_RATIO_METRIC).gauge().value()).isEqualTo(0.75)
    }

    private companion object {
        const val REQUESTS = 50
    }
}
