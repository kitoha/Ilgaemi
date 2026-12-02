package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import io.github.kitoha.ilgaemi.api.internal.StreamHub
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito.never
import org.mockito.Mockito.timeout
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.deleteRecursively

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TaskVerifyApiTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @MockitoSpyBean
    lateinit var streamHub: StreamHub

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    private val hookToken: String
        get() = Files.readString(ilgaemiHome.resolve("hook-token")).trim()

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun reset() {
        vault.resolve("업무").deleteRecursively()
        Files.createDirectories(vault.resolve("업무"))
        listOf("task_transitions", "task_deps", "tasks", "verifications", "sessions").forEach {
            jdbcClient.sql("delete from $it").update()
        }
        removeTaskWorktrees()
    }

    @Test
    fun `verify without a linked session or a task worktree is refused instead of checking the project root`() {
        writeTask("T20", "리뷰 대기")

        val response = postVerify("T20")

        assertThat(response.statusCode()).isEqualTo(409)
        assertThat(json(response)["type"].stringValue()).isEqualTo("/problems/verification-folder-not-found")
        assertThat(json(response)["detail"].stringValue())
            .contains("ilgaemi start T20")
            .contains("ilgaemi/T20")
        Thread.sleep(300)
        assertThat(verificationRows("T20")).isEmpty()
        verify(streamHub, never()).broadcast("verification.started", mapOf("taskId" to "T20"))
    }

    @Test
    fun `the task worktree is verified even when the linked session started on main`() {
        writeTask("T20", "리뷰 대기")
        val worktree = addTaskWorktree("T20")
        insertSession("s1", "T20", project.toString())

        val response = postVerify("T20")

        assertThat(response.statusCode()).isEqualTo(202)
        await().atMost(Duration.ofSeconds(10)).untilAsserted {
            assertThat(verificationRepoPaths("T20")).containsExactly(worktree.toRealPath().toString())
        }
    }

    @Test
    fun `a session folder on the task branch is verified when the project has no such worktree`() {
        writeTask("T20", "리뷰 대기")
        val clone = cloneOnBranch("ilgaemi/T20")
        insertSession("s1", "T20", clone.toString())

        val response = postVerify("T20")

        assertThat(response.statusCode()).isEqualTo(202)
        await().atMost(Duration.ofSeconds(10)).untilAsserted {
            assertThat(verificationRepoPaths("T20")).containsExactly(clone.toRealPath().toString())
        }
    }

    @Test
    fun `a session folder on main is refused with the branch as the reason`() {
        writeTask("T20", "리뷰 대기")
        insertSession("s1", "T20", project.toString())

        assertRefused(postVerify("T20"), "T20", "작업 폴더가 ilgaemi/T20 브랜치가 아니에요", project.toString())
    }

    @Test
    fun `a session folder on another task's branch is refused`() {
        writeTask("T20", "리뷰 대기")
        val otherWorktree = addTaskWorktree("T21")
        insertSession("s1", "T20", otherWorktree.toString())

        assertRefused(postVerify("T20"), "T20", "작업 폴더가 ilgaemi/T20 브랜치가 아니에요", "ilgaemi/T21")
    }

    @Test
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun `a deleted task worktree does not fall back to main`() {
        writeTask("T20", "리뷰 대기")
        addTaskWorktree("T20").deleteRecursively()
        insertSession("s1", "T20", project.toString())

        assertRefused(postVerify("T20"), "T20", "작업 폴더가 ilgaemi/T20 브랜치가 아니에요")
    }

    @Test
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun `a locked worktree replaced by an empty folder does not verify the main checkout`() {
        writeTask("T20", "리뷰 대기")
        val worktree = project.resolve(".worktrees/T20")
        git("worktree", "add", "-q", "-b", "ilgaemi/T20", worktree.toString())
        git("worktree", "lock", worktree.toString())
        try {
            worktree.deleteRecursively()
            Files.createDirectories(worktree)

            assertRefused(postVerify("T20"), "T20", "ilgaemi/T20")
        } finally {
            git("worktree", "unlock", worktree.toString())
            worktree.deleteRecursively()
        }
    }

    @Test
    fun `done is refused while the task stays in progress when no folder to verify exists`() {
        writeTask("T20", "진행 중")

        val response = send(
            HttpRequest.newBuilder(uri("/api/ant/tasks/T20/done"))
                .header("Authorization", "Bearer $hookToken")
                .POST(HttpRequest.BodyPublishers.noBody()),
        )

        assertThat(response.statusCode()).isEqualTo(409)
        assertThat(json(response)["type"].stringValue()).isEqualTo("/problems/verification-folder-not-found")
        assertThat(stateOf("T20")).isEqualTo("진행 중")
        Thread.sleep(300)
        assertThat(verificationRows("T20")).isEmpty()
    }

    @Test
    fun `verify answers 202 at once and records a full verification of the review task`() {
        writeTask("T20", "리뷰 대기")
        addTaskWorktree("T20")

        val response = postVerify("T20")

        assertThat(response.statusCode()).isEqualTo(202)
        await().atMost(Duration.ofSeconds(10)).untilAsserted {
            assertThat(verificationRows("T20")).containsExactly("full" to "verified")
        }
        verify(streamHub, timeout(2_000)).broadcast("verification.started", mapOf("taskId" to "T20"))
        verify(streamHub, timeout(2_000)).broadcast("verification.finished", mapOf("taskId" to "T20"))
        assertThat(stateOf("T20")).isEqualTo("리뷰 대기")
    }

    @Test
    fun `a passing record for the same tree and command is not run again`() {
        writeTask("T20", "리뷰 대기")
        addTaskWorktree("T20")

        postVerify("T20")
        await().atMost(Duration.ofSeconds(10)).untilAsserted { assertThat(verificationRows("T20")).hasSize(1) }
        postVerify("T20")
        postVerify("T20")
        Thread.sleep(500)

        assertThat(verificationRows("T20")).containsExactly("full" to "verified")
        verify(streamHub, times(1)).broadcast("verification.started", mapOf("taskId" to "T20"))
    }

    @Test
    fun `only review tasks are verified again`() {
        listOf("할 일", "진행 중", "막힘", "질문 있음", "선행 대기", "완료").forEachIndexed { index, state ->
            val id = "T3$index"
            writeTask(id, state)

            val response = postVerify(id)

            assertThat(response.statusCode()).describedAs(state).isEqualTo(409)
            assertThat(json(response)["type"].stringValue()).isEqualTo("/problems/invalid-transition")
        }
        Thread.sleep(300)
        verify(streamHub, never()).broadcast("verification.started", mapOf("taskId" to "T30"))
        assertThat(jdbcClient.sql("select count(*) from verifications").query(Int::class.java).single()).isZero()
    }

    @Test
    fun `an unknown task is 404`() {
        val response = postVerify("T99")

        assertThat(response.statusCode()).isEqualTo(404)
        assertThat(json(response)["type"].stringValue()).isEqualTo("/problems/task-not-found")
    }

    @Test
    fun `the ant's hook token and requests without the director cookie are refused`() {
        writeTask("T20", "리뷰 대기")

        val withHookToken = send(
            HttpRequest.newBuilder(uri("/api/tasks/T20/verify"))
                .header("Authorization", "Bearer $hookToken")
                .header("Origin", "http://127.0.0.1:$port")
                .POST(HttpRequest.BodyPublishers.noBody()),
        )
        val withoutCookie = send(
            HttpRequest.newBuilder(uri("/api/tasks/T20/verify"))
                .header("Origin", "http://127.0.0.1:$port")
                .POST(HttpRequest.BodyPublishers.noBody()),
        )

        assertThat(withHookToken.statusCode()).isEqualTo(401)
        assertThat(withoutCookie.statusCode()).isEqualTo(401)
        Thread.sleep(300)
        assertThat(verificationRows("T20")).isEmpty()
        verify(streamHub, never()).broadcast("verification.started", mapOf("taskId" to "T20"))
    }

    private fun assertRefused(response: HttpResponse<String>, taskId: String, vararg reasons: String) {
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(409)
        assertThat(json(response)["type"].stringValue()).isEqualTo("/problems/verification-folder-not-found")
        assertThat(json(response)["detail"].stringValue()).contains(*reasons)
        Thread.sleep(300)
        assertThat(verificationRows(taskId)).isEmpty()
    }

    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    private fun cloneOnBranch(branch: String): Path {
        val clone = scratch.resolve("clone")
        clone.deleteRecursively()
        git("clone", "-q", project.toString(), clone.toString())
        git("-C", clone.toString(), "switch", "-q", "-c", branch)
        return clone
    }

    private fun verificationRows(taskId: String): List<Pair<String, String>> =
        jdbcClient.sql("select kind, grade from verifications where task_id = :id order by started_at")
            .param("id", taskId)
            .query { rows, _ -> rows.getString("kind") to rows.getString("grade") }
            .list()

    private fun verificationRepoPaths(taskId: String): List<String> =
        jdbcClient.sql("select repo_path from verifications where task_id = :id order by started_at")
            .param("id", taskId)
            .query { rows, _ -> rows.getString("repo_path") }
            .list()

    private fun insertSession(id: String, taskId: String, cwd: String) {
        jdbcClient.sql(
            "insert into sessions (id, project_id, task_id, cwd, state, started_at, last_event_at) " +
                "values (:id, 'alpha', :taskId, :cwd, 'active', 1, 1)",
        )
            .param("id", id)
            .param("taskId", taskId)
            .param("cwd", cwd)
            .update()
    }

    private fun addTaskWorktree(taskId: String): Path {
        val worktree = scratch.resolve("worktrees/$taskId")
        git("worktree", "add", "-q", "-b", "ilgaemi/$taskId", worktree.toString())
        return worktree
    }

    private fun removeTaskWorktrees() {
        val worktrees = scratch.resolve("worktrees")
        if (Files.isDirectory(worktrees)) {
            Files.list(worktrees).use { it.toList() }.forEach { git("worktree", "remove", "--force", it.toString()) }
        }
        git("worktree", "prune")
        git("for-each-ref", "--format=%(refname:short)", "refs/heads/ilgaemi/").lines().filter { it.isNotBlank() }
            .forEach { git("branch", "-q", "-D", it) }
    }

    private fun postVerify(id: String): HttpResponse<String> = send(
        HttpRequest.newBuilder(uri("/api/tasks/$id/verify"))
            .asDirector(port, ilgaemiHome)
            .POST(HttpRequest.BodyPublishers.noBody()),
    )

    private fun send(request: HttpRequest.Builder): HttpResponse<String> =
        httpClient.send(request.build(), HttpResponse.BodyHandlers.ofString())

    private fun json(response: HttpResponse<String>): JsonNode = objectMapper.readTree(response.body())

    private fun uri(path: String): URI = URI.create("http://127.0.0.1:$port$path")

    private fun writeTask(id: String, state: String) {
        Files.writeString(
            docOf(id),
            "---\nid: $id\nschema: 1\nstate: $state\nrole: 백엔드\ndeps: []\n---\n\n# $id 업무\n\n## 문제\n- 문제\n",
        )
    }

    private fun stateOf(id: String): String =
        Regex("(?m)^state: (.*)$").find(Files.readString(docOf(id)))!!.groupValues[1]

    private fun docOf(id: String): Path = vault.resolve("업무/$id-업무.md")

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-task-verify-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val project: Path = Files.createDirectories(scratch.resolve("alpha"))
        private val vault: Path = Files.createDirectories(project.resolve("vault"))

        private fun git(vararg arguments: String): String {
            val process = ProcessBuilder(listOf("git") + arguments).directory(project.toFile()).redirectErrorStream(true).start()
            val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
            check(process.waitFor() == 0) { output }
            return output
        }

        init {
            listOf(
                listOf("init", "-q"),
                listOf("-c", "user.name=t", "-c", "user.email=t@t", "commit", "-q", "--allow-empty", "-m", "init"),
            ).forEach { args ->
                val process = ProcessBuilder(listOf("git") + args).directory(project.toFile()).redirectErrorStream(true).start()
                check(process.waitFor() == 0) { process.inputStream.readAllBytes().toString(Charsets.UTF_8) }
            }
            Files.writeString(project.resolve(".gitignore"), "vault/\n")
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { project.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
            registry.add("ilgaemi.projects[0].verify.full[0]") { "true" }
        }
    }
}
