package io.github.kitoha.ilgaemi.report

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import io.github.kitoha.ilgaemi.TaskFixtures
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.tuple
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
import tools.jackson.databind.node.ObjectNode
import java.io.BufferedReader
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ActivityApiTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    private val httpClient: HttpClient = HttpClient.newHttpClient()
    private val toolUses = AtomicInteger()

    @BeforeEach
    fun reset() {
        listOf("events", "sessions", "task_transitions", "verifications").forEach { jdbcClient.sql("delete from $it").update() }
        writeTask("T10", "진행 중")
        writeTask("T11", "진행 중")
        rebuildTaskCache()
    }

    @Test
    fun `an edited file becomes one line with its path inside the project`() {
        replay("post-tool-use-edit")

        val line = projectActivities().single()

        assertThat(line.text("kind")).isEqualTo("file")
        assertThat(line.text("text")).isEqualTo("src/notes.txt 고침")
        assertThat(line.text("taskId")).isEqualTo("T10")
        assertThat(line.text("taskTitle")).isNotBlank()
        assertThat(line.text("role")).isEqualTo("백엔드")
        assertThat(line["count"].intValue()).isEqualTo(1)
        assertThat(line["failed"].booleanValue()).isFalse()
    }

    @Test
    fun `a new file inside a task worktree is shown without the worktree folder`() {
        replay("post-tool-use-write")

        assertThat(projectActivities().single().text("text")).isEqualTo("docs/plan.md 새로 만듦")
    }

    @Test
    fun `a command shows what ran and its exit code`() {
        replay("post-tool-use-bash")

        val line = projectActivities().single()

        assertThat(line.text("kind")).isEqualTo("command")
        assertThat(line.text("text")).isEqualTo("명령 실행: echo hi && pwd · 종료 코드 0")
    }

    @Test
    fun `a failed command shows its exit code and is marked failed`() {
        replay("post-tool-use-failure-bash")

        val line = projectActivities().single()

        assertThat(line.text("text")).isEqualTo("명령 실패: ./gradlew test · 종료 코드 1")
        assertThat(line["failed"].booleanValue()).isTrue()
    }

    @Test
    fun `a commit shows its hash and subject instead of the command`() {
        replay("post-tool-use-git-commit")

        val line = projectActivities().single()

        assertThat(line.text("kind")).isEqualTo("commit")
        assertThat(line.text("text")).isEqualTo("커밋 0bef0a7 · feat: add activity feed")
    }

    @Test
    fun `clocking out is read from the command because it changes no state`() {
        replay("post-tool-use-ilgaemi-done")

        val line = projectActivities().single()

        assertThat(line.text("kind")).isEqualTo("clock-out")
        assertThat(line.text("text")).isEqualTo("퇴근 선언")
    }

    @Test
    fun `a question is told once, by the declaration rather than the command`() {
        declare("ask", "T10", "reason" to "어느 쪽으로 할까요?")
        replay("post-tool-use-ilgaemi-ask")

        val lines = projectActivities()

        assertThat(lines).extracting({ it.text("kind") }, { it.text("text") })
            .containsExactly(tuple("question", "질문: 어느 쪽으로 할까요?"))
    }

    @Test
    fun `waiting for another task becomes a line`() {
        writeTask("T12", "할 일")

        declare("wait", "T12", "on" to "T11")

        assertThat(projectActivities().single().text("text")).isEqualTo("선행 T11 완료를 기다려요")
    }

    @Test
    fun `check results become lines but the test count baseline does not`() {
        insertVerification("v1", "fast", "verified", exitCode = 0, output = "ok", at = 1_000)
        insertVerification("v2", "full", "failed", exitCode = 1, output = "boom", at = 2_000)
        insertVerification("v3", "full", "insufficient", exitCode = null, output = "검증 명령이 설정되지 않음\n", at = 3_000)
        insertVerification("v4", "full", "verified", exitCode = 0, output = "디렉터 승인으로 테스트 수 기준을 3개로 다시 잡음", at = 4_000)

        val lines = projectActivities()

        assertThat(lines).extracting({ it.text("text") }, { it["failed"].booleanValue() }).containsExactly(
            tuple("전체 검사 근거 부족 · 검증 명령이 설정되지 않음", false),
            tuple("전체 검사 실패 · 종료 코드 1", true),
            tuple("빠른 검사 통과", false),
        )
    }

    @Test
    fun `edits of the same file in a row are one line, even with reads in between`() {
        replay("post-tool-use-edit")
        replay("post-tool-use-read")
        replay("post-tool-use-edit")
        replay("post-tool-use-edit")

        val line = projectActivities().single()

        assertThat(line["count"].intValue()).isEqualTo(3)
    }

    @Test
    fun `another line of the same session ends the run of edits`() {
        replay("post-tool-use-edit")
        replay("post-tool-use-bash")
        replay("post-tool-use-edit")

        assertThat(projectActivities().map { it.text("kind") }).containsExactly("file", "command", "file")
    }

    @Test
    fun `parallel sessions do not break each other's run of edits`() {
        replay("post-tool-use-edit")
        replay("post-tool-use-bash", session = "other-session", task = "T11")
        replay("post-tool-use-edit")

        val lines = projectActivities()

        assertThat(lines).extracting({ it.text("kind") }, { it["count"].intValue() })
            .containsExactlyInAnyOrder(tuple("file", 2), tuple("command", 1))
    }

    @Test
    fun `sessions not linked to a task stay out of the project feed`() {
        replay("post-tool-use-edit")
        replay("post-tool-use-bash", session = "director-session", task = null)

        val lines = projectActivities()

        assertThat(lines.map { it.text("taskId") }).containsExactly("T10")
    }

    @Test
    fun `a task lists only its own activity`() {
        replay("post-tool-use-edit")
        replay("post-tool-use-bash", session = "other-session", task = "T11")

        val lines = activities("/api/tasks/T11/activities")

        assertThat(lines.map { it.text("taskId") }).containsExactly("T11")
    }

    @Test
    fun `the limit keeps the newest lines`() {
        replay("post-tool-use-edit")
        replay("post-tool-use-bash")

        assertThat(activities("/api/projects/alpha/activities?limit=1").map { it.text("kind") }).containsExactly("command")
    }

    @Test
    fun `unknown projects, unknown tasks and silly limits are refused`() {
        assertThat(get("/api/projects/nope/activities").statusCode()).isEqualTo(404)
        assertThat(get("/api/tasks/T99/activities").statusCode()).isEqualTo(404)
        assertThat(get("/api/projects/alpha/activities?limit=0").statusCode()).isEqualTo(400)
        assertThat(get("/api/projects/alpha/activities?limit=201").statusCode()).isEqualTo(400)
    }

    @Test
    fun `new lines are announced on the stream, tool calls without a line are not`() {
        openStream().use { stream ->
            replay("post-tool-use-read")
            replay("post-tool-use-edit")
            declare("ask", "T11", "reason" to "무엇부터 할까요?")

            val announced = stream.activityEvents(2)

            assertThat(announced.map { objectMapper.readTree(it)["projectId"].stringValue() }).containsExactly("alpha", "alpha")
            assertThat(stream.activityEventsWithin(500)).isEmpty()
        }
    }

    private fun replay(fixture: String, session: String = "session-10", task: String? = "T10") {
        val raw = TaskFixtures.resource("hooks/$fixture.json").replace(FIXTURE_CWD, root.toString())
        val body = objectMapper.readTree(raw) as ObjectNode
        body.put("session_id", session)
        if (body.has("tool_use_id")) body.put("tool_use_id", "toolu-${toolUses.incrementAndGet()}")
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/hooks/${body["hook_event_name"].stringValue()}"))
            .header("Authorization", "Bearer ${hookToken()}")
            .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
        if (task != null) request.header("X-Ilgaemi-Task", task)
        val response = httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())
        assertThat(response.statusCode()).isEqualTo(200)
        Thread.sleep(2)
    }

    private fun declare(action: String, task: String, field: Pair<String, String>) {
        val form = "${field.first}=${java.net.URLEncoder.encode(field.second, Charsets.UTF_8)}"
        val response = httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/ant/tasks/$task/$action"))
                .header("Authorization", "Bearer ${hookToken()}")
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString(form))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(response.statusCode()).isEqualTo(200)
        Thread.sleep(2)
    }

    private fun rebuildTaskCache() {
        val response = httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/admin/rebuild"))
                .asDirector(port, ilgaemiHome)
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(response.statusCode()).describedAs(response.body()).isBetween(200, 299)
    }

    private fun hookToken(): String = Files.readString(ilgaemiHome.resolve("hook-token")).trim()

    private fun projectActivities(): List<JsonNode> = activities("/api/projects/alpha/activities")

    private fun activities(path: String): List<JsonNode> {
        val response = get(path)
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(200)
        return objectMapper.readTree(response.body())["activities"].values().toList()
    }

    private fun get(path: String): HttpResponse<String> =
        httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).asDirector(port, ilgaemiHome).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private fun JsonNode.text(field: String): String? = this[field]?.takeIf(JsonNode::isString)?.stringValue()

    private fun insertVerification(id: String, kind: String, grade: String, exitCode: Int?, output: String, at: Long) {
        jdbcClient.sql(
            """
            insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash,
                                       grade, exit_code, output_tail, started_at, finished_at)
            values (:id, 'alpha', 'T10', '/work', 'tree', :kind, 'command', :grade, :exitCode, :output, :at, :at)
            """.trimIndent(),
        )
            .param("id", id)
            .param("kind", kind)
            .param("grade", grade)
            .param("exitCode", exitCode)
            .param("output", output)
            .param("at", at)
            .update()
    }

    private fun writeTask(id: String, state: String) {
        Files.writeString(vault.resolve("업무/$id-업무.md"), TaskFixtures.task(id, state))
    }

    private fun openStream(): EventStream {
        val response = httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/stream")).asDirector(port, ilgaemiHome).GET().build(),
            HttpResponse.BodyHandlers.ofInputStream(),
        )
        assertThat(response.statusCode()).isEqualTo(200)
        val stream = EventStream(response.body().bufferedReader())
        stream.awaitHello()
        return stream
    }

    private class EventStream(private val reader: BufferedReader) : AutoCloseable {

        private val events = LinkedBlockingQueue<Pair<String, String>>()
        private val pump = thread(isDaemon = true) {
            runCatching {
                var name = ""
                reader.lineSequence().forEach { line ->
                    if (line.startsWith("event:")) name = line.removePrefix("event:").trim()
                    if (line.startsWith("data:")) events.put(name to line.removePrefix("data:").trim())
                }
            }
        }

        fun awaitHello() {
            checkNotNull(events.poll(5, TimeUnit.SECONDS)) { "no hello" }
        }

        fun activityEvents(count: Int): List<String> = buildList {
            while (size < count) {
                val (name, data) = checkNotNull(events.poll(5, TimeUnit.SECONDS)) { "no activity event" }
                if (name == "activity.updated") add(data)
            }
        }

        fun activityEventsWithin(millis: Long): List<String> {
            Thread.sleep(millis)
            return generateSequence { events.poll() }.filter { it.first == "activity.updated" }.map { it.second }.toList()
        }

        override fun close() {
            runCatching { reader.close() }
            pump.interrupt()
        }
    }

    companion object {
        private const val FIXTURE_CWD = "/Users/dev/projects/hook-scratch"
        private val scratch: Path = Files.createTempDirectory("ilgaemi-activity-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val root: Path = Files.createDirectories(scratch.resolve("alpha"))
        private val vault: Path = Files.createDirectories(scratch.resolve("alpha/vault/업무")).parent

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { root.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
