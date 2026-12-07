package io.github.kitoha.ilgaemi.ingest

import io.micrometer.core.instrument.MeterRegistry
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Primary
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.PosixFilePermission
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HookIngestTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var writerJdbcClient: JdbcClient

    @Autowired
    @Qualifier("readerJdbcClient")
    lateinit var readerJdbcClient: JdbcClient

    @Autowired
    lateinit var meterRegistry: MeterRegistry

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    private val token: String
        get() = Files.readString(ilgaemiHome.resolve("hook-token")).trim()

    @BeforeEach
    fun clearRecords() {
        writerJdbcClient.sql("delete from events").update()
        writerJdbcClient.sql("delete from sessions").update()
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "session-start", "user-prompt-submit",
            "pre-tool-use-bash", "pre-tool-use-read", "pre-tool-use-agent",
            "post-tool-use-bash", "post-tool-use-read", "post-tool-use-agent",
            "stop", "subagent-stop", "session-end",
        ],
    )
    fun `every recorded hook payload is answered with an empty json object and stored verbatim`(fixture: String) {
        val body = fixtureBody(fixture, cwd = projectRoot)

        val response = postHook(eventOf(fixture), body)

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying { assertThat(it).startsWith("application/json") }
        assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.readTree("{}"))
        assertThat(storedPayloads()).containsExactly(body)
    }

    @Test
    fun `replaying a whole session records ordered events and the session lifecycle`() {
        val sequence = listOf(
            "session-start", "user-prompt-submit",
            "pre-tool-use-bash", "post-tool-use-bash",
            "pre-tool-use-read", "post-tool-use-read",
            "pre-tool-use-agent", "post-tool-use-agent",
            "stop", "subagent-stop", "session-end",
        )

        sequence.forEach { fixture -> postHook(eventOf(fixture), fixtureBody(fixture, cwd = projectRoot.resolve("src"))) }

        val events = readerJdbcClient
            .sql("select seq, event, tool_use_id, received_at from events where session_id = :id order by seq")
            .param("id", SESSION_ID)
            .query { rs, _ -> listOf(rs.getLong("seq"), rs.getString("event"), rs.getString("tool_use_id"), rs.getLong("received_at")) }
            .list()
        assertThat(events.map { it[0] }).containsExactlyElementsOf((1L..11L).toList())
        assertThat(events.map { it[1] }).containsExactly(
            "SessionStart", "UserPromptSubmit",
            "PreToolUse", "PostToolUse", "PreToolUse", "PostToolUse", "PreToolUse", "PostToolUse",
            "Stop", "SubagentStop", "SessionEnd",
        )
        assertThat(events[2][2]).isEqualTo("toolu_01DjHhK5oiXKbWhiq6ZjMSZZ")
        assertThat(events.map { it[3] }).allMatch { it == FIXED_NOW.toEpochMilli() }

        val session = sessionRow()
        assertThat(session["project_id"]).isEqualTo(PROJECT)
        assertThat(session["cwd"]).isEqualTo(projectRoot.resolve("src").toString())
        assertThat(session["state"]).isEqualTo("ended")
        assertThat(session["source"]).isEqualTo("startup")
        assertThat(session["started_at"]).isEqualTo(FIXED_NOW.toEpochMilli())
        assertThat(session["last_event_at"]).isEqualTo(FIXED_NOW.toEpochMilli())
        assertThat(session["ended_at"]).isEqualTo(FIXED_NOW.toEpochMilli())
    }

    @Test
    fun `a session first seen mid-way is created as active`() {
        postHook("PostToolUse", fixtureBody("post-tool-use-bash", cwd = projectRoot))

        val session = sessionRow()
        assertThat(session["state"]).isEqualTo("active")
        assertThat(session["source"]).isNull()
        assertThat(session["ended_at"]).isNull()
    }

    @Test
    fun `a resumed session becomes active again`() {
        postHook("SessionStart", fixtureBody("session-start", cwd = projectRoot))
        postHook("SessionEnd", fixtureBody("session-end", cwd = projectRoot))

        val resume = objectMapper.readTree(fixtureBody("session-start", cwd = projectRoot)) as ObjectNode
        resume.put("source", "resume")
        postHook("SessionStart", objectMapper.writeValueAsString(resume))

        val session = sessionRow()
        assertThat(session["state"]).isEqualTo("active")
        assertThat(session["source"]).isEqualTo("resume")
        assertThat(session["ended_at"]).isNull()
    }

    @Test
    fun `a repeated tool event is stored once`() {
        val body = fixtureBody("post-tool-use-bash", cwd = projectRoot)

        postHook("PostToolUse", body)
        val second = postHook("PostToolUse", body)

        assertThat(second.statusCode()).isEqualTo(200)
        assertThat(objectMapper.readTree(second.body())).isEqualTo(objectMapper.readTree("{}"))
        assertThat(storedPayloads()).hasSize(1)
    }

    @Test
    fun `user prompt submit resets the stop block count`() {
        postHook("SessionStart", fixtureBody("session-start", cwd = projectRoot))
        writerJdbcClient.sql("update sessions set stop_blocks = 2 where id = :id").param("id", SESSION_ID).update()

        postHook("UserPromptSubmit", fixtureBody("user-prompt-submit", cwd = projectRoot))

        assertThat(sessionRow()["stop_blocks"]).isEqualTo(0L)
    }

    @Test
    fun `requests without the hook token are answered but not stored`() {
        val body = fixtureBody("session-start", cwd = projectRoot)

        val missing = postHook("SessionStart", body, authorization = null)
        val wrong = postHook("SessionStart", body, authorization = "Bearer not-the-token")

        listOf(missing, wrong).forEach { response ->
            assertThat(response.statusCode()).isEqualTo(200)
            assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.readTree("{}"))
        }
        assertThat(storedPayloads()).isEmpty()
    }

    @Test
    fun `hook token file is created owner-only`() {
        val tokenFile = ilgaemiHome.resolve("hook-token")

        assertThat(Files.getPosixFilePermissions(tokenFile))
            .containsExactlyInAnyOrder(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE)
        assertThat(token).hasSizeGreaterThanOrEqualTo(32)
    }

    @Test
    fun `a failed tool call is stored as it arrived`() {
        val body = fixtureBody("post-tool-use-failure", cwd = projectRoot)

        postHook(eventOf("post-tool-use-failure"), body)

        assertThat(storedPayloads()).containsExactly(body)
    }

    @Test
    fun `requests from outside registered projects are answered but not stored`() {
        val outside = Files.createDirectories(scratch.resolve("outside"))
        val missing = scratch.resolve("does-not-exist")
        val lookalike = Files.createDirectories(scratch.resolve("project-lookalike"))

        val events = mapOf(
            "SessionStart" to "session-start",
            "UserPromptSubmit" to "user-prompt-submit",
            "PreToolUse" to "pre-tool-use-bash",
            "PostToolUse" to "post-tool-use-bash",
            "PostToolUseFailure" to "post-tool-use-failure",
            "Stop" to "stop",
            "SubagentStop" to "subagent-stop",
            "SessionEnd" to "session-end",
        )

        listOf(outside, missing, lookalike).forEach { cwd ->
            events.forEach { (event, fixture) ->
                val response = postHook(event, fixtureBody(fixture, cwd = cwd))
                assertThat(response.statusCode()).isEqualTo(200)
                assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.readTree("{}"))
            }
        }
        assertThat(storedPayloads()).isEmpty()
    }

    @Test
    fun `cwd is matched by its real path`() {
        val link = scratch.resolve("link-to-project-${System.nanoTime()}")
        Files.createSymbolicLink(link, projectRoot)

        postHook("SessionStart", fixtureBody("session-start", cwd = link))

        assertThat(storedPayloads()).hasSize(1)
        assertThat(sessionRow()["project_id"]).isEqualTo(PROJECT)
    }

    @Test
    fun `malformed bodies are answered with an empty json object`() {
        listOf("", "not json", "[]", """{"cwd":"$projectRoot"}""").forEach { body ->
            val response = postHook("Stop", body)
            assertThat(response.statusCode()).isEqualTo(200)
            assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.readTree("{}"))
        }
        assertThat(storedPayloads()).isEmpty()
    }

    @Test
    fun `a failing session write rolls back the event and still answers 200`() {
        writerJdbcClient.sql("delete from projects where id = :id").param("id", PROJECT).update()
        try {
            val response = postHook("SessionStart", fixtureBody("session-start", cwd = projectRoot))

            assertThat(response.statusCode()).isEqualTo(200)
            assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.readTree("{}"))
            assertThat(storedPayloads()).isEmpty()
        } finally {
            writerJdbcClient
                .sql("insert into projects (id, root_path, vault_path) values (:id, :root, :vault)")
                .param("id", PROJECT)
                .param("root", projectRoot.toString())
                .param("vault", projectRoot.resolve("vault").toString())
                .update()
        }
    }

    @Test
    fun `hook latency is timed per event`() {
        postHook("Stop", fixtureBody("stop", cwd = projectRoot))

        val timer = meterRegistry.find("ilgaemi.hook.latency").tag("event", "Stop").timer()
        assertThat(timer).isNotNull
        assertThat(timer!!.count()).isPositive()
    }

    @Test
    fun `unknown event names share one latency tag whether or not the token is valid`() {
        val body = fixtureBody("stop", cwd = projectRoot)

        postHook("Made-Up-1", body)
        postHook("Made-Up-2", body, authorization = null)

        val tags = meterRegistry.find("ilgaemi.hook.latency").timers().map { it.id.getTag("event") }
        assertThat(tags).doesNotContain("Made-Up-1", "Made-Up-2").contains("other")
        assertThat(meterRegistry.find("ilgaemi.hook.latency").tag("event", "other").timer()!!.count())
            .isGreaterThanOrEqualTo(2)
    }

    @Test
    fun `bodies over the size limit are answered but not stored`() {
        val withinLimit = paddedBody(MAX_BODY_BYTES - 512)
        val overLimit = paddedBody(MAX_BODY_BYTES + 1)

        val accepted = postHook("Stop", withinLimit)
        val rejected = postHook("PostToolUse", overLimit)

        listOf(accepted, rejected).forEach { response ->
            assertThat(response.statusCode()).isEqualTo(200)
            assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.readTree("{}"))
        }
        assertThat(storedPayloads()).containsExactly(withinLimit)
    }

    private fun paddedBody(totalBytes: Int): String {
        val node = objectMapper.readTree(fixtureBody("stop", cwd = projectRoot)) as ObjectNode
        node.put("padding", "")
        val baseBytes = objectMapper.writeValueAsString(node).toByteArray().size
        node.put("padding", "x".repeat(totalBytes - baseBytes))
        return objectMapper.writeValueAsString(node).also { check(it.toByteArray().size == totalBytes) }
    }

    private fun postHook(event: String, body: String, authorization: String? = "Bearer $token"): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/hooks/$event"))
            .header("Content-Type", "application/json")
            .apply { authorization?.let { header("Authorization", it) } }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun fixtureBody(fixture: String, cwd: Path): String {
        val raw = ClassPathResource("hooks/$fixture.json").inputStream.use { String(it.readAllBytes()) }
        val node = objectMapper.readTree(raw) as ObjectNode
        node.put("cwd", cwd.toString())
        return objectMapper.writeValueAsString(node)
    }

    private fun eventOf(fixture: String): String =
        ClassPathResource("hooks/$fixture.json").inputStream.use { objectMapper.readTree(it) }
            .get("hook_event_name").stringValue()

    private fun storedPayloads(): List<String> =
        readerJdbcClient.sql("select payload from events order by id").query { rs, _ -> rs.getString("payload") }.list()

    private fun sessionRow(): Map<String, Any?> =
        readerJdbcClient.sql("select * from sessions where id = :id")
            .param("id", SESSION_ID)
            .query { rs, _ -> (1..rs.metaData.columnCount).associate { rs.metaData.getColumnName(it) to rs.getObject(it) } }
            .single()
            .mapValues { (_, value) -> if (value is Int) value.toLong() else value }

    @TestConfiguration
    class FixedClockConfiguration {
        @Bean
        @Primary
        fun fixedClock(): Clock = Clock.fixed(FIXED_NOW, ZoneOffset.UTC)
    }

    companion object {
        private const val PROJECT = "sample"
        private const val MAX_BODY_BYTES = 16 * 1024
        private const val SESSION_ID = "200bf70a-6653-4dcf-ba98-5609b6e37c64"
        private val FIXED_NOW: Instant = Instant.parse("2026-11-30T05:00:00.123Z")
        private val scratch: Path = Files.createTempDirectory("ilgaemi-hook-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val projectRoot: Path = Files.createDirectories(scratch.resolve("project")).also {
            Files.createDirectories(it.resolve("src"))
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.hook.max-body-size") { "${MAX_BODY_BYTES}B" }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { PROJECT }
            registry.add("ilgaemi.projects[0].root") { projectRoot.toString() }
            registry.add("ilgaemi.projects[0].vault") { projectRoot.resolve("vault").toString() }
        }
    }
}
