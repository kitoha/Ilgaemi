package io.github.kitoha.ilgaemi.ingest

import io.github.kitoha.ilgaemi.TaskFixtures
import io.github.kitoha.ilgaemi.ingest.internal.StopGate
import io.github.kitoha.ilgaemi.shared.agents.ReviewerAgent
import io.github.kitoha.ilgaemi.vault.TaskId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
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
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ReviewGateTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Autowired
    lateinit var reviewerAgent: ReviewerAgent

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    private val token: String
        get() = Files.readString(ilgaemiHome.resolve("hook-token")).trim()

    @BeforeEach
    fun reset() {
        Files.list(vault.resolve("업무")).use { files -> files.forEach(Files::delete) }
        listOf("task_transitions", "task_deps", "tasks", "verifications", "events", "sessions").forEach {
            jdbcClient.sql("delete from $it").update()
        }
        reviewerAgent.apply(install = true)
    }

    @Test
    fun `a code change without a review blocks the stop with the fixed request`() {
        writeTask("T40")
        val session = startSession("T40")
        editCode(session)

        val decision = stop(session)

        assertThat(decision["decision"].stringValue()).isEqualTo("block")
        assertThat(decision["reason"].stringValue())
            .isEqualTo(StopGate.reviewRequest(TaskId.of("T40"), document("T40").toString()) + " 퇴근 관문 1/3.")
    }

    @Test
    fun `a review written by the reviewer lets the ant stop whatever the review says`() {
        writeTask("T40")
        val session = startSession("T40")
        editCode(session)
        assertThat(stop(session)["decision"].stringValue()).isEqualTo("block")

        review(session, "T40")

        assertThat(stop(session).isEmpty).isTrue()
        assertThat(stopBlocks(session)).isEqualTo(1)
    }

    @Test
    fun `a code change after the review asks for another review`() {
        writeTask("T40")
        val session = startSession("T40")
        editCode(session)
        review(session, "T40")
        assertThat(stop(session).isEmpty).isTrue()

        editCode(session)

        assertThat(stop(session)["decision"].stringValue()).isEqualTo("block")
    }

    @Test
    fun `another agent finishing is not a review`() {
        writeTask("T40", reviewed = true)
        val session = startSession("T40")
        editCode(session)

        hook("SubagentStop", payload("reviewer-stop", session, agent = "general-purpose"))

        assertThat(stop(session)["decision"].stringValue()).isEqualTo("block")
    }

    @Test
    fun `a task document without a review section blocks even without code changes`() {
        writeTask("T40")
        val session = startSession("T40")

        assertThat(stop(session)["decision"].stringValue()).isEqualTo("block")
    }

    @Test
    fun `edits inside the vault do not need a new review`() {
        writeTask("T40", reviewed = true)
        val session = startSession("T40")

        hook("PostToolUse", payload("edit", session, file = document("T40")))

        assertThat(stop(session).isEmpty).isTrue()
    }

    @Test
    fun `without the reviewer agent installed the gate asks for no review`() {
        reviewerAgent.apply(install = false)
        writeTask("T40")
        val session = startSession("T40")
        editCode(session)

        assertThat(stop(session).isEmpty).isTrue()
    }

    private fun review(session: String, task: String) {
        hook("PostToolUse", payload("reviewer-edit", session, file = document(task)))
        Files.writeString(document(task), TaskFixtures.task(task, "진행 중", resolution = "standard", addition = negativeReview()))
        hook("SubagentStop", payload("reviewer-stop", session, agent = ReviewerAgent.NAME))
    }

    private fun editCode(session: String) {
        hook("PostToolUse", payload("edit", session, file = repository.resolve("src/Main.kt")))
    }

    private fun startSession(task: String): String {
        val session = UUID.randomUUID().toString()
        hook("SessionStart", """{"session_id":"$session","cwd":"$repository","hook_event_name":"SessionStart","source":"startup"}""", task)
        return session
    }

    private fun stop(session: String): JsonNode =
        objectMapper.readTree(
            hook("Stop", """{"session_id":"$session","cwd":"$repository","hook_event_name":"Stop","stop_hook_active":false}""").body(),
        )

    private fun payload(name: String, session: String, file: Path? = null, agent: String? = null): String =
        TaskFixtures.resource("hooks/review/$name.json")
            .replace("{{session}}", session)
            .replace("{{cwd}}", repository.toString())
            .replace("{{file}}", file?.toString().orEmpty())
            .replace("{{agent}}", agent.orEmpty())
            .replace("{{toolUse}}", "toolu_" + UUID.randomUUID().toString().replace("-", ""))

    private fun hook(event: String, body: String, task: String? = null): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/hooks/$event"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $token")
            .apply { task?.let { header("X-Ilgaemi-Task", it) } }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        assertThat(response.statusCode()).isEqualTo(200)
        return response
    }

    private fun stopBlocks(session: String): Int =
        jdbcClient.sql("select stop_blocks from sessions where id = :id").param("id", session).query(Int::class.java).single()

    private fun writeTask(id: String, reviewed: Boolean = false) {
        val review = if (reviewed) negativeReview() else null
        Files.writeString(document(id), TaskFixtures.task(id, "진행 중", resolution = "standard", addition = review))
    }

    private fun negativeReview(): String = TaskFixtures.resource("vault/review/negative-review.md")

    private fun document(id: String): Path = vault.resolve("업무/$id-업무.md")

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-review-gate-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val repository: Path = Files.createDirectories(scratch.resolve("alpha"))
        private val vault: Path = Files.createDirectories(repository.resolve("vault/업무")).parent

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.claude-settings") { scratch.resolve("claude/settings.json").toString() }
            registry.add("ilgaemi.config-file") { scratch.resolve("config.yml").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { repository.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
