package io.github.kitoha.ilgaemi.ingest

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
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
import java.time.Duration
import java.util.UUID

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class StopGateTest {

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
        git("symbolic-ref", "HEAD", "refs/heads/main")
        Files.list(vault.resolve("업무")).use { files -> files.forEach(Files::delete) }
        listOf("task_transitions", "task_deps", "tasks", "verifications", "events", "sessions").forEach {
            jdbcClient.sql("delete from $it").update()
        }
        Files.writeString(fastStatus, "0")
        Files.writeString(fullStatus, "0")
        Files.writeString(testCount, "5")
        Files.deleteIfExists(runLog)
        Files.writeString(repository.resolve("work.txt"), UUID.randomUUID().toString())
    }

    @Test
    fun `a failing fast check blocks the stop of a linked task in progress`() {
        writeTask("T20", "진행 중")
        val session = startSession("T20")
        Files.writeString(fastStatus, "1")

        val decision = stop(session)

        assertThat(decision["decision"].stringValue()).isEqualTo("block")
        assertThat(decision["reason"].stringValue()).contains("T20").contains("빠른 검증").contains("1/3")
        assertThat(runs()).containsExactly("fast")
        assertThat(stopBlocks(session)).isEqualTo(1)
    }

    @Test
    fun `a passing fast check lets the ant stop`() {
        writeTask("T20", "진행 중")
        val session = startSession("T20")

        assertThat(stop(session).isEmpty).isTrue()
        assertThat(runs()).containsExactly("fast")
        assertThat(stopBlocks(session)).isZero()
    }

    @Test
    fun `a missing record blocks before running any check`() {
        writeTask("T20", "진행 중", withRecord = false)
        val session = startSession("T20")

        val decision = stop(session)

        assertThat(decision["decision"].stringValue()).isEqualTo("block")
        assertThat(decision["reason"].stringValue()).contains("퇴근 기록")
        assertThat(runs()).isEmpty()
    }

    @Test
    fun `the gate does not run unless all four conditions hold`() {
        Files.writeString(fastStatus, "1")
        writeTask("T20", "진행 중")
        writeTask("T21", "리뷰 대기")
        val unlinked = startSession(null)
        val reviewing = startSession("T21")
        val looping = startSession("T20")

        assertThat(stop(unlinked).isEmpty).isTrue()
        assertThat(stop(reviewing).isEmpty).isTrue()
        assertThat(stop(looping, stopHookActive = true).isEmpty).isTrue()
        assertThat(runs()).isEmpty()
    }

    @Test
    fun `after three blocks the stop goes through and a new prompt resets the count`() {
        writeTask("T20", "진행 중")
        val session = startSession("T20")
        Files.writeString(fastStatus, "1")

        val blocks = (1..3).map { stop(session)["decision"]?.stringValue() }
        val fourth = stop(session)

        assertThat(blocks).containsOnly("block")
        assertThat(fourth.isEmpty).isTrue()
        assertThat(runs()).hasSize(3)
        assertThat(jdbcClient.sql("select grade from verifications").query(String::class.java).list()).containsOnly("failed")

        hook("UserPromptSubmit", session, """"prompt":"다시 해 봐"""")
        Files.writeString(repository.resolve("work.txt"), "changed")

        assertThat(stop(session)["decision"].stringValue()).isEqualTo("block")
        assertThat(stopBlocks(session)).isEqualTo(1)
    }

    @Test
    fun `done answers at once and a passing full check moves the task to review`() {
        git("symbolic-ref", "HEAD", "refs/heads/ilgaemi/T20")
        writeTask("T20", "진행 중")
        startSession("T20", cwd = repository.resolve("server"))

        val response = ant("T20", "done")

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(json(response)["state"].stringValue()).isEqualTo("진행 중")
        awaitState("T20", "리뷰 대기")
        val detail = detail("T20")
        assertThat(detail["verifications"].items().map { it["kind"].stringValue() to it["grade"].stringValue() }).contains("full" to "verified")
        assertThat(runs()).containsExactly("full $repository")
    }

    @Test
    fun `done without a session or a task worktree is refused and the project root is not verified`() {
        writeTask("T20", "진행 중")

        val response = ant("T20", "done")

        assertThat(response.statusCode()).isEqualTo(409)
        assertThat(json(response)["type"].stringValue()).isEqualTo("/problems/verification-folder-not-found")
        Thread.sleep(500)
        assertThat(stateOf("T20")).isEqualTo("진행 중")
        assertThat(runs()).isEmpty()
    }

    @Test
    fun `done without a session verifies the worktree on the task branch`() {
        writeTask("T20", "진행 중")
        val worktree = scratch.resolve("worktrees/T20")
        git("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "init")
        git("worktree", "add", "-q", "-b", "ilgaemi/T20", worktree.toString())

        val response = ant("T20", "done")

        assertThat(response.statusCode()).isEqualTo(200)
        awaitState("T20", "리뷰 대기")
        assertThat(runs()).containsExactly("full ${worktree.toRealPath()}")
        git("worktree", "remove", "--force", worktree.toString())
        git("branch", "-q", "-D", "ilgaemi/T20")
    }

    @Test
    fun `a failing full check keeps the task in progress and records the failure`() {
        git("symbolic-ref", "HEAD", "refs/heads/ilgaemi/T20")
        writeTask("T20", "진행 중")
        startSession("T20")
        Files.writeString(fullStatus, "2")

        ant("T20", "done")

        await().atMost(Duration.ofSeconds(10)).until { gradesOf("T20").isNotEmpty() }
        assertThat(gradesOf("T20")).containsExactly("failed")
        Thread.sleep(300)
        assertThat(stateOf("T20")).isEqualTo("진행 중")
    }

    @Test
    fun `fewer tests reach review with the reason and approving makes the new baseline`() {
        git("symbolic-ref", "HEAD", "refs/heads/ilgaemi/T20")
        writeTask("T20", "진행 중")
        startSession("T20")
        ant("T20", "done")
        awaitState("T20", "리뷰 대기")
        postDirector("/api/tasks/T20/reject", """{"reason":"한 번 더"}""")
        ant("T20", "claim")
        Files.writeString(testCount, "3")
        Files.writeString(repository.resolve("work.txt"), "tests removed on purpose")

        ant("T20", "done")
        awaitState("T20", "리뷰 대기")
        val reason = detail("T20")["transitions"].items().mapNotNull { it["reason"]?.takeIf(JsonNode::isString)?.stringValue() }.first { it.contains("근거 부족") }
        val approved = postDirector("/api/tasks/T20/approve", null)

        assertThat(reason).contains("5").contains("3").contains("승인")
        assertThat(approved.statusCode()).isEqualTo(200)
        val latest = jdbcClient.sql(
            "select grade, test_count from verifications where task_id = 'T20' and kind = 'full' order by finished_at desc, id desc limit 1",
        ).query().singleRow()
        assertThat(latest["grade"]).isEqualTo("verified")
        assertThat(latest["test_count"]).isEqualTo(3)
    }

    @Test
    fun `a task whose tree already passed for another task still gets its own record`() {
        git("symbolic-ref", "HEAD", "refs/heads/ilgaemi/T20")
        writeTask("T20", "진행 중")
        writeTask("T21", "진행 중")
        startSession("T20")
        startSession("T21")
        ant("T20", "done")
        awaitState("T20", "리뷰 대기")
        git("symbolic-ref", "HEAD", "refs/heads/ilgaemi/T21")

        ant("T21", "done")

        awaitState("T21", "리뷰 대기")
        assertThat(runs()).hasSize(1)
        assertThat(detail("T21")["verifications"].items().map { it["grade"].stringValue() }).containsExactly("verified")
    }

    private fun startSession(task: String?, cwd: Path = repository): String {
        val session = UUID.randomUUID().toString()
        hook("SessionStart", session, """"source":"startup"""", task = task, cwd = cwd)
        return session
    }

    private fun stop(session: String, stopHookActive: Boolean = false): JsonNode =
        objectMapper.readTree(hook("Stop", session, """"stop_hook_active":$stopHookActive""").body())

    private fun hook(event: String, session: String, extra: String, task: String? = null, cwd: Path = repository): HttpResponse<String> {
        val body = """{"session_id":"$session","cwd":"$cwd","hook_event_name":"$event",$extra}"""
        val request = HttpRequest.newBuilder(uri("/hooks/$event"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $token")
            .apply { task?.let { header("X-Ilgaemi-Task", it) } }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        assertThat(response.statusCode()).isEqualTo(200)
        return response
    }

    private fun ant(task: String, action: String): HttpResponse<String> =
        httpClient.send(
            HttpRequest.newBuilder(uri("/api/ant/tasks/$task/$action"))
                .header("Authorization", "Bearer $token")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private fun postDirector(path: String, json: String?): HttpResponse<String> =
        httpClient.send(
            HttpRequest.newBuilder(uri(path))
                .asDirector(port, ilgaemiHome)
                .header("Content-Type", "application/json")
                .POST(json?.let(HttpRequest.BodyPublishers::ofString) ?: HttpRequest.BodyPublishers.noBody())
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )

    private fun detail(task: String): JsonNode {
        val response = httpClient.send(
            HttpRequest.newBuilder(uri("/api/tasks/$task")).asDirector(port, ilgaemiHome).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(response.statusCode()).isEqualTo(200)
        return json(response)
    }

    private fun awaitState(task: String, state: String) {
        await().atMost(Duration.ofSeconds(15)).until { stateOf(task) == state }
    }

    private fun gradesOf(task: String): List<String> =
        jdbcClient.sql("select grade from verifications where task_id = :task and finished_at is not null")
            .param("task", task)
            .query { rs, _ -> rs.getString("grade") }
            .list()

    private fun stopBlocks(session: String): Int =
        jdbcClient.sql("select stop_blocks from sessions where id = :id").param("id", session).query(Int::class.java).single()

    private fun runs(): List<String> = if (Files.exists(runLog)) Files.readAllLines(runLog) else emptyList()

    private fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }

    private fun json(response: HttpResponse<String>): JsonNode = objectMapper.readTree(response.body())

    private fun uri(path: String): URI = URI.create("http://127.0.0.1:$port$path")

    private fun writeTask(id: String, state: String, withRecord: Boolean = true) {
        val record = if (withRecord) "\n## 해결\n- 관문을 만들었다\n- 확인: ./gradlew test 통과\n" else ""
        Files.writeString(
            vault.resolve("업무/$id-업무.md"),
            "---\nid: $id\nschema: 1\nstate: $state\nrole: 백엔드\ndeps: []\n---\n\n# $id 업무\n\n## 문제\n- 문제\n$record",
        )
    }

    private fun stateOf(id: String): String =
        Regex("(?m)^state: (.*)$").find(Files.readString(vault.resolve("업무/$id-업무.md")))!!.groupValues[1]

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-stop-gate-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val repository: Path = Files.createDirectories(scratch.resolve("alpha"))
        private val vault: Path = Files.createDirectories(repository.resolve("vault/업무")).parent
        private val runLog: Path = scratch.resolve("runs.log")
        private val fastStatus: Path = scratch.resolve("fast-status")
        private val fullStatus: Path = scratch.resolve("full-status")
        private val testCount: Path = scratch.resolve("test-count")

        init {
            Files.createDirectories(repository.resolve("server"))
            Files.writeString(repository.resolve(".gitignore"), "build/\nvault/\n")
            git("init", "-q")
        }

        private fun git(vararg args: String) {
            val process = ProcessBuilder(listOf("git") + args).directory(repository.toFile()).redirectErrorStream(true).start()
            check(process.waitFor() == 0) { process.inputStream.readAllBytes().toString(Charsets.UTF_8) }
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            val fast = "echo fast >> '$runLog'; exit \$(cat '$fastStatus')"
            val full = "echo \"full \$(pwd)\" >> '$runLog'; mkdir -p build/test-results/test; " +
                "echo \"<testsuite tests=\\\"\$(cat '$testCount')\\\"/>\" > build/test-results/test/TEST-a.xml; exit \$(cat '$fullStatus')"
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.claude-settings") { scratch.resolve("claude/settings.json").toString() }
            registry.add("ilgaemi.config-file") { scratch.resolve("config.yml").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { repository.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
            registry.add("ilgaemi.projects[0].verify.fast[0]") { "sh" }
            registry.add("ilgaemi.projects[0].verify.fast[1]") { "-c" }
            registry.add("ilgaemi.projects[0].verify.fast[2]") { fast }
            registry.add("ilgaemi.projects[0].verify.full[0]") { "sh" }
            registry.add("ilgaemi.projects[0].verify.full[1]") { "-c" }
            registry.add("ilgaemi.projects[0].verify.full[2]") { full }
        }
    }
}
