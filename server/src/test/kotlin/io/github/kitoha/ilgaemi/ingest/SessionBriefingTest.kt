package io.github.kitoha.ilgaemi.ingest

import io.github.kitoha.ilgaemi.TaskFixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SessionBriefingTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    private val token: String
        get() = Files.readString(ilgaemiHome.resolve("hook-token")).trim()

    @BeforeEach
    fun reset() {
        jdbcClient.sql("delete from events").update()
        jdbcClient.sql("delete from sessions").update()
    }

    @Test
    fun `a session linked to a task gets overview, task and decision in the session start answer`() {
        val answer = post("SessionStart", task = "T10")

        val output = answer["hookSpecificOutput"]
        assertThat(output["hookEventName"].stringValue()).isEqualTo("SessionStart")
        val context = output["additionalContext"].stringValue()
        assertThat(context).contains("프로젝트 개요 본문", "T10 첫 업무", "SQLite를 쓰기로 했어요", "어제 회의 내용")
        assertThat(context.indexOf("프로젝트 개요 본문")).isLessThan(context.indexOf("T10 첫 업무"))
        assertThat(context.indexOf("T10 첫 업무")).isLessThan(context.indexOf("SQLite를 쓰기로 했어요"))
        assertThat(context.indexOf("SQLite를 쓰기로 했어요")).isLessThan(context.indexOf("어제 회의 내용"))
    }

    @Test
    fun `the director memo of the overview reaches every ant`() {
        val context = post("SessionStart")["hookSpecificOutput"]["additionalContext"].stringValue()

        assertThat(context).contains("## 디렉터 메모", "훅은 개미를 막지 않는다")
    }

    @Test
    fun `the verdict memo of the task reaches the ant that takes it again, before the task body`() {
        val context = post("SessionStart", task = "T11")["hookSpecificOutput"]["additionalContext"].stringValue()

        assertThat(context).contains("## 판정", "재시도 테스트가 없어요", "분류: 테스트 부족")
        assertThat(context.indexOf("재시도 테스트가 없어요")).isLessThan(context.indexOf("## 문제"))
    }

    @Test
    fun `a session without a task gets only the overview and the meetings`() {
        val context = post("SessionStart")["hookSpecificOutput"]["additionalContext"].stringValue()

        assertThat(context).contains("프로젝트 개요 본문").doesNotContain("T10 첫 업무").doesNotContain("SQLite를 쓰기로 했어요")
    }

    @Test
    fun `every start source delivers the briefing`() {
        listOf("startup", "resume", "clear", "compact").forEach { source ->
            val answer = post("SessionStart", task = "T10", source = source)

            assertThat(answer["hookSpecificOutput"]["additionalContext"].stringValue()).describedAs(source).contains("T10 첫 업무")
        }
    }

    @Test
    fun `the delivery is recorded as an event of the session`() {
        post("SessionStart", task = "T10", source = "resume")

        val recorded = jdbcClient.sql("select event, payload from events where session_id = :id order by seq")
            .param("id", SESSION_ID)
            .query { rs, _ -> rs.getString("event") to rs.getString("payload") }
            .list()
        assertThat(recorded.map { it.first }).containsExactly("SessionStart", "BriefingDelivered")
        val delivered = objectMapper.readTree(recorded.last().second)
        assertThat(delivered["source"].stringValue()).isEqualTo("resume")
        assertThat(delivered["sections"].values().map { it.stringValue() }).containsExactly("개요", "맡은 업무", "근무 절차", "연결된 결정", "최근 회의록")
    }

    @Test
    fun `other events never carry a briefing`() {
        post("SessionStart", task = "T10")

        val answer = post("UserPromptSubmit")

        assertThat(answer).isEqualTo(objectMapper.readTree("{}"))
    }

    private fun post(event: String, task: String? = null, source: String? = null): JsonNode {
        val fixture = if (event == "SessionStart") "session-start" else "user-prompt-submit"
        val node = ClassPathResource("hooks/$fixture.json").inputStream.use { objectMapper.readTree(it) } as ObjectNode
        node.put("cwd", root.toString())
        source?.let { node.put("source", it) }
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/hooks/$event"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $token")
            .apply { task?.let { header("X-Ilgaemi-Task", it) } }
            .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(node)))
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        assertThat(response.statusCode()).isEqualTo(200)
        return objectMapper.readTree(response.body())
    }

    companion object {
        private const val SESSION_ID = "200bf70a-6653-4dcf-ba98-5609b6e37c64"
        private val scratch: Path = Files.createTempDirectory("ilgaemi-briefing-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val root: Path = Files.createDirectories(scratch.resolve("alpha")).also { root ->
            val vault = root.resolve("vault")
            fun write(relative: String, text: String) {
                Files.createDirectories(vault.resolve(relative).parent)
                Files.writeString(vault.resolve(relative), text)
            }
            write("00_개요.md", TaskFixtures.document("briefing/overview-with-memo"))
            write(
                "업무/T10-first.md",
                TaskFixtures.document("briefing-task"),
            )
            write("업무/T11-reworked.md", TaskFixtures.document("briefing/task-with-verdict"))
            write("설계/결정/002-sqlite.md", "SQLite를 쓰기로 했어요")
            write("회의/2026-11-30-weekly.md", "어제 회의 내용")
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { root.toString() }
            registry.add("ilgaemi.projects[0].vault") { root.resolve("vault").toString() }
        }
    }
}
