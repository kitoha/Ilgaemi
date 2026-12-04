package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.TaskFixtures
import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import io.github.kitoha.ilgaemi.api.internal.StreamHub
import io.github.kitoha.ilgaemi.task.internal.DoneVerification
import io.github.kitoha.ilgaemi.vault.RecordFormat
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.verify.VerificationRecords
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.timeout
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDate
import kotlin.io.path.deleteRecursively

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TaskApiTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Autowired
    lateinit var verificationRecords: VerificationRecords

    @Autowired
    lateinit var commands: TaskCommands

    @Autowired
    lateinit var documents: TaskDocuments

    @MockitoSpyBean
    lateinit var streamHub: StreamHub

    @MockitoBean
    lateinit var doneVerification: DoneVerification

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    private val token: String
        get() = Files.readString(ilgaemiHome.resolve("hook-token")).trim()

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun reset() {
        listOf(alphaVault, betaVault).forEach { vault ->
            vault.resolve("업무").deleteRecursively()
            Files.createDirectories(vault.resolve("업무"))
        }
        listOf("task_transitions", "task_deps", "tasks", "verifications", "sessions").forEach {
            jdbcClient.sql("delete from $it").update()
        }
    }

    @Test
    fun `ant declarations need the hook token`() {
        writeTask(alphaVault, "T20", "할 일")

        val response = postForm("/api/ant/tasks/T20/claim", emptyMap(), authorization = null)

        assertThat(response.statusCode()).isEqualTo(401)
        assertThat(json(response)["type"].stringValue()).isEqualTo("/problems/unauthorized")
        assertThat(stateOf(alphaVault, "T20")).isEqualTo("할 일")
    }

    @Test
    fun `claim moves the task and announces task updated over sse`() {
        writeTask(alphaVault, "T20", "할 일")

        val response = postForm("/api/ant/tasks/T20/claim", emptyMap())

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(json(response)["state"].stringValue()).isEqualTo("진행 중")
        assertThat(stateOf(alphaVault, "T20")).isEqualTo("진행 중")
        verify(streamHub, timeout(2_000)).broadcast("task.updated", mapOf("taskId" to "T20", "projectId" to "alpha"))
    }

    @Test
    fun `ask keeps the question and the ant's options in the document and the detail`() {
        writeTask(alphaVault, "T20", "할 일")

        val response = postForm(
            "/api/ant/tasks/T20/ask",
            listOf("reason" to "Boot 4.2 지원이 \"아직\" 없어요.\n어떻게 할까요?", "option" to "Boot 4.1로 내리기", "option" to "ArchUnit & 직접"),
        )

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(Files.readString(docOf(alphaVault, "T20"))).endsWith(
            "## 의견 · 질문 있음\nBoot 4.2 지원이 \"아직\" 없어요.\n어떻게 할까요?\n\n1. Boot 4.1로 내리기\n2. ArchUnit & 직접\n",
        )
        val detail = getJson("/api/tasks/T20")
        assertThat(detail["task"]["state"].stringValue()).isEqualTo("질문 있음")
        assertThat(detail["task"]["summary"].stringValue()).isEqualTo("Boot 4.2 지원이 \"아직\" 없어요.\n어떻게 할까요?")
        assertThat(detail["question"]["text"].stringValue()).isEqualTo("Boot 4.2 지원이 \"아직\" 없어요.\n어떻게 할까요?")
        assertThat(detail["question"]["options"].items().map { it.stringValue() }).containsExactly("Boot 4.1로 내리기", "ArchUnit & 직접")
    }

    @Test
    fun `answer returns the changed task and records the answer in the document`() {
        writeTask(alphaVault, "T20", "질문 있음")

        val response = postJson("/api/tasks/T20/answer", """{"text":"2번으로 가요"}""")

        assertThat(response.statusCode()).isEqualTo(200)
        val detail = json(response)
        assertThat(detail["task"]["state"].stringValue()).isEqualTo("할 일")
        assertThat(detail["transitions"][0]["actor"].stringValue()).isEqualTo("director")
        assertThat(detail["question"].isNull).isTrue()
        assertThat(Files.readString(docOf(alphaVault, "T20"))).endsWith("## 답변\n2번으로 가요\n")
    }

    @Test
    fun `wait records the dependency and approval of it releases the task`() {
        writeTask(alphaVault, "T18", "리뷰 대기")
        writeTask(alphaVault, "T20", "할 일")
        verifiedRun("T18")

        val waited = postForm("/api/ant/tasks/T20/wait", mapOf("on" to "T18"))

        assertThat(waited.statusCode()).isEqualTo(200)
        assertThat(json(waited)["deps"].items().map { it["id"].stringValue() }).containsExactly("T18")
        assertThat(Files.readString(docOf(alphaVault, "T20")))
            .contains("deps: [T18]")
            .endsWith("## 의견 · 선행 대기\nT18 완료를 기다려요\n")
        assertThat(getJson("/api/tasks/T18")["waitingTasks"].items().map { it["id"].stringValue() }).containsExactly("T20")

        val approved = postJson("/api/tasks/T18/approve", "")

        assertThat(approved.statusCode()).isEqualTo(200)
        assertThat(json(approved)["task"]["state"].stringValue()).isEqualTo("완료")
        assertThat(stateOf(alphaVault, "T20")).isEqualTo("할 일")
    }

    @Test
    fun `wait refuses itself, missing tasks and finished tasks`() {
        writeTask(alphaVault, "T07", "완료")
        writeTask(alphaVault, "T20", "할 일")

        assertProblem(postForm("/api/ant/tasks/T20/wait", mapOf("on" to "T20")), 400, "/problems/invalid-request")
        assertProblem(postForm("/api/ant/tasks/T20/wait", mapOf("on" to "T99")), 404, "/problems/task-not-found")
        assertProblem(postForm("/api/ant/tasks/T20/wait", mapOf("on" to "T07")), 400, "/problems/invalid-request")
        assertProblem(postForm("/api/ant/tasks/T20/wait", emptyMap()), 400, "/problems/invalid-request")
        assertThat(stateOf(alphaVault, "T20")).isEqualTo("할 일")
    }

    @Test
    fun `done is accepted only in progress and keeps the task in progress`() {
        writeTask(alphaVault, "T20", "진행 중")
        writeTask(alphaVault, "T21", "할 일")

        val done = postForm("/api/ant/tasks/T20/done", emptyMap())

        assertThat(done.statusCode()).isEqualTo(200)
        assertThat(json(done)["state"].stringValue()).isEqualTo("진행 중")
        verify(doneVerification).start("alpha", TaskId.of("T20"))
        assertProblem(postForm("/api/ant/tasks/T21/done", emptyMap()), 409, "/problems/invalid-transition")
    }

    @Test
    fun `reject needs a reason and keeps it with the optional category`() {
        writeTask(alphaVault, "T20", "리뷰 대기")

        assertProblem(postJson("/api/tasks/T20/reject", """{"category":"test-missing"}"""), 400, "/problems/invalid-request")
        assertProblem(postJson("/api/tasks/T20/reject", """{"reason":"x","category":"nope"}"""), 400, "/problems/invalid-request")
        assertThat(stateOf(alphaVault, "T20")).isEqualTo("리뷰 대기")

        val rejected = postJson("/api/tasks/T20/reject", """{"reason":"테스트가 없어요","category":"test-missing"}""")

        assertThat(rejected.statusCode()).isEqualTo(200)
        assertThat(json(rejected)["task"]["state"].stringValue()).isEqualTo("할 일")
        assertThat(json(rejected)["task"]["summary"].stringValue()).isEqualTo("테스트가 없어요")
        assertThat(Files.readString(docOf(alphaVault, "T20"))).endsWith("## 판정\n- ${LocalDate.now()} 고쳐 오기: 테스트가 없어요\n  분류: 테스트 부족\n")
    }

    @Test
    fun `transition that the state machine refuses answers 409 invalid transition`() {
        writeTask(alphaVault, "T20", "할 일")

        val response = postJson("/api/tasks/T20/approve", "")

        assertProblem(response, 409, "/problems/invalid-transition")
        assertThat(json(response)["detail"].stringValue()).contains("'할 일' 상태에서는 승인")
    }

    @Test
    fun `task ids shared by two projects need the project parameter`() {
        writeTask(alphaVault, "T30", "막힘")
        writeTask(betaVault, "T30", "할 일")

        assertProblem(get("/api/tasks/T30"), 400, "/problems/ambiguous-task")
        assertThat(getJson("/api/tasks/T30?project=beta")["task"]["state"].stringValue()).isEqualTo("할 일")
        assertProblem(get("/api/tasks/T31"), 404, "/problems/task-not-found")
        assertProblem(get("/api/tasks/bad"), 400, "/problems/invalid-request")
    }

    @Test
    fun `inbox lists questions, blocked and review tasks oldest first with counts`() {
        writeTask(alphaVault, "T11", "할 일")
        writeTask(alphaVault, "T12", "할 일")
        writeTask(betaVault, "T30", "진행 중")
        writeTask(alphaVault, "T09", "리뷰 대기")
        postForm("/api/ant/tasks/T12/ask", mapOf("reason" to "버전을 정해 주세요"))
        commands.apply("beta", TaskId.of("T30"), TaskEvent.Fail("서브모듈 경로에서 실패해요"))
        jdbcClient.sql("update task_transitions set at = 1000 where task_id = 'T12'").update()

        val inbox = getJson("/api/inbox")

        assertThat(inbox["items"].items().map { it["id"].stringValue() }).containsExactly("T09", "T12", "T30")
        assertThat(inbox["counts"]["질문 있음"].intValue()).isEqualTo(1)
        assertThat(inbox["counts"]["리뷰 대기"].intValue()).isEqualTo(1)
        assertThat(inbox["counts"]["막힘"].intValue()).isEqualTo(1)
        assertThat(inbox["items"][2]["projectId"].stringValue()).isEqualTo("beta")
        assertThat(inbox["items"][2]["summary"].stringValue()).isEqualTo("서브모듈 경로에서 실패해요")
    }

    @Test
    fun `projects and board summarize tasks and point out broken documents`() {
        writeTask(alphaVault, "T05", "할 일")
        writeTask(alphaVault, "T07", "완료")
        writeTask(alphaVault, "T08", "진행중")
        writeTask(alphaVault, "T20", "선행 대기", deps = listOf("T05"))
        Files.writeString(alphaVault.resolve("업무/broken.md"), "---\nid: X1\nstate: 할 일\n---\n")

        val projects = getJson("/api/projects")
        val alpha = projects.items().first { it["id"].stringValue() == "alpha" }
        assertThat(alpha["total"].intValue()).isEqualTo(4)
        assertThat(alpha["counts"]["완료"].intValue()).isEqualTo(1)
        assertThat(alpha["nextTodo"]["id"].stringValue()).isEqualTo("T05")

        val board = getJson("/api/projects/alpha/tasks")
        val byId = board["tasks"].items().associateBy { it["id"].stringValue() }
        assertThat(byId["T20"]!!["deps"][0]["state"].stringValue()).isEqualTo("할 일")
        assertThat(byId["T08"]!!["documentError"].stringValue()).contains("진행중")
        assertThat(byId["T05"]!!["documentError"].isNull).isTrue()
        assertThat(board["invalidDocuments"][0]["docPath"].stringValue()).isEqualTo("업무/broken.md")
        assertProblem(get("/api/projects/nope/tasks"), 404, "/problems/unknown-project")
    }

    @Test
    fun `detail compares the verified tree with the tree now`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = taskRepository("T20")
        Files.writeString(repo.resolve("a.txt"), "one")
        val verifiedTree = verificationRecords.currentTree(repo)!!
        jdbcClient.sql(
            """
            insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, grade, started_at, finished_at)
            values ('v1', 'alpha', 'T20', :repo, :tree, 'full', 'c', 0, 'verified', 1, 2)
            """.trimIndent(),
        ).param("repo", repo.toString()).param("tree", verifiedTree).update()

        val same = getJson("/api/tasks/T20")
        assertThat(same["tree"]["verified"].stringValue()).isEqualTo(verifiedTree)
        assertThat(same["tree"]["same"].booleanValue()).isTrue()
        assertThat(same["task"]["grade"].stringValue()).isEqualTo("verified")
        assertThat(same["verifications"][0]["grade"].stringValue()).isEqualTo("verified")

        Files.writeString(repo.resolve("a.txt"), "two")

        val changed = getJson("/api/tasks/T20")
        assertThat(changed["tree"]["current"].stringValue()).isNotEqualTo(verifiedTree)
        assertThat(changed["tree"]["same"].booleanValue()).isFalse()
    }

    @Test
    fun `detail carries the output tail, the insufficient reason and the stop blocks of the task's sessions`() {
        writeTask(alphaVault, "T21", "리뷰 대기")
        writeTask(alphaVault, "T22", "리뷰 대기")
        jdbcClient.sql(
            """
            insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, grade, output_tail, started_at, finished_at)
            values ('v1', 'alpha', 'T21', '/nowhere', 't', 'full', 'c', 0, 'insufficient', :tail, 1, 2)
            """.trimIndent(),
        ).param("tail", "테스트 수가 12개에서 10개로 줄어듦\nBUILD OK").update()
        listOf("s1" to "T21", "s2" to "T21", "s3" to "T22").forEach { (id, task) ->
            jdbcClient.sql(
                "insert into sessions (id, project_id, task_id, cwd, state, started_at, last_event_at, stop_blocks) values (:id, 'alpha', :task, '/', 'ended', 1, 1, 2)",
            ).param("id", id).param("task", task).update()
        }

        val detail = getJson("/api/tasks/T21")

        assertThat(detail["verifications"][0]["outputTail"].stringValue()).endsWith("BUILD OK")
        assertThat(detail["verifications"][0]["reason"].stringValue()).isEqualTo("테스트 수가 12개에서 10개로 줄어듦")
        assertThat(detail["stopBlocks"].intValue()).isEqualTo(4)
    }

    @Test
    fun `board marks whether the verified tree still matches only for verified review tasks`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        writeTask(alphaVault, "T21", "리뷰 대기")
        writeTask(alphaVault, "T22", "진행 중")
        val repo = taskRepository("T20")
        Files.writeString(repo.resolve("a.txt"), "one")
        val verifiedTree = verificationRecords.currentTree(repo)!!
        insertVerification("v1", repo, verifiedTree, "verified", startedAt = 1)

        val before = getJson("/api/projects/alpha/tasks")["tasks"].items().associateBy { it["id"].stringValue() }
        assertThat(before["T20"]!!["treeSame"].booleanValue()).isTrue()
        assertThat(before["T21"]!!["treeSame"].isNull).isTrue()
        assertThat(before["T22"]!!["treeSame"].isNull).isTrue()

        Files.writeString(repo.resolve("a.txt"), "two")

        val after = getJson("/api/projects/alpha/tasks")["tasks"].items().associateBy { it["id"].stringValue() }
        assertThat(after["T20"]!!["treeSame"].booleanValue()).isFalse()
    }

    @Test
    fun `tree comparison uses the latest verified run, not a later failed one`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = taskRepository("T20")
        Files.writeString(repo.resolve("a.txt"), "one")
        val verifiedTree = verificationRecords.currentTree(repo)!!
        insertVerification("v1", repo, verifiedTree, "verified", startedAt = 1)
        insertVerification("v2", repo, "", "insufficient", startedAt = 5)
        insertVerification("v3", repo, "0000000000000000000000000000000000000000", "failed", startedAt = 9)

        val detail = getJson("/api/tasks/T20")

        assertThat(detail["task"]["grade"].stringValue()).isEqualTo("failed")
        assertThat(detail["tree"]["verified"].stringValue()).isEqualTo(verifiedTree)
        assertThat(detail["tree"]["same"].booleanValue()).isTrue()
    }

    @Test
    fun `a run still in progress does not replace the grade of the last finished run`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        writeTask(alphaVault, "T21", "리뷰 대기")
        val repo = taskRepository("T20")
        insertVerification("v1", repo, "abc", "insufficient", startedAt = 1)
        jdbcClient.sql(
            """
            insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, grade, started_at)
            values ('v2', 'alpha', 'T20', :repo, 'abc', 'full', 'c', 'none', 9),
                   ('v3', 'alpha', 'T21', :repo, 'abc', 'full', 'c', 'none', 9)
            """.trimIndent(),
        ).param("repo", repo.toString()).update()

        val board = getJson("/api/projects/alpha/tasks")["tasks"].items().associateBy { it["id"].stringValue() }

        assertThat(board.getValue("T20")["grade"].stringValue()).isEqualTo("insufficient")
        assertThat(board.getValue("T21")["grade"].isNull).isTrue()
        assertThat(getJson("/api/tasks/T20")["verifications"][0]["finishedAt"].isNull).isTrue()
    }

    @Test
    fun `runs from outside the task folder count for neither the grade nor the tree`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = taskRepository("T20")
        val elsewhere = Files.createDirectories(scratch.resolve("elsewhere-${System.nanoTime()}"))
        git(elsewhere, "init", "-q")
        Files.writeString(elsewhere.resolve("a.txt"), "main")
        insertVerification("v1", repo, "0000000000000000000000000000000000000000", "failed", startedAt = 1)
        insertVerification("v2", elsewhere, verificationRecords.currentTree(elsewhere)!!, "verified", startedAt = 9)

        val detail = getJson("/api/tasks/T20")

        assertThat(detail["task"]["grade"].stringValue()).isEqualTo("failed")
        assertThat(detail["tree"]["verified"].isNull).isTrue()
        assertThat(detail["tree"]["same"].booleanValue()).isFalse()
    }

    @Test
    fun `a later fast run decides neither the grade nor the tree`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        writeTask(alphaVault, "T21", "진행 중")
        val repo = taskRepository("T20")
        val verifiedTree = verificationRecords.currentTree(repo)!!
        insertVerification("v1", repo, verifiedTree, "verified", startedAt = 1)
        insertVerification("v2", repo, "0000000000000000000000000000000000000000", "failed", startedAt = 9, kind = "fast")
        jdbcClient.sql(
            """
            insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, grade, started_at, finished_at)
            values ('v3', 'alpha', 'T21', :repo, 'abc', 'fast', 'c', 'verified', 1, 2)
            """.trimIndent(),
        ).param("repo", repo.toString()).update()

        val board = getJson("/api/projects/alpha/tasks")["tasks"].items().associateBy { it["id"].stringValue() }
        val detail = getJson("/api/tasks/T20")

        assertThat(board.getValue("T20")["grade"].stringValue()).isEqualTo("verified")
        assertThat(board.getValue("T20")["treeSame"].booleanValue()).isTrue()
        assertThat(board.getValue("T21")["grade"].isNull).isTrue()
        assertThat(detail["task"]["grade"].stringValue()).isEqualTo("verified")
        assertThat(detail["gradeVerificationId"].stringValue()).isEqualTo("v1")
        assertThat(detail["tree"]["same"].booleanValue()).isTrue()
        assertThat(detail["verifications"].items().map { it["id"].stringValue() }).containsExactly("v2", "v1")
        assertThat(getJson("/api/tasks/T21")["gradeVerificationId"].isNull).isTrue()
    }

    @Test
    fun `tree comparison is empty when no run was verified`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        insertVerification("v1", scratch, "abc", "failed", startedAt = 1)

        val tree = getJson("/api/tasks/T20")["tree"]

        assertThat(tree["verified"].isNull).isTrue()
        assertThat(tree["current"].isNull).isTrue()
        assertThat(tree["same"].booleanValue()).isFalse()
    }

    @Test
    fun `a project whose vault folder is missing does not break the others`() {
        writeTask(alphaVault, "T01", "할 일")
        writeTask(alphaVault, "T02", "리뷰 대기")

        val inbox = getJson("/api/inbox")
        assertThat(inbox["items"].items().map { it["id"].stringValue() }).containsExactly("T02")
        assertThat(inbox["projectErrors"][0]["projectId"].stringValue()).isEqualTo("typo")

        val typo = getJson("/api/projects").items().first { it["id"].stringValue() == "typo" }
        assertThat(typo["error"].stringValue()).contains("no-such-vault")
        assertThat(typo["total"].intValue()).isZero()
        assertThat(getJson("/api/projects").items().first { it["id"].stringValue() == "alpha" }["error"].isNull).isTrue()

        val board = getJson("/api/projects/typo/tasks")
        assertThat(board["tasks"].size()).isZero()
        assertThat(board["error"].stringValue()).contains("no-such-vault")

        assertThat(getJson("/api/tasks/T01")["task"]["projectId"].stringValue()).isEqualTo("alpha")
        assertThat(postForm("/api/ant/tasks/T01/claim", emptyMap()).statusCode()).isEqualTo(200)
        assertProblem(get("/api/tasks/T01?project=typo"), 409, "/problems/vault-unavailable")
    }

    @Test
    fun `heading lines inside a question stay inside it`() {
        writeTask(alphaVault, "T20", "할 일")
        val question = "캐시를 어디에 둘지 정해 주세요\n## 선택지 비교\n표를 봐 주세요"

        postForm("/api/ant/tasks/T20/ask", listOf("reason" to question, "option" to "메모리", "option" to "디스크"))

        val detail = getJson("/api/tasks/T20")
        assertThat(detail["question"]["text"].stringValue()).isEqualTo(question)
        assertThat(detail["question"]["options"].items().map { it.stringValue() }).containsExactly("메모리", "디스크")
        assertThat(Files.readString(docOf(alphaVault, "T20")).lines()).doesNotContain("## 선택지 비교")
    }

    @Test
    fun `a question that quotes a record does not pass the record format check`() {
        writeTask(alphaVault, "T20", "할 일")
        val question = "이렇게 쓰면 될까요?\n## 해결\n- 확인: 통과\n1. 이건 선택지가 아니에요"

        postForm("/api/ant/tasks/T20/ask", listOf("reason" to question, "option" to "네"))

        val stored = documents.read("alpha", TaskId.of("T20"))!!
        assertThat(RecordFormat.check(stored.document).passed).isFalse()
        val detail = getJson("/api/tasks/T20")
        assertThat(detail["question"]["text"].stringValue()).isEqualTo(question)
        assertThat(detail["question"]["options"].items().map { it.stringValue() }).containsExactly("네")
    }

    @Test
    fun `answer and reject text with headings are escaped in the document`() {
        writeTask(alphaVault, "T20", "질문 있음")
        writeTask(alphaVault, "T21", "리뷰 대기")

        postJson("/api/tasks/T20/answer", """{"text":"## 해결\n- 확인: 통과"}""")
        postJson("/api/tasks/T21/reject", """{"reason":"# 다시\n\\## 그대로"}""")

        assertThat(Files.readString(docOf(alphaVault, "T20"))).endsWith("## 답변\n\\## 해결\n- 확인: 통과\n")
        assertThat(Files.readString(docOf(alphaVault, "T21"))).endsWith("## 판정\n- ${LocalDate.now()} 고쳐 오기: # 다시\n  \\\\## 그대로\n")
    }

    @Test
    fun `approve is refused without any verification`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        taskRepository("T20")

        assertApprovalBlocked("아직 검증하지 않았어요. 검증해야 승인할 수 있어요.")
    }

    @Test
    fun `approve is refused when the full check failed`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = taskRepository("T20")
        insertVerification("v1", repo, verificationRecords.currentTree(repo)!!, "failed", startedAt = 1)

        assertApprovalBlocked("검증이 실패해서 승인할 수 없어요.")
    }

    @Test
    fun `approve is refused on thin evidence that is not a drop in the test count`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = taskRepository("T20")
        insertVerification("v1", repo, verificationRecords.currentTree(repo)!!, "insufficient", startedAt = 1, exitCode = null)

        assertApprovalBlocked("근거 부족이라 승인할 수 없어요.")
    }

    @Test
    fun `approve is refused when files changed after the verified run`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = verifiedRun("T20")
        Files.writeString(repo.resolve("a.txt"), "changed")

        assertApprovalBlocked("검증한 뒤 파일이 바뀌었어요. 다시 검증해야 승인할 수 있어요.")
    }

    @Test
    fun `approve is refused while a full check is running`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = verifiedRun("T20")
        jdbcClient.sql(
            """
            insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, grade, started_at)
            values ('v9', 'alpha', 'T20', :repo, 'abc', 'full', 'c', 'none', 9)
            """.trimIndent(),
        ).param("repo", repo.toString()).update()

        assertApprovalBlocked("검증 중이에요. 끝나면 승인할 수 있는지 알려 드려요.")
    }

    @Test
    fun `approve is refused when the task folder cannot be found`() {
        writeTask(alphaVault, "T20", "리뷰 대기")

        val folderProblem = getJson("/api/tasks/T20")["tree"]["folderProblem"].stringValue()

        assertApprovalBlocked(folderProblem)
    }

    @Test
    fun `a tree put back to an earlier pass is told to reject or change files instead of verifying again`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = verifiedRun("T20")
        Files.writeString(repo.resolve("a.txt"), "two")
        insertVerification("v2", repo, verificationRecords.currentTree(repo)!!, "insufficient", startedAt = 2, testCount = 3)
        Files.writeString(repo.resolve("a.txt"), "one")

        assertApprovalBlocked(REVERTED)
    }

    @Test
    fun `a tree put back to an earlier pass after a failed run gets the same advice`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = verifiedRun("T20")
        Files.writeString(repo.resolve("a.txt"), "two")
        insertVerification("v2", repo, verificationRecords.currentTree(repo)!!, "failed", startedAt = 2, exitCode = 1)

        assertApprovalBlocked("검증이 실패해서 승인할 수 없어요.")

        Files.writeString(repo.resolve("a.txt"), "one")

        assertApprovalBlocked(REVERTED)
    }

    @Test
    fun `a drop in the test count can be approved only on the tree that was checked`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        val repo = taskRepository("T20")
        Files.writeString(repo.resolve("a.txt"), "zero")
        insertVerification("v0", repo, verificationRecords.currentTree(repo)!!, "verified", startedAt = 0)
        Files.writeString(repo.resolve("a.txt"), "one")
        insertVerification("v1", repo, verificationRecords.currentTree(repo)!!, "insufficient", startedAt = 1, testCount = 3)
        Files.writeString(repo.resolve("a.txt"), "two")

        assertApprovalBlocked("검증한 뒤 파일이 바뀌었어요")

        Files.writeString(repo.resolve("a.txt"), "one")

        val detail = getJson("/api/tasks/T20")
        assertThat(detail["tree"]["verified"].stringValue()).isEqualTo(verificationRecords.currentTree(repo))
        assertThat(detail["tree"]["same"].booleanValue()).isTrue()
        val approval = detail["task"]["approval"]
        assertThat(approval["blockedReason"].isNull).isTrue()
        assertThat(approval["newTestBaseline"].intValue()).isEqualTo(3)
        assertThat(postJson("/api/tasks/T20/approve", "").statusCode()).isEqualTo(200)
        assertThat(stateOf(alphaVault, "T20")).isEqualTo("완료")
    }

    @Test
    fun `approval is described only for review tasks`() {
        writeTask(alphaVault, "T20", "리뷰 대기")
        writeTask(alphaVault, "T21", "진행 중")
        verifiedRun("T20")

        val board = getJson("/api/projects/alpha/tasks")["tasks"].items().associateBy { it["id"].stringValue() }

        assertThat(board.getValue("T20")["approval"]["blockedReason"].isNull).isTrue()
        assertThat(board.getValue("T20")["approval"]["newTestBaseline"].isNull).isTrue()
        assertThat(board.getValue("T21")["approval"].isNull).isTrue()
    }

    private fun verifiedRun(taskId: String): Path {
        val repo = taskRepository(taskId)
        Files.writeString(repo.resolve("a.txt"), "one")
        insertVerification("v-$taskId", repo, verificationRecords.currentTree(repo)!!, "verified", startedAt = 1, task = taskId)
        return repo
    }

    private fun assertApprovalBlocked(reason: String) {
        val response = postJson("/api/tasks/T20/approve", "")

        assertProblem(response, 409, "/problems/approval-blocked")
        assertThat(json(response)["detail"].stringValue()).contains(reason)
        assertThat(stateOf(alphaVault, "T20")).isEqualTo("리뷰 대기")
        assertThat(getJson("/api/tasks/T20")["task"]["approval"]["blockedReason"].stringValue()).contains(reason)
    }

    private fun taskRepository(taskId: String): Path {
        val repo = Files.createDirectories(scratch.resolve("repo-${System.nanoTime()}")).toRealPath()
        git(repo, "init", "-q", "-b", "ilgaemi/$taskId")
        jdbcClient.sql(
            "insert into sessions (id, project_id, task_id, cwd, state, started_at, last_event_at) " +
                "values (:id, 'alpha', :taskId, :cwd, 'active', 1, 1)",
        ).param("id", "session-$taskId").param("taskId", taskId).param("cwd", repo.toString()).update()
        return repo
    }

    private fun insertVerification(
        id: String,
        repo: Path,
        tree: String,
        grade: String,
        startedAt: Long,
        kind: String = "full",
        task: String = "T20",
        exitCode: Int? = 0,
        testCount: Int? = null,
    ) {
        jdbcClient.sql(
            """
            insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, test_count, grade, started_at, finished_at)
            values (:id, 'alpha', :task, :repo, :tree, :kind, 'c', :exitCode, :testCount, :grade, :startedAt, :startedAt)
            """.trimIndent(),
        ).param("id", id).param("task", task).param("repo", repo.toString()).param("tree", tree).param("grade", grade)
            .param("startedAt", startedAt).param("kind", kind).param("exitCode", exitCode).param("testCount", testCount).update()
    }

    private fun git(repo: Path, vararg args: String) {
        val process = ProcessBuilder(listOf("git") + args).directory(repo.toFile()).redirectErrorStream(true).start()
        check(process.waitFor() == 0) { process.inputStream.readAllBytes().toString(Charsets.UTF_8) }
    }

    private fun assertProblem(response: HttpResponse<String>, status: Int, type: String) {
        assertThat(response.statusCode()).isEqualTo(status)
        assertThat(json(response)["type"].stringValue()).isEqualTo(type)
    }

    private fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }

    private fun json(response: HttpResponse<String>): JsonNode = objectMapper.readTree(response.body())

    private fun getJson(path: String): JsonNode {
        val response = get(path)
        assertThat(response.statusCode()).isEqualTo(200)
        return json(response)
    }

    private fun get(path: String): HttpResponse<String> =
        httpClient.send(HttpRequest.newBuilder(uri(path)).asDirector(port, ilgaemiHome).GET().build(), HttpResponse.BodyHandlers.ofString())

    private fun postForm(path: String, fields: Map<String, String>, authorization: String? = "Bearer $token") =
        postForm(path, fields.toList(), authorization)

    private fun postForm(path: String, fields: List<Pair<String, String>>, authorization: String? = "Bearer $token"): HttpResponse<String> {
        val body = fields.joinToString("&") { (name, value) ->
            "${URLEncoder.encode(name, StandardCharsets.UTF_8)}=${URLEncoder.encode(value, StandardCharsets.UTF_8)}"
        }
        val request = HttpRequest.newBuilder(uri(path))
            .header("Content-Type", "application/x-www-form-urlencoded")
            .apply { if (authorization != null) header("Authorization", authorization) }
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun postJson(path: String, body: String): HttpResponse<String> {
        val request = HttpRequest.newBuilder(uri(path))
            .asDirector(port, ilgaemiHome)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build()
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun uri(path: String): URI = URI.create("http://127.0.0.1:$port$path")

    private fun writeTask(vault: Path, id: String, state: String, deps: List<String> = emptyList()) {
        Files.writeString(
            docOf(vault, id),
            TaskFixtures.task(id, state, deps = deps),
        )
    }

    private fun stateOf(vault: Path, id: String): String =
        Regex("(?m)^state: (.*)$").find(Files.readString(docOf(vault, id)))!!.groupValues[1]

    private fun docOf(vault: Path, id: String): Path = vault.resolve("업무/$id-업무.md")

    companion object {
        private const val REVERTED = "예전에 통과한 상태로 되돌려서 다시 검증해도 새 기록이 남지 않아요. 반려하거나 파일을 바꾼 뒤 다시 검증해 주세요."
        private val scratch: Path = Files.createTempDirectory("ilgaemi-task-api-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val alphaVault: Path = Files.createDirectories(scratch.resolve("alpha/vault"))
        private val betaVault: Path = Files.createDirectories(scratch.resolve("beta/vault"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { alphaVault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { alphaVault.toString() }
            registry.add("ilgaemi.projects[1].name") { "beta" }
            registry.add("ilgaemi.projects[1].root") { betaVault.parent.toString() }
            registry.add("ilgaemi.projects[1].vault") { betaVault.toString() }
            registry.add("ilgaemi.projects[2].name") { "typo" }
            registry.add("ilgaemi.projects[2].root") { scratch.resolve("typo").toString() }
            registry.add("ilgaemi.projects[2].vault") { scratch.resolve("typo/no-such-vault").toString() }
        }
    }
}
