package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import io.github.kitoha.ilgaemi.TaskFixtures
import io.github.kitoha.ilgaemi.task.internal.DoneVerification
import io.github.kitoha.ilgaemi.vault.Briefings
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.verify.VerificationRecords
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.charset.Charset
import java.nio.file.attribute.PosixFilePermissions
import java.util.concurrent.CompletableFuture
import java.time.LocalDate
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class VerdictApiTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Autowired
    lateinit var verificationRecords: VerificationRecords

    @Autowired
    lateinit var briefings: Briefings

    @MockitoBean
    lateinit var doneVerification: DoneVerification

    private val httpClient: HttpClient = HttpClient.newHttpClient()
    private val today: String get() = LocalDate.now().toString()

    @BeforeEach
    @OptIn(ExperimentalPathApi::class)
    fun reset() {
        vault.resolve("업무").deleteRecursively()
        Files.createDirectories(vault.resolve("업무"))
        Files.deleteIfExists(vault.resolve(OVERVIEW))
        listOf("task_transitions", "task_deps", "tasks", "verifications", "sessions").forEach {
            jdbcClient.sql("delete from $it").update()
        }
    }

    @Test
    fun `the card gathers the record, the changed areas, the evidence and whether it can be approved`() {
        writeTask("review-task")
        val repo = taskRepository()
        change(repo, "server/src/main/Hook.kt", "server/src/test/HookTest.kt", "web/src/hook.ts", "README.md")
        verified(repo, testCount = 214)

        val card = getJson("/api/tasks/T20/verdict-card")

        assertThat(card["task"]["id"].stringValue()).isEqualTo("T20")
        assertThat(card["task"]["title"].stringValue()).isEqualTo("훅 수신")
        assertThat(card["solutions"].items().map { it["text"].stringValue() to it["commit"].asStringOrNull() }).containsExactly(
            "events와 sessions를 한 트랜잭션으로 묶어 저장" to "a1b2c3d",
            "실패한 훅은 로그만 남기고 200으로 답한다" to null,
        )
        assertThat(card["confirmations"].items().map { it.stringValue() }).containsExactly("고정 파일 6개 재생 계약 테스트 통과")
        assertThat(card["review"].items().map { it.stringValue() })
            .containsExactly("검토 개미: 발송 실패 시 재시도가 없음을 확인. 다음 업무로 남김")
        assertThat(card["next"].items().map { it["text"].stringValue() }).containsExactly("실패한 알림 재발송", "훅 응답 시간 측정")
        assertThat(card["changes"]["areas"].items().map { it["path"].stringValue() to it["files"].intValue() }).containsExactly(
            "server/src" to 2,
            "." to 1,
            "web/src" to 1,
        )
        assertThat(card["changes"]["total"].intValue()).isEqualTo(4)
        assertThat(card["changes"]["problem"].isNull).isTrue()
        assertThat(card["evidence"]["grade"].stringValue()).isEqualTo("verified")
        assertThat(card["evidence"]["testCount"].intValue()).isEqualTo(214)
        assertThat(card["evidence"]["treeSame"].booleanValue()).isTrue()
        assertThat(card["evidence"]["verifiedTree"].stringValue()).isEqualTo(card["evidence"]["currentTree"].stringValue())
        assertThat(card["approvable"].booleanValue()).isTrue()
        assertThat(card["blockedReason"].isNull).isTrue()
    }

    @Test
    fun `a card without review, remaining work or a check says so and cannot be approved`() {
        writeTask("bare-task")
        taskRepository()

        val card = getJson("/api/tasks/T20/verdict-card")

        assertThat(card["review"].isNull).isTrue()
        assertThat(card["next"].isEmpty).isTrue()
        assertThat(card["changes"]["areas"].isEmpty).isTrue()
        assertThat(card["changes"]["total"].intValue()).isEqualTo(0)
        assertThat(card["evidence"]["grade"].isNull).isTrue()
        assertThat(card["evidence"]["treeSame"].booleanValue()).isFalse()
        assertThat(card["approvable"].booleanValue()).isFalse()
        assertThat(card["blockedReason"].stringValue()).contains("아직 검증하지 않았어요")
    }

    @Test
    fun `a card whose task folder cannot be read explains why the changes are missing`() {
        writeTask("bare-task")

        val card = getJson("/api/tasks/T20/verdict-card")

        assertThat(card["changes"]["areas"].isEmpty).isTrue()
        assertThat(card["changes"]["problem"].stringValue()).contains("저장소를 읽지 못했어요")
        assertThat(card["approvable"].booleanValue()).isFalse()
    }

    @Test
    fun `a card for a task that is not waiting for a verdict cannot be approved`() {
        writeTask("bare-task", state = "진행 중")

        val card = getJson("/api/tasks/T20/verdict-card")

        assertThat(card["approvable"].booleanValue()).isFalse()
        assertThat(card["blockedReason"].stringValue()).contains("판정 대기가 아니에요")
    }

    @Test
    fun `approval records the verdict and leaves the repository as it was`() {
        writeTask("review-task")
        val repo = taskRepository()
        change(repo, "server/src/main/Hook.kt")
        verified(repo)
        val before = repositoryState(repo)

        val approved = postJson("/api/tasks/T20/approve", "")

        assertThat(approved.statusCode()).isEqualTo(200)
        assertThat(json(approved)["task"]["state"].stringValue()).isEqualTo("완료")
        assertThat(repositoryState(repo)).isEqualTo(before)
        assertThat(transitions()).containsExactly("리뷰 대기→완료 director")
    }

    @Test
    fun `sending back for fixes keeps a dated memo under the verdict heading and the next briefing reads it first`() {
        writeTask("review-task")

        val first = postJson("/api/tasks/T20/reject", """{"reason":"재시도 테스트가 없어요","category":"test-missing"}""")
        moveBackToReview()
        postJson("/api/tasks/T20/reject", """{"reason":"재시도 간격을\n설정으로 빼 주세요"}""")

        assertThat(first.statusCode()).isEqualTo(200)
        assertThat(json(first)["task"]["state"].stringValue()).isEqualTo("할 일")
        val document = Files.readString(taskDocument())
        assertThat(document).endsWith(
            "## 판정\n" +
                "- $today 고쳐 오기: 재시도 테스트가 없어요\n" +
                "  분류: 테스트 부족\n" +
                "- $today 고쳐 오기: 재시도 간격을\n" +
                "  설정으로 빼 주세요\n",
        )
        val briefing = briefings.compose("alpha", TaskId.of("T20"), "startup")!!.text
        assertThat(briefing.indexOf("$today 고쳐 오기: 재시도 간격을")).isLessThan(briefing.indexOf("## 문제"))
        assertThat(Files.exists(vault.resolve(OVERVIEW))).isFalse()
    }

    @Test
    fun `a memo with an unclosed code block is closed so later sections stay out of the verdict`() {
        writeTask("review-task")

        postJson("/api/tasks/T20/reject", """{"reason":"로그를 보면\n```\nretry 0\n## 재시도 없음"}""")
        Files.writeString(taskDocument(), Files.readString(taskDocument()) + "\n## 해결\n- 재시도를 넣었어요\n")

        val document = Files.readString(taskDocument())
        assertThat(document).contains("- $today 고쳐 오기: 로그를 보면\n  ```\n  retry 0\n  ## 재시도 없음\n  ```\n")
        val briefing = briefings.compose("alpha", TaskId.of("T20"), "startup")!!.text
        assertThat(briefing.indexOf("retry 0")).isLessThan(briefing.indexOf("## 문제"))
        assertThat(briefing.indexOf("재시도를 넣었어요")).isGreaterThan(briefing.indexOf("## 문제"))
    }

    @Test
    fun `a memo that starts with a code block keeps the whole block on its own lines`() {
        writeTask("review-task")

        postJson("/api/tasks/T20/reject", """{"reason":"```\n## 로그\n```"}""")

        assertThat(Files.readString(taskDocument())).endsWith("## 판정\n- $today 고쳐 오기:\n  ```\n  ## 로그\n  ```\n")
    }

    @Test
    fun `a director memo with an unclosed code block is closed before the next section of the overview`() {
        writeTask("review-task")
        Files.writeString(vault.resolve(OVERVIEW), TaskFixtures.document("verdict/overview"))

        postJson("/api/tasks/T20/redirect", """{"reason":"이 설정은 빼요\n~~~\nretry: 0"}""")

        assertThat(Files.readString(vault.resolve(OVERVIEW)))
            .contains("- $today · T20 훅 수신: 이 설정은 빼요\n  ~~~\n  retry: 0\n  ~~~\n")
    }

    @Test
    fun `redirecting sends the task back and adds the memo to the director memos of the overview`() {
        writeTask("review-task")
        Files.writeString(vault.resolve(OVERVIEW), TaskFixtures.document("verdict/overview"))

        val redirected = postJson("/api/tasks/T20/redirect", """{"reason":"훅은 실패해도 Claude를 막지 않는다","category":"design-mismatch"}""")

        assertThat(redirected.statusCode()).isEqualTo(200)
        assertThat(json(redirected)["task"]["state"].stringValue()).isEqualTo("할 일")
        assertThat(Files.readString(taskDocument())).endsWith(
            "## 판정\n- $today 방향 고치기: 훅은 실패해도 Claude를 막지 않는다\n  분류: 설계와 다름\n",
        )
        assertThat(Files.readString(vault.resolve(OVERVIEW))).isEqualTo(
            TaskFixtures.document("verdict/overview").replace(
                "- 2026-12-01 · T05 CI: 빌드는 한 번만 돌린다\n",
                "- 2026-12-01 · T05 CI: 빌드는 한 번만 돌린다\n- $today · T20 훅 수신: 훅은 실패해도 Claude를 막지 않는다\n",
            ),
        )
        assertThat(briefings.compose("alpha", null, "startup")!!.text).contains("$today · T20 훅 수신: 훅은 실패해도 Claude를 막지 않는다")
    }

    @Test
    fun `redirecting adds a director memo section when the overview has none or does not exist`() {
        writeTask("review-task")
        Files.writeString(vault.resolve(OVERVIEW), TaskFixtures.document("verdict/overview-without-memo"))

        postJson("/api/tasks/T20/redirect", """{"reason":"범위를 줄인다"}""")

        assertThat(Files.readString(vault.resolve(OVERVIEW))).isEqualTo(
            TaskFixtures.document("verdict/overview-without-memo") + "\n## 디렉터 메모\n\n- $today · T20 훅 수신: 범위를 줄인다\n",
        )

        Files.delete(vault.resolve(OVERVIEW))
        moveBackToReview()
        postJson("/api/tasks/T20/redirect", """{"reason":"한 줄 설치를 먼저"}""")

        assertThat(Files.readString(vault.resolve(OVERVIEW))).isEqualTo("## 디렉터 메모\n\n- $today · T20 훅 수신: 한 줄 설치를 먼저\n")
    }

    @Test
    fun `redirecting needs a memo and a task waiting for a verdict, and leaves the overview alone otherwise`() {
        writeTask("review-task", state = "진행 중")
        Files.writeString(vault.resolve(OVERVIEW), TaskFixtures.document("verdict/overview"))

        assertProblem(postJson("/api/tasks/T20/redirect", """{"reason":"방향"}"""), 409, "/problems/invalid-transition")
        writeTask("review-task")
        assertProblem(postJson("/api/tasks/T20/redirect", """{"category":"design-mismatch"}"""), 400, "/problems/invalid-request")

        assertThat(Files.readString(vault.resolve(OVERVIEW))).isEqualTo(TaskFixtures.document("verdict/overview"))
        assertThat(Files.readString(taskDocument())).doesNotContain("## 판정")
    }

    @Test
    fun `the card reads bold and checkbox confirmations the way the stop gate does`() {
        writeTask("styled-record")

        val card = getJson("/api/tasks/T20/verdict-card")

        assertThat(card["confirmations"].items().map { it.stringValue() }).containsExactly(
            "고정 파일 6개 재생 계약 테스트 통과",
            "`./gradlew test` 통과",
            "훅 서버를 내린 채 세션을 열어 봄",
        )
        assertThat(card["solutions"].items().map { it["text"].stringValue() }).containsExactly("events와 sessions를 한 트랜잭션으로 묶어 저장")
    }

    @Test
    fun `redirecting the same task at once leaves one director memo`() {
        writeTask("review-task")
        Files.writeString(vault.resolve(OVERVIEW), TaskFixtures.document("verdict/overview"))

        val responses = (1..3).map { index ->
            CompletableFuture.supplyAsync { postJson("/api/tasks/T20/redirect", """{"reason":"동시에 누름 $index"}""") }
        }.map { it.join() }

        assertThat(responses.map { it.statusCode() }.sorted()).containsExactly(200, 409, 409)
        assertThat(Regex("동시에 누름").findAll(Files.readString(vault.resolve(OVERVIEW))).count()).isEqualTo(1)
    }

    @Test
    fun `redirecting leaves the overview alone when the task cannot be saved`() {
        writeTask("review-task")
        Files.writeString(vault.resolve(OVERVIEW), TaskFixtures.document("verdict/overview"))
        val tasks = vault.resolve("업무")
        Files.setPosixFilePermissions(tasks, PosixFilePermissions.fromString("r-xr-xr-x"))
        val response = try {
            postJson("/api/tasks/T20/redirect", """{"reason":"저장 실패"}""")
        } finally {
            Files.setPosixFilePermissions(tasks, PosixFilePermissions.fromString("rwxr-xr-x"))
        }

        assertThat(response.statusCode()).isGreaterThanOrEqualTo(400)
        assertThat(Files.readString(vault.resolve(OVERVIEW))).isEqualTo(TaskFixtures.document("verdict/overview"))
        assertThat(stateOf()).isEqualTo("리뷰 대기")
    }

    @Test
    fun `redirecting tells the director when the task moved but the director memo could not be written`() {
        writeTask("review-task")
        Files.writeString(vault.resolve(OVERVIEW), TaskFixtures.document("verdict/overview"))
        Files.setPosixFilePermissions(vault, PosixFilePermissions.fromString("r-xr-xr-x"))
        val response = try {
            postJson("/api/tasks/T20/redirect", """{"reason":"메모 실패"}""")
        } finally {
            Files.setPosixFilePermissions(vault, PosixFilePermissions.fromString("rwxr-xr-x"))
        }

        assertProblem(response, 500, "/problems/director-memo-not-saved")
        assertThat(json(response)["detail"].stringValue()).contains("할 일로 돌렸지만")
        assertThat(stateOf()).isEqualTo("할 일")
        assertThat(Files.readString(taskDocument())).contains("방향 고치기: 메모 실패")
        assertThat(Files.readString(vault.resolve(OVERVIEW))).isEqualTo(TaskFixtures.document("verdict/overview"))
    }

    @Test
    fun `a direction document that is not utf-8 is refused before anything changes`() {
        writeTask("review-task")
        val original = TaskFixtures.document("verdict/overview").toByteArray(Charsets.UTF_8) + "옛 메모\n".toByteArray(Charset.forName("MS949"))
        Files.write(vault.resolve(OVERVIEW), original)

        val response = postJson("/api/tasks/T20/redirect", """{"reason":"인코딩"}""")

        assertProblem(response, 409, "/problems/direction-document-unreadable")
        assertThat(Files.readAllBytes(vault.resolve(OVERVIEW))).isEqualTo(original)
        assertThat(stateOf()).isEqualTo("리뷰 대기")
    }

    @Test
    fun `a remaining step becomes a new task through the new task api and the task being judged stays`() {
        writeTask("review-task")
        val draft = getJson("/api/tasks/T20/verdict-card")["next"].items().first()

        val created = postJson(
            "/api/projects/alpha/tasks",
            objectMapper.writeValueAsString(mapOf("title" to draft["title"].stringValue(), "description" to draft["description"].stringValue())),
        )

        assertThat(created.statusCode()).isEqualTo(201)
        val newTask = json(created)["task"]
        assertThat(newTask["title"].stringValue()).isEqualTo("실패한 알림 재발송")
        assertThat(Files.readString(vault.resolve(newTask["docPath"].stringValue()))).contains("T20 훅 수신에서 남긴 일이에요.")
        assertThat(getJson("/api/tasks/T20")["task"]["state"].stringValue()).isEqualTo("리뷰 대기")
    }

    @Test
    fun `a long remaining step keeps its whole text in the description`() {
        val longStep = "가".repeat(250)
        writeTask("bare-task", addition = "## 다음\n- [ ] $longStep\n")

        val draft = getJson("/api/tasks/T20/verdict-card")["next"].items().single()

        assertThat(draft["text"].stringValue()).isEqualTo(longStep)
        assertThat(draft["title"].stringValue()).hasSize(200).endsWith("…")
        assertThat(draft["description"].stringValue()).contains(longStep)
    }

    private fun moveBackToReview() {
        val document = taskDocument()
        Files.writeString(document, Files.readString(document).replace("state: 할 일", "state: 리뷰 대기"))
        getJson("/api/tasks/T20")
    }

    private fun repositoryState(repo: Path): List<String> = listOf(
        git(repo, "rev-parse", "HEAD"),
        git(repo, "status", "--porcelain", "--untracked-files=all"),
        git(repo, "branch", "--list", "--format=%(refname)"),
        git(repo, "stash", "list"),
        git(repo, "worktree", "list", "--porcelain"),
    )

    private fun transitions(): List<String> =
        jdbcClient.sql("select from_state, to_state, actor from task_transitions where task_id = 'T20' order by id")
            .query { rs, _ -> "${rs.getString(1)}→${rs.getString(2)} ${rs.getString(3)}" }
            .list()

    private fun taskRepository(): Path {
        val repo = Files.createDirectories(scratch.resolve("repo-${System.nanoTime()}")).toRealPath()
        git(repo, "init", "-q", "-b", "main")
        Files.writeString(repo.resolve("base.txt"), "base\n")
        git(repo, "add", "-A")
        git(repo, "-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "-m", "base")
        git(repo, "switch", "-q", "-c", "ilgaemi/T20")
        jdbcClient.sql(
            "insert into sessions (id, project_id, task_id, cwd, state, started_at, last_event_at) " +
                "values ('session-T20', 'alpha', 'T20', :cwd, 'active', 1, 1)",
        ).param("cwd", repo.toString()).update()
        return repo
    }

    private fun change(repo: Path, vararg paths: String) {
        paths.forEach { path ->
            val file = repo.resolve(path)
            Files.createDirectories(file.parent)
            Files.writeString(file, "$path\n")
        }
    }

    private fun verified(repo: Path, testCount: Int? = null) {
        jdbcClient.sql(
            "insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, test_count, grade, started_at, finished_at) " +
                "values ('v-T20', 'alpha', 'T20', :repo, :tree, 'full', 'c', 0, :testCount, 'verified', 1, 1)",
        ).param("repo", repo.toString()).param("tree", verificationRecords.currentTree(repo)!!).param("testCount", testCount).update()
    }

    private fun git(repo: Path, vararg args: String): String {
        val process = ProcessBuilder(listOf("git") + args).directory(repo.toFile()).redirectErrorStream(true).start()
        val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        check(process.waitFor() == 0) { output }
        return output
    }

    private fun writeTask(fixture: String, state: String = "리뷰 대기", addition: String? = null) {
        val text = TaskFixtures.document("verdict/$fixture").replace("state: 리뷰 대기", "state: $state")
        Files.writeString(taskDocument(), addition?.let { text + "\n" + it } ?: text)
    }

    private fun taskDocument(): Path = vault.resolve("업무/T20-훅-수신.md")

    private fun stateOf(): String = Regex("(?m)^state: (.*)$").find(Files.readString(taskDocument()))!!.groupValues[1]

    private fun assertProblem(response: HttpResponse<String>, status: Int, type: String) {
        assertThat(response.statusCode()).isEqualTo(status)
        assertThat(json(response)["type"].stringValue()).isEqualTo(type)
    }

    private fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }

    private fun JsonNode.asStringOrNull(): String? = if (isNull) null else stringValue()

    private fun json(response: HttpResponse<String>): JsonNode = objectMapper.readTree(response.body())

    private fun getJson(path: String): JsonNode {
        val response = httpClient.send(
            HttpRequest.newBuilder(uri(path)).asDirector(port, ilgaemiHome).GET().build(),
            HttpResponse.BodyHandlers.ofString(),
        )
        assertThat(response.statusCode()).`as`(response.body()).isEqualTo(200)
        return json(response)
    }

    private fun postJson(path: String, body: String): HttpResponse<String> = httpClient.send(
        HttpRequest.newBuilder(uri(path))
            .asDirector(port, ilgaemiHome)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build(),
        HttpResponse.BodyHandlers.ofString(),
    )

    private fun uri(path: String): URI = URI.create("http://127.0.0.1:$port$path")

    companion object {
        private const val OVERVIEW = "00_개요.md"
        private val scratch: Path = Files.createTempDirectory("ilgaemi-verdict-api-test").toRealPath()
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
