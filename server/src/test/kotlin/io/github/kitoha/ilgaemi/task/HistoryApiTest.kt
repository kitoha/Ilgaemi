package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.TaskFixtures
import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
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
import java.time.Duration
import java.time.Instant
import kotlin.io.path.deleteRecursively

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class HistoryApiTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    private val now: Instant = Instant.now()

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun reset() {
        vault.resolve("업무").deleteRecursively()
        Files.createDirectories(vault.resolve("업무"))
        listOf("task_transitions", "verifications").forEach { jdbcClient.sql("delete from $it").update() }
    }

    @Test
    fun `entries come newest first and only within the days asked`() {
        writeTask("T01", "리뷰 대기")
        transition("T01", "할 일", "진행 중", "ant", ago(Duration.ofDays(10)))
        transition("T01", "진행 중", "리뷰 대기", "system", ago(Duration.ofDays(3)))
        transition("T01", "리뷰 대기", "완료", "director", ago(Duration.ofHours(1)))

        val week = history("")
        assertThat(week["days"].intValue()).isEqualTo(7)
        assertThat(week["items"].items().map { it["to"].stringValue() }).containsExactly("완료", "리뷰 대기")

        val all = history("?days=30")
        assertThat(all["items"].items()).hasSize(3)
        assertThat(history("?days=1")["items"].items()).hasSize(1)
    }

    @Test
    fun `an item names who did it, the task, the states and what was written`() {
        writeTask("T09", "리뷰 대기", role = "백엔드", record = "with-commit")
        transition("T09", "진행 중", "리뷰 대기", "system", ago(Duration.ofHours(2)))

        val item = history("")["items"][0]

        assertThat(item["taskId"].stringValue()).isEqualTo("T09")
        assertThat(item["taskTitle"].stringValue()).isEqualTo("T09 업무")
        assertThat(item["actor"].stringValue()).isEqualTo("system")
        assertThat(item["role"].stringValue()).isEqualTo("백엔드")
        assertThat(item["from"].stringValue()).isEqualTo("진행 중")
        assertThat(item["kind"].stringValue()).isEqualTo("review")
        assertThat(item["commit"].stringValue()).isEqualTo("a1b2c3d")
        assertThat(item["lines"].items().map { it["label"].stringValue() to it["text"].stringValue() }).containsExactly(
            "해결" to "events와 sessions를 한 트랜잭션으로 묶어 저장",
            "확인" to "고정 파일 6개 재생 계약 테스트 통과",
        )
    }

    @Test
    fun `question, blocked, reject and approval carry their reason as the summary line`() {
        writeTask("T12", "질문 있음")
        writeTask("T30", "막힘")
        writeTask("T31", "할 일")
        writeTask("T08", "완료")
        transition("T12", "할 일", "질문 있음", "ant", ago(Duration.ofHours(4)), "경계 검사를 어떻게 할까요?")
        transition("T30", "진행 중", "막힘", "system", ago(Duration.ofHours(3)), "write-tree가 실패해요")
        transition("T31", "리뷰 대기", "할 일", "director", ago(Duration.ofHours(2)), "테스트가 없어요")
        transition("T08", "리뷰 대기", "완료", "director", ago(Duration.ofHours(1)), "그대로 승인")

        val byTask = history("")["items"].items().associateBy { it["taskId"].stringValue() }

        assertThat(byTask.getValue("T12")["kind"].stringValue()).isEqualTo("question")
        assertThat(byTask.getValue("T12")["lines"][0]["label"].stringValue()).isEqualTo("질문")
        assertThat(byTask.getValue("T12")["lines"][0]["text"].stringValue()).isEqualTo("경계 검사를 어떻게 할까요?")
        assertThat(byTask.getValue("T30")["lines"][0]["label"].stringValue()).isEqualTo("문제")
        assertThat(byTask.getValue("T31")["kind"].stringValue()).isEqualTo("rejected")
        assertThat(byTask.getValue("T31")["lines"][0]["label"].stringValue()).isEqualTo("반려")
        assertThat(byTask.getValue("T08")["kind"].stringValue()).isEqualTo("approved")
        assertThat(byTask.getValue("T08")["lines"][0]["label"].stringValue()).isEqualTo("승인")
    }

    @Test
    fun `rejecting a task under review shows up in the history with its reason`() {
        writeTask("T11", "리뷰 대기")
        val reject = httpClient.send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/tasks/T11/reject?project=alpha"))
                .asDirector(port, ilgaemiHome)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("""{"reason":"실패 경로 테스트가 없어요"}"""))
                .build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(reject.statusCode()).describedAs(reject.body()).isEqualTo(200)

        val item = history("")["items"][0]

        assertThat(item["from"].stringValue()).isEqualTo("리뷰 대기")
        assertThat(item["to"].stringValue()).isEqualTo("할 일")
        assertThat(item["kind"].stringValue()).isEqualTo("rejected")
        assertThat(item["lines"].items().map { it["label"].stringValue() to it["text"].stringValue() })
            .containsExactly("반려" to "실패 경로 테스트가 없어요")
    }

    @Test
    fun `the grade comes from the latest run finished before the transition, with its reason`() {
        writeTask("T11", "리뷰 대기")
        writeTask("T30", "막힘")
        transition("T11", "진행 중", "리뷰 대기", "system", ago(Duration.ofHours(2)))
        transition("T30", "진행 중", "막힘", "system", ago(Duration.ofHours(2)))
        verification("v1", "T11", "verified", ago(Duration.ofHours(5)))
        verification("v2", "T11", "insufficient", ago(Duration.ofHours(3)), "건너뛴 테스트가 1개 늘었어요\nBUILD")
        verification("v3", "T11", "failed", ago(Duration.ofMinutes(10)))
        verification("v4", "T30", "failed", ago(Duration.ofHours(3)))

        val byTask = history("")["items"].items().associateBy { it["taskId"].stringValue() }

        assertThat(byTask.getValue("T11")["grade"].stringValue()).isEqualTo("insufficient")
        assertThat(byTask.getValue("T11")["gradeReason"].stringValue()).isEqualTo("건너뛴 테스트가 1개 늘었어요")
        assertThat(byTask.getValue("T30")["grade"].isNull).isTrue()
        assertThat(byTask.getValue("T30")["gradeReason"].isNull).isTrue()
    }

    @Test
    fun `a blocked entry after a reject does not borrow the older verified run and stays under failures`() {
        writeTask("T30", "막힘")
        verification("v1", "T30", "verified", ago(Duration.ofHours(5)))
        transition("T30", "진행 중", "리뷰 대기", "system", ago(Duration.ofHours(4)))
        transition("T30", "리뷰 대기", "할 일", "director", ago(Duration.ofHours(3)), "다시")
        transition("T30", "할 일", "진행 중", "ant", ago(Duration.ofHours(3).minusMinutes(1)))
        verification("v2", "T30", "failed", ago(Duration.ofHours(2)), kind = "fast")
        transition("T30", "진행 중", "막힘", "ant", ago(Duration.ofHours(1)), "빠른 검증이 계속 실패해요")

        val blocked = history("")["items"][0]
        val failures = history("?filter=failed")["items"].items()

        assertThat(blocked["to"].stringValue()).isEqualTo("막힘")
        assertThat(blocked["grade"].isNull).isTrue()
        assertThat(failures.map { it["to"].stringValue() }).containsExactly("막힘")
    }

    @Test
    fun `a fast run finished after the full check does not change the history grade`() {
        writeTask("T11", "리뷰 대기")
        transition("T11", "진행 중", "리뷰 대기", "system", ago(Duration.ofHours(2)))
        verification("v1", "T11", "insufficient", ago(Duration.ofHours(4)), "근거 부족")
        verification("v2", "T11", "verified", ago(Duration.ofHours(3)), kind = "fast")

        assertThat(history("")["items"][0]["grade"].stringValue()).isEqualTo("insufficient")
    }

    @Test
    fun `filters select entries and every filter has its count`() {
        listOf("T01", "T02", "T03", "T04", "T05").forEach { writeTask(it, "리뷰 대기") }
        transition("T01", "진행 중", "리뷰 대기", "system", ago(Duration.ofHours(9)))
        verification("v1", "T01", "verified", ago(Duration.ofHours(10)))
        transition("T02", "진행 중", "리뷰 대기", "system", ago(Duration.ofHours(8)))
        verification("v2", "T02", "insufficient", ago(Duration.ofHours(9)), "근거 부족")
        transition("T03", "진행 중", "막힘", "system", ago(Duration.ofHours(7)), "실패")
        verification("v3", "T03", "failed", ago(Duration.ofHours(8)))
        transition("T04", "리뷰 대기", "완료", "director", ago(Duration.ofHours(6)))
        transition("T05", "할 일", "진행 중", "ant", ago(Duration.ofHours(5)))

        assertThat(history("")["counts"].toMap()).isEqualTo(mapOf("all" to 5, "director" to 3, "failed" to 2, "approved" to 1))
        assertThat(ids(history("?filter=all"))).hasSize(5)
        assertThat(ids(history("?filter=director"))).containsExactly("T03", "T02", "T01")
        assertThat(ids(history("?filter=failed"))).containsExactly("T03", "T02")
        assertThat(ids(history("?filter=approved"))).containsExactly("T04")
        assertThat(history("?filter=failed")["counts"]["all"].intValue()).isEqualTo(5)
        assertThat(history("?filter=failed")["filter"].stringValue()).isEqualTo("failed")
    }

    @Test
    fun `only the latest review entry of a task reads the document record`() {
        writeTask("T09", "리뷰 대기", record = "retry")
        transition("T09", "진행 중", "리뷰 대기", "system", ago(Duration.ofHours(5)))
        transition("T09", "리뷰 대기", "할 일", "director", ago(Duration.ofHours(4)), "다시")
        transition("T09", "할 일", "진행 중", "ant", ago(Duration.ofHours(3)))
        transition("T09", "진행 중", "리뷰 대기", "system", ago(Duration.ofHours(1)))

        val items = history("")["items"].items()

        assertThat(items[0]["lines"].items()).hasSize(2)
        assertThat(items[0]["commit"].stringValue()).isEqualTo("bbbbbbb")
        assertThat(items[3]["lines"].items()).isEmpty()
        assertThat(items[3]["commit"].isNull).isTrue()
    }

    @Test
    fun `a transition of a task that left the vault still shows without a title`() {
        transition("T99", "진행 중", "리뷰 대기", "system", ago(Duration.ofHours(1)))

        val item = history("")["items"][0]

        assertThat(item["taskId"].stringValue()).isEqualTo("T99")
        assertThat(item["taskTitle"].isNull).isTrue()
    }

    @Test
    fun `bad parameters answer 400 and an unknown project 404`() {
        assertThat(get("/api/projects/alpha/history?filter=nope").statusCode()).isEqualTo(400)
        assertThat(get("/api/projects/alpha/history?days=0").statusCode()).isEqualTo(400)
        assertThat(get("/api/projects/alpha/history?days=abc").statusCode()).isEqualTo(400)
        assertThat(get("/api/projects/nope/history").statusCode()).isEqualTo(404)
    }

    @Test
    fun `other projects do not leak in`() {
        writeTask("T01", "완료")
        transition("T01", "리뷰 대기", "완료", "director", ago(Duration.ofHours(1)), project = "beta")

        assertThat(history("")["items"].items()).isEmpty()
    }

    private fun ids(history: JsonNode): List<String> = history["items"].items().map { it["taskId"].stringValue() }

    private fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }

    private fun JsonNode.toMap(): Map<String, Int> = propertyNames().asSequence().associateWith { get(it).intValue() }

    private fun ago(duration: Duration): Long = now.minus(duration).toEpochMilli()

    private fun history(query: String): JsonNode {
        val response = get("/api/projects/alpha/history$query")
        assertThat(response.statusCode()).isEqualTo(200)
        return objectMapper.readTree(response.body())
    }

    private fun get(path: String): HttpResponse<String> =
        httpClient.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).asDirector(port, ilgaemiHome).GET().build(), HttpResponse.BodyHandlers.ofString())

    private fun transition(task: String, from: String, to: String, actor: String, at: Long, reason: String? = null, project: String = "alpha") {
        jdbcClient.sql(
            "insert into task_transitions (project_id, task_id, from_state, to_state, actor, reason, at) values (:p, :t, :f, :to, :a, :r, :at)",
        ).param("p", project).param("t", task).param("f", from).param("to", to).param("a", actor).param("r", reason).param("at", at).update()
    }

    private fun verification(id: String, task: String, grade: String, finishedAt: Long, outputTail: String? = null, kind: String = "full") {
        jdbcClient.sql(
            """
            insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, grade, output_tail, started_at, finished_at)
            values (:id, 'alpha', :t, '/r', 'tree', :k, 'c', :g, :o, :s, :f)
            """.trimIndent(),
        ).param("id", id).param("t", task).param("g", grade).param("o", outputTail).param("s", finishedAt - 1).param("f", finishedAt).param("k", kind).update()
    }

    private fun writeTask(id: String, state: String, role: String = "백엔드", record: String? = null) {
        Files.writeString(
            vault.resolve("업무/$id-업무.md"),
            TaskFixtures.task(id, state, role, resolution = record),
        )
    }

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-history-api-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val vault: Path = Files.createDirectories(scratch.resolve("alpha/vault"))
        private val betaVault: Path = Files.createDirectories(scratch.resolve("beta/vault"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { vault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
            registry.add("ilgaemi.projects[1].name") { "beta" }
            registry.add("ilgaemi.projects[1].root") { betaVault.parent.toString() }
            registry.add("ilgaemi.projects[1].vault") { betaVault.toString() }
        }
    }
}
