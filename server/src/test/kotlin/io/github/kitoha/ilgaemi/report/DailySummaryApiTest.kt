package io.github.kitoha.ilgaemi.report

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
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
import org.springframework.jdbc.core.simple.JdbcClient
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
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.io.path.deleteRecursively

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(DailySummaryApiTest.NoonClock::class)
class DailySummaryApiTest {

    @TestConfiguration(proxyBeanMethods = false)
    class NoonClock {
        @Bean
        @Primary
        fun fixedClock(): Clock = Clock.fixed(at(TODAY, 15, 0).let(java.time.Instant::ofEpochMilli), ZoneOffset.UTC)
    }

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun reset() {
        vault.resolve("업무").deleteRecursively()
        vault.resolve("일지").deleteRecursively()
        ilgaemiHome.resolve("journal").deleteRecursively()
        Files.createDirectories(vault.resolve("업무"))
        jdbcClient.sql("delete from task_transitions").update()
    }

    @Test
    fun `the day's verdicts, finished tasks, waiting reviews and next steps go into one file`() {
        writeTask("T01", "완료", addition = TaskFixtures.document("next-steps"))
        writeTask("T02", "할 일")
        writeTask("T03", "리뷰 대기")
        writeTask("T04", "완료", addition = TaskFixtures.document("next-steps"))
        transition("T01", "리뷰 대기", "완료", "director", at(TODAY, 9, 30))
        transition("T02", "리뷰 대기", "할 일", "director", at(TODAY, 10, 5), "테스트가\n없어요")
        transition("T03", "진행 중", "리뷰 대기", "system", at(TODAY, 11, 0))
        transition("T04", "리뷰 대기", "완료", "director", at(TODAY.minusDays(1), 23, 0))

        val response = summarize()

        assertThat(response["result"].stringValue()).isEqualTo("created")
        assertThat(response["date"].stringValue()).isEqualTo("2026-12-04")
        assertThat(response["path"].stringValue()).isEqualTo("일지/2026-12-04.md")
        val content = Files.readString(vault.resolve("일지/2026-12-04.md"))
        assertThat(response["content"].stringValue()).isEqualTo(content)
        assertThat(section(content, "판정")).containsExactly(
            "- 09:30 승인 · T01 T01 업무",
            "- 10:05 반려 · T02 T02 업무 — 테스트가 없어요",
        )
        assertThat(section(content, "끝난 업무")).containsExactly("- T01 T01 업무")
        assertThat(section(content, "판정 대기")).containsExactly("- T03 T03 업무")
        assertThat(section(content, "남은 일")).containsExactly("- [ ] T01 · 실패한 알림 재발송", "- [ ] T01 · 재시도 간격 정하기")
    }

    @Test
    fun `a second run only changes what changed and keeps what the director wrote`() {
        writeTask("T03", "리뷰 대기")
        transition("T03", "진행 중", "리뷰 대기", "system", at(TODAY, 9, 0))
        summarize()
        val note = vault.resolve("일지/2026-12-04.md")
        Files.writeString(note, Files.readString(note) + "\n## 메모\n- 오후에 다시 보기\n")

        assertThat(summarize()["result"].stringValue()).isEqualTo("unchanged")

        writeTask("T03", "완료")
        transition("T03", "리뷰 대기", "완료", "director", at(TODAY, 14, 0))
        val updated = summarize()

        assertThat(updated["result"].stringValue()).isEqualTo("updated")
        val content = Files.readString(note)
        assertThat(section(content, "판정")).containsExactly("- 14:00 승인 · T03 T03 업무")
        assertThat(section(content, "판정 대기")).containsExactly("- 없어요")
        assertThat(section(content, "끝난 업무")).containsExactly("- T03 T03 업무")
        assertThat(section(content, "메모")).containsExactly("- 오후에 다시 보기")
    }

    @Test
    fun `an unknown project answers 404 and the hook token cannot ask`() {
        assertThat(post("/api/projects/nope/daily-summary").statusCode()).isEqualTo(404)

        val hookKey = Files.readString(ilgaemiHome.resolve("hook-token")).trim()
        val anonymous = httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/projects/alpha/daily-summary"))
                .header("Authorization", "Bearer $hookKey")
                .POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(anonymous.statusCode()).isEqualTo(401)
        assertThat(vault.resolve("일지")).doesNotExist()
    }

    @Test
    fun `a journal that points outside the vault is refused`() {
        val outside = Files.createDirectories(scratch.resolve("outside"))
        Files.createSymbolicLink(vault.resolve("일지"), outside)
        try {
            assertThat(post("/api/projects/alpha/daily-summary").statusCode()).isEqualTo(409)
            assertThat(outside).isEmptyDirectory()
        } finally {
            Files.delete(vault.resolve("일지"))
        }
    }

    private fun section(content: String, title: String): List<String> =
        content.lines().dropWhile { it != "## $title" }.drop(1).takeWhile { !it.startsWith("## ") }.filter { it.isNotBlank() }

    private fun summarize(): JsonNode {
        val response = post("/api/projects/alpha/daily-summary")
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(200)
        return objectMapper.readTree(response.body())
    }

    private fun post(path: String): HttpResponse<String> = httpClient.send(
        HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).asDirector(port, ilgaemiHome)
            .POST(HttpRequest.BodyPublishers.noBody()).build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun transition(task: String, from: String, to: String, actor: String, at: Long, reason: String? = null) {
        jdbcClient.sql(
            "insert into task_transitions (project_id, task_id, from_state, to_state, actor, reason, at) values ('alpha', :t, :f, :to, :a, :r, :at)",
        ).param("t", task).param("f", from).param("to", to).param("a", actor).param("r", reason).param("at", at).update()
    }

    private fun writeTask(id: String, state: String, addition: String? = null) {
        Files.writeString(vault.resolve("업무/$id-업무.md"), TaskFixtures.task(id, state, addition = addition))
    }

    companion object {
        private val TODAY: LocalDate = LocalDate.of(2026, 12, 4)
        private val scratch: Path = Files.createTempDirectory("ilgaemi-daily-api-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val vault: Path = Files.createDirectories(scratch.resolve("alpha/vault"))

        private fun at(date: LocalDate, hour: Int, minute: Int): Long =
            LocalDateTime.of(date, java.time.LocalTime.of(hour, minute)).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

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
