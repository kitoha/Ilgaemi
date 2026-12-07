package io.github.kitoha.ilgaemi.report

import io.github.kitoha.ilgaemi.DirectorLogin
import io.github.kitoha.ilgaemi.TaskFixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.path.deleteRecursively
import kotlin.io.path.name

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(DirectionCheckApiTest.AdjustableClock::class)
class DirectionCheckApiTest {

    @TestConfiguration(proxyBeanMethods = false)
    class AdjustableClock {
        @Bean
        @Primary
        fun testClock(): Clock = object : Clock() {
            override fun instant(): Instant = now.get()
            override fun getZone(): ZoneId = ZoneOffset.UTC
            override fun withZone(zone: ZoneId): Clock = this
        }
    }

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    private val cookie: String by lazy { DirectorLogin.cookie(port, ilgaemiHome) }

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun reset() {
        now.set(noon)
        vault.resolve("업무").deleteRecursively()
        Files.createDirectories(vault.resolve("업무"))
    }

    @Test
    fun `it makes a task whose criteria compare recent work with the direction document`() {
        Files.writeString(vault.resolve("업무/T07-업무.md"), TaskFixtures.task("T07", "완료"))

        val response = check()

        assertThat(response["created"].booleanValue()).isTrue()
        assertThat(response["taskId"].stringValue()).isEqualTo("T08")
        assertThat(response["title"].stringValue()).isEqualTo("방향 점검 2026-12-04")
        assertThat(response["date"].stringValue()).isEqualTo("2026-12-04")
        assertThat(response["reportPath"].stringValue()).isEqualTo("회의/2026-12-04-방향-점검.md")
        val document = Files.readString(taskFiles().single { it.name.startsWith("T08") })
        assertThat(document).startsWith("---\nid: T08\n").contains("state: 할 일", "# 방향 점검 2026-12-04\n", "## 문제\n")
        assertThat(document.substringAfter("## 완료 기준\n"))
            .contains("00_개요.md", "최근 7일", "`회의/2026-12-04-방향-점검.md`")
            .doesNotContain("{{")
    }

    @Test
    fun `asking again the same day names the task that is already there, even when asked at once`() {
        val answers = (1..6).map { CompletableFuture.supplyAsync { check() } }.map { it.join() }

        assertThat(answers.count { it["created"].booleanValue() }).isEqualTo(1)
        assertThat(answers.map { it["taskId"].stringValue() }.distinct()).containsExactly("T01")
        assertThat(taskFiles()).hasSize(1)

        val file = taskFiles().single()
        Files.writeString(file, Files.readString(file).replace("state: 할 일", "state: 완료"))

        assertThat(check()["created"].booleanValue()).isFalse()
        assertThat(taskFiles()).hasSize(1)
    }

    @Test
    fun `the next day gets its own task`() {
        check()
        now.set(noon.plus(Duration.ofDays(1)))

        val next = check()

        assertThat(next["created"].booleanValue()).isTrue()
        assertThat(next["taskId"].stringValue()).isEqualTo("T02")
        assertThat(next["reportPath"].stringValue()).isEqualTo("회의/2026-12-05-방향-점검.md")
    }

    @Test
    fun `an unknown project answers 404 and the hook token cannot ask`() {
        assertThat(post("/api/projects/nope/direction-check").statusCode()).isEqualTo(404)

        val hookKey = Files.readString(ilgaemiHome.resolve("hook-token")).trim()
        val refused = httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/projects/alpha/direction-check"))
                .header("Authorization", "Bearer $hookKey")
                .POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(refused.statusCode()).isEqualTo(401)
        assertThat(taskFiles()).isEmpty()
    }

    private fun taskFiles(): List<Path> = Files.list(vault.resolve("업무")).use { files -> files.toList() }

    private fun check(): JsonNode {
        val response = post("/api/projects/alpha/direction-check")
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(200)
        return objectMapper.readTree(response.body())
    }

    private fun post(path: String): HttpResponse<String> = httpClient.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path"))
            .header("Cookie", cookie)
            .header("Origin", DirectorLogin.origin(port))
            .POST(HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    companion object {
        private val noon: Instant = LocalDateTime.of(2026, 12, 4, 12, 0).atZone(ZoneId.systemDefault()).toInstant()
        private val now = AtomicReference(noon)
        private val scratch: Path = Files.createTempDirectory("ilgaemi-direction-api-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val vault: Path = Files.createDirectories(scratch.resolve("alpha/vault"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { vault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
