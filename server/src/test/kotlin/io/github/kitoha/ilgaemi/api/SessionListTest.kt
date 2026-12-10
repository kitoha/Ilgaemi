package io.github.kitoha.ilgaemi.api

import io.github.kitoha.ilgaemi.TaskFixtures
import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Bean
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
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SessionListTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var writerJdbcClient: JdbcClient

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    private val toolUseIds = AtomicInteger()

    private val token: String
        get() = Files.readString(ilgaemiHome.resolve("hook-token")).trim()

    @BeforeEach
    fun reset() {
        writerJdbcClient.sql("delete from events").update()
        writerJdbcClient.sql("delete from sessions").update()
        writerJdbcClient.sql("delete from tasks").update()
        clock.now = T0
        checkOut("main")
    }

    @Test
    fun `an active linked session shows its task, role, branch and times`() {
        writerJdbcClient.sql(
            "insert into tasks (project_id, id, title, state, role, doc_path, content_hash, mtime) " +
                "values (:project, 'T10', '세션과 업무 연결', '진행 중', '백엔드', '업무/T10-link.md', 'h', 0)",
        ).param("project", PROJECT).update()
        checkOut("ilgaemi/T10")
        hook("SessionStart", "s-1", mapOf("source" to "startup"))
        clock.now = T0.plusSeconds(90)

        val session = onlySession()

        assertThat(session.text("id")).isEqualTo("s-1")
        assertThat(session.text("projectId")).isEqualTo(PROJECT)
        assertThat(session.text("state")).isEqualTo("active")
        assertThat(session.text("taskId")).isEqualTo("T10")
        assertThat(session.text("taskTitle")).isEqualTo("세션과 업무 연결")
        assertThat(session.text("role")).isEqualTo("백엔드")
        assertThat(session.text("branch")).isEqualTo("ilgaemi/T10")
        assertThat(session.text("startedAt")).isEqualTo("2026-11-30T05:00:00Z")
        assertThat(session.text("lastEventAt")).isEqualTo("2026-11-30T05:00:00Z")
        assertThat(session.get("endedAt").isNull).isTrue()
        assertThat(session.get("elapsedMillis").asLong()).isEqualTo(90_000L)
        assertThat(session.get("lastTool").isNull).isTrue()
        assertThat(session.get("filesEditedWithoutTask").asInt()).isZero()
    }

    @Test
    fun `the last tool activity comes from the latest PostToolUse`() {
        hook("SessionStart", "s-1", mapOf("source" to "startup"))
        clock.now = T0.plusSeconds(10)
        toolHook("PostToolUse", "s-1", "Edit", mapOf("file_path" to projectRoot.resolve("server/App.kt").toString()))
        clock.now = T0.plusSeconds(20)
        toolHook("PreToolUse", "s-1", "Bash", mapOf("command" to "rm -rf build"))

        val edit = onlySession().get("lastTool")
        assertThat(edit.text("tool")).isEqualTo("Edit")
        assertThat(edit.text("target")).isEqualTo("server/App.kt")
        assertThat(edit.text("at")).isEqualTo("2026-11-30T05:00:10Z")

        clock.now = T0.plusSeconds(30)
        toolHook("PostToolUse", "s-1", "Bash", mapOf("command" to "./gradlew test\n  --offline", "description" to "run tests"))
        val bash = onlySession().get("lastTool")
        assertThat(bash.text("tool")).isEqualTo("Bash")
        assertThat(bash.text("target")).isEqualTo("./gradlew test")

        toolHook("PostToolUse", "s-1", "Read", mapOf("file_path" to "/elsewhere/notes.md"))
        assertThat(onlySession().get("lastTool").text("target")).isEqualTo("/elsewhere/notes.md")

        toolHook("PostToolUse", "s-1", "Grep", mapOf("pattern" to "SessionLinker"))
        assertThat(onlySession().get("lastTool").text("target")).isEqualTo("SessionLinker")

        toolHook("PostToolUse", "s-1", "TodoWrite", mapOf("todos" to emptyList<Any>()))
        val todo = onlySession().get("lastTool")
        assertThat(todo.text("tool")).isEqualTo("TodoWrite")
        assertThat(todo.get("target").isNull).isTrue()

        toolHook("PostToolUse", "s-1", "Bash", mapOf("command" to "x".repeat(500)))
        assertThat(onlySession().get("lastTool").text("target")).hasSize(200)
    }

    @Test
    fun `the turn tells whether the session is working or waiting for the next prompt`() {
        hook("SessionStart", "s-1", mapOf("source" to "startup"))
        assertThat(onlySession().text("turn")).isEqualTo("waiting")

        hook("UserPromptSubmit", "s-1", mapOf("prompt" to "시작해 줘"))
        assertThat(onlySession().text("turn")).isEqualTo("working")

        toolHook("PreToolUse", "s-1", "Bash", mapOf("command" to "ls"))
        toolHook("PostToolUse", "s-1", "Bash", mapOf("command" to "ls"))
        hook("SubagentStop", "s-1", mapOf("agent_type" to "ilgaemi-reviewer"))
        assertThat(onlySession().text("turn")).isEqualTo("working")

        hook("Stop", "s-1", mapOf("stop_hook_active" to false))
        assertThat(onlySession().text("turn")).isEqualTo("waiting")

        toolHook("PostToolUseFailure", "s-1", "Bash", mapOf("command" to "false"))
        assertThat(onlySession().text("turn")).isEqualTo("working")
    }

    @Test
    fun `an ended session has no turn`() {
        hook("SessionStart", "s-1", mapOf("source" to "startup"))
        hook("UserPromptSubmit", "s-1", mapOf("prompt" to "시작해 줘"))
        hook("SessionEnd", "s-1", mapOf("reason" to "exit"))

        assertThat(onlySession().get("turn").isNull).isTrue()
    }

    @Test
    fun `files edited without a task link are counted once each`() {
        hook("SessionStart", "unlinked", mapOf("source" to "startup"))
        listOf(
            "Edit" to "src/A.kt",
            "Write" to "src/B.kt",
            "Edit" to "src/A.kt",
            "MultiEdit" to "src/C.kt",
            "Read" to "src/D.kt",
        ).forEach { (tool, file) ->
            toolHook("PostToolUse", "unlinked", tool, mapOf("file_path" to projectRoot.resolve(file).toString()))
        }
        toolHook("PreToolUse", "unlinked", "Edit", mapOf("file_path" to projectRoot.resolve("src/E.kt").toString()))
        toolHook("PostToolUse", "unlinked", "NotebookEdit", mapOf("notebook_path" to projectRoot.resolve("n.ipynb").toString()))

        hook("SessionStart", "linked", mapOf("source" to "startup"), task = "T10")
        toolHook("PostToolUse", "linked", "Edit", mapOf("file_path" to projectRoot.resolve("src/A.kt").toString()))

        val sessions = sessions().associateBy { it.text("id") }
        assertThat(sessions.getValue("unlinked").get("filesEditedWithoutTask").asInt()).isEqualTo(4)
        assertThat(sessions.getValue("linked").get("filesEditedWithoutTask").asInt()).isZero()
    }

    @Test
    fun `ended sessions stay listed for a day and active ones until they end`() {
        hook("SessionStart", "long-running", mapOf("source" to "startup"))
        hook("SessionStart", "finished", mapOf("source" to "startup"))
        clock.now = T0.plusSeconds(600)
        hook("SessionEnd", "finished", mapOf("reason" to "exit"))

        clock.now = T0.plus(Duration.ofHours(23))
        val ended = sessions().single { it.text("id") == "finished" }
        assertThat(ended.text("state")).isEqualTo("ended")
        assertThat(ended.text("endedAt")).isEqualTo("2026-11-30T05:10:00Z")
        assertThat(ended.get("elapsedMillis").asLong()).isEqualTo(600_000L)

        clock.now = T0.plusSeconds(600).plus(Duration.ofHours(24)).plusSeconds(1)
        assertThat(sessions().map { it.text("id") }).containsExactly("long-running")
    }

    @Test
    fun `active sessions come first, then the most recently active`() {
        hook("SessionStart", "ended-recently", mapOf("source" to "startup"))
        clock.now = T0.plusSeconds(1)
        hook("SessionStart", "quiet", mapOf("source" to "startup"))
        clock.now = T0.plusSeconds(2)
        hook("SessionStart", "busy", mapOf("source" to "startup"))
        clock.now = T0.plusSeconds(3)
        hook("SessionEnd", "ended-recently", mapOf("reason" to "exit"))

        assertThat(sessions().map { it.text("id") }).containsExactly("busy", "quiet", "ended-recently")
    }

    @Test
    fun `a stored hook announces session updated only after it commits`() {
        val stream = openStream()
        try {
            writerJdbcClient.sql("delete from projects where id = :id").param("id", PROJECT).update()
            try {
                hook("SessionStart", "rolled-back", mapOf("source" to "startup"))
            } finally {
                writerJdbcClient
                    .sql("insert into projects (id, root_path, vault_path) values (:id, :root, :vault)")
                    .param("id", PROJECT)
                    .param("root", projectRoot.toString())
                    .param("vault", projectRoot.resolve("vault").toString())
                    .update()
            }
            hook("SessionStart", "s-1", mapOf("source" to "startup"))
            toolHook("PostToolUse", "s-1", "Bash", mapOf("command" to "ls"))

            val updated = List(2) { stream.nextData("session.updated") }
            assertThat(updated.map { it.text("sessionId") }).containsExactly("s-1", "s-1")
        } finally {
            stream.close()
        }
    }

    private fun onlySession(): JsonNode = sessions().single()

    private fun sessions(): List<JsonNode> {
        val response = httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/sessions")).asDirector(port, ilgaemiHome).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(response.statusCode()).isEqualTo(200)
        return objectMapper.readTree(response.body()).get("sessions").toList()
    }

    private fun toolHook(event: String, sessionId: String, tool: String, input: Map<String, Any>) =
        hook(
            event,
            sessionId,
            mapOf("tool_name" to tool, "tool_input" to input, "tool_use_id" to "toolu_${toolUseIds.incrementAndGet()}"),
        )

    private fun hook(event: String, sessionId: String, fields: Map<String, Any>, task: String? = null) {
        val body = mapOf("session_id" to sessionId, "cwd" to projectRoot.toString(), "hook_event_name" to event) + fields
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/hooks/$event"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $token")
            .apply { task?.let { header("X-Ilgaemi-Task", it) } }
            .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
            .build()
        assertThat(httpClient.send(request, HttpResponse.BodyHandlers.ofString()).statusCode()).isEqualTo(200)
    }

    private fun openStream(): EventStream {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/stream"))
            .asDirector(port, ilgaemiHome)
            .header("Accept", "text/event-stream")
            .GET()
            .build()
        val client = HttpClient.newHttpClient()
        val response = client.sendAsync(request, HttpResponse.BodyHandlers.ofLines()).get(5, TimeUnit.SECONDS)
        return EventStream(client, response, objectMapper).also { it.nextData("hello") }
    }

    private fun JsonNode.text(field: String): String = get(field).stringValue()

    class EventStream(
        private val client: HttpClient,
        private val response: HttpResponse<java.util.stream.Stream<String>>,
        private val objectMapper: ObjectMapper,
    ) : AutoCloseable {

        private val events = LinkedBlockingQueue<Pair<String, String>>()

        private val reader = thread(isDaemon = true) {
            var name = "message"
            runCatching {
                response.body().forEach { line ->
                    when {
                        line.startsWith("event:") -> name = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> events.put(name to line.removePrefix("data:").trim())
                        line.isEmpty() -> name = "message"
                    }
                }
            }
        }

        fun nextData(eventName: String): JsonNode {
            while (true) {
                val (name, data) = checkNotNull(events.poll(5, TimeUnit.SECONDS)) { "no $eventName within 5 seconds" }
                if (name == eventName) return objectMapper.readTree(data)
            }
        }

        override fun close() {
            response.body().close()
            client.shutdownNow()
            reader.interrupt()
        }
    }

    class MutableClock(@Volatile var now: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneOffset.UTC
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = now
    }

    @TestConfiguration
    class ClockOverride {
        @Bean
        @Primary
        fun testClock(): Clock = clock
    }

    companion object {
        private const val PROJECT = "sample"
        private val T0: Instant = Instant.parse("2026-11-30T05:00:00Z")
        private val clock = MutableClock(T0)
        private val scratch: Path = Files.createTempDirectory("ilgaemi-session-list-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val projectRoot: Path = Files.createDirectories(scratch.resolve("project")).also { root ->
            git(root, "init", "--quiet")
            val tasks = Files.createDirectories(root.resolve("vault/업무"))
            Files.writeString(
                tasks.resolve("T10-link.md"),
                TaskFixtures.document("session-link-task"),
            )
        }

        private fun checkOut(branch: String) = git(projectRoot, "symbolic-ref", "HEAD", "refs/heads/$branch")

        private fun git(root: Path, vararg arguments: String) {
            val process = ProcessBuilder(listOf("git") + arguments).directory(root.toFile()).redirectErrorStream(true).start()
            val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
            check(process.waitFor() == 0) { "git ${arguments.joinToString(" ")} failed: $output" }
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { PROJECT }
            registry.add("ilgaemi.projects[0].root") { projectRoot.toString() }
            registry.add("ilgaemi.projects[0].vault") { projectRoot.resolve("vault").toString() }
        }
    }
}
