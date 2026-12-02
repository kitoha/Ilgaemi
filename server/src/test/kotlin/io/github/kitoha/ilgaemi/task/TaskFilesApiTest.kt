package io.github.kitoha.ilgaemi.task

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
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
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.deleteRecursively

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TaskFilesApiTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Autowired
    lateinit var verificationRecords: VerificationRecords

    private val httpClient: HttpClient = HttpClient.newHttpClient()
    private lateinit var base: String

    @BeforeEach
    @OptIn(ExperimentalPathApi::class)
    fun reset() {
        jdbcClient.sql("delete from verifications").update()
        jdbcClient.sql("delete from sessions").update()
        alphaRoot.deleteRecursively()
        Files.createDirectories(alphaRoot)
        alphaVault.resolve("업무").deleteRecursively()
        Files.createDirectories(alphaVault.resolve("업무"))
        writeTask("T20")
        git(alphaRoot, "init", "-q", "-b", "main")
        Files.writeString(alphaRoot.resolve("a.txt"), "one\ntwo\n")
        Files.writeString(alphaRoot.resolve("same.txt"), "same\n")
        commit(alphaRoot, "init")
        base = git(alphaRoot, "rev-parse", "HEAD")
        git(alphaRoot, "switch", "-q", "-c", "ilgaemi/T20")
        Files.writeString(alphaRoot.resolve("task.txt"), "task\n")
        commit(alphaRoot, "task work")
        Files.writeString(alphaRoot.resolve("a.txt"), "one\nTWO\n")
    }

    @Test
    fun `the folder of the linked session is compared with where the task left main`() {
        linkSession("T20", alphaRoot)

        val files = getJson("/api/tasks/T20/files")

        assertThat(files["projectId"].stringValue()).isEqualTo("alpha")
        assertThat(files["taskId"].stringValue()).isEqualTo("T20")
        assertThat(files["repository"].stringValue()).isEqualTo(alphaRoot.toString())
        assertThat(files["base"]["commit"].stringValue()).isEqualTo(base)
        assertThat(files["base"]["ref"].stringValue()).isEqualTo("main")
        assertThat(files["tree"].stringValue()).isEqualTo(verificationRecords.currentTree(alphaRoot))
        assertThat(files["verifiedTree"].isNull).isTrue()
        val byPath = files["files"].items().associateBy { it["path"].stringValue() }
        assertThat(byPath.keys).containsExactlyInAnyOrder("a.txt", "task.txt")
        assertThat(byPath.getValue("a.txt")["added"].intValue()).isEqualTo(1)
        assertThat(byPath.getValue("a.txt")["deleted"].intValue()).isEqualTo(1)
        assertThat(byPath.getValue("a.txt")["binary"].booleanValue()).isFalse()
        assertThat(byPath.getValue("a.txt")["changedAfterVerification"].isNull).isTrue()
    }

    @Test
    fun `without a linked session or a task worktree the main checkout is not shown as the task's changes`() {
        git(alphaRoot, "switch", "-q", "-c", "other")
        insertVerification("old", alphaRoot, verificationRecords.currentTree(alphaRoot)!!, "verified", startedAt = 1)

        listOf("/api/tasks/T20/files", "/api/tasks/T20/files/diff?path=a.txt").forEach { path ->
            val response = get(path)
            assertProblem(response, 409, "/problems/verification-folder-not-found")
            assertThat(json(response)["detail"].stringValue()).contains("변경 파일", "ilgaemi start T20", "ilgaemi/T20")
        }
    }

    @Test
    fun `a session working in a subfolder shows the changes of its whole worktree`() {
        val subfolder = Files.createDirectories(alphaRoot.resolve("sub"))
        val verifiedTree = verificationRecords.currentTree(alphaRoot)!!
        insertVerification("v0", alphaRoot, verifiedTree, "verified", startedAt = 1)
        linkSession("T20", subfolder)

        val files = getJson("/api/tasks/T20/files")

        assertThat(files["repository"].stringValue()).isEqualTo(alphaRoot.toString())
        assertThat(files["verifiedTree"].stringValue()).isEqualTo(verifiedTree)
    }

    @Test
    fun `the worktree on the task branch is used and files changed after its verification are marked`() {
        git(alphaRoot, "switch", "-q", "-c", "other")
        git(alphaRoot, "branch", "-q", "-D", "ilgaemi/T20")
        val worktree = scratch.resolve("worktree-${System.nanoTime()}")
        git(alphaRoot, "worktree", "add", "-q", "-b", "ilgaemi/T20", worktree.toString(), base)
        val realWorktree = worktree.toRealPath()
        Files.writeString(realWorktree.resolve("verified.txt"), "verified\n")
        Files.writeString(realWorktree.resolve("later.txt"), "before\n")
        val verifiedTree = verificationRecords.currentTree(realWorktree)!!
        insertVerification("v1", scratch.resolve("gone-folder"), "", "insufficient", startedAt = 9)
        insertVerification("v0", realWorktree, verifiedTree, "verified", startedAt = 5)
        Files.writeString(realWorktree.resolve("later.txt"), "after verification\n")
        insertVerification("v1-fast", realWorktree, verificationRecords.currentTree(realWorktree)!!, "verified", startedAt = 9, kind = "fast")

        val files = getJson("/api/tasks/T20/files")

        assertThat(files["repository"].stringValue()).isEqualTo(realWorktree.toString())
        assertThat(files["verifiedTree"].stringValue()).isEqualTo(verifiedTree)
        val marks = files["files"].items().associate { it["path"].stringValue() to it["changedAfterVerification"].booleanValue() }
        assertThat(marks).containsExactlyInAnyOrderEntriesOf(mapOf("verified.txt" to false, "later.txt" to true))
    }

    @Test
    fun `files are compared with the run approval is judged on when the test count dropped`() {
        linkSession("T20", alphaRoot)
        insertVerification("v0", alphaRoot, verificationRecords.currentTree(alphaRoot)!!, "verified", startedAt = 1)
        Files.writeString(alphaRoot.resolve("task.txt"), "fewer tests\n")
        val thinTree = verificationRecords.currentTree(alphaRoot)!!
        insertVerification("v1", alphaRoot, thinTree, "insufficient", startedAt = 2, testCount = 3)

        val files = getJson("/api/tasks/T20/files")

        assertThat(files["verifiedTree"].stringValue()).isEqualTo(thinTree)
        assertThat(files["files"].items().map { it["changedAfterVerification"].booleanValue() }).containsOnly(false)
    }

    @Test
    fun `a session folder on main shows the reason instead of main's changes`() {
        git(alphaRoot, "switch", "-q", "main")
        linkSession("T20", alphaRoot)

        val response = get("/api/tasks/T20/files")

        assertProblem(response, 409, "/problems/verification-folder-not-found")
        assertThat(json(response)["detail"].stringValue()).contains("작업 폴더가 ilgaemi/T20 브랜치가 아니에요", "지금 브랜치 main")
    }

    @Test
    fun `the diff of a listed file is returned`() {
        linkSession("T20", alphaRoot)

        val diff = getJson("/api/tasks/T20/files/diff?path=${encode("a.txt")}")

        assertThat(diff["path"].stringValue()).isEqualTo("a.txt")
        assertThat(diff["truncated"].booleanValue()).isFalse()
        assertThat(diff["text"].stringValue()).contains("-two").contains("+TWO")
    }

    @Test
    fun `paths that are not in the changed file list are refused with 400`() {
        Files.writeString(scratch.resolve("secret.txt"), "secret\n")
        linkSession("T20", alphaRoot)

        listOf("../secret.txt", alphaRoot.resolve("a.txt").toString(), "/etc/passwd", "--output=x", "same.txt", "")
            .forEach { path ->
                assertProblem(get("/api/tasks/T20/files/diff?path=${encode(path)}"), 400, "/problems/unknown-path")
            }
        assertProblem(get("/api/tasks/T20/files/diff"), 400, "/problems/invalid-request")
        assertThat(alphaRoot.resolve("x")).doesNotExist()
    }

    @Test
    fun `unknown tasks are 404 and a project without its vault is 409 like the task detail`() {
        assertProblem(get("/api/tasks/T99/files"), 404, "/problems/task-not-found")
        assertProblem(get("/api/tasks/T20/files?project=typo"), 409, "/problems/vault-unavailable")
        assertProblem(get("/api/tasks/T20/files/diff?project=typo&path=a.txt"), 409, "/problems/vault-unavailable")
    }

    @Test
    fun `a project root that is not a git repository is 409`() {
        writeTask("T30", plainVault)
        linkSession("T30", plainRoot, "plain")

        assertProblem(get("/api/tasks/T30/files?project=plain"), 409, "/problems/repository-unavailable")
        assertProblem(get("/api/tasks/T30/files/diff?project=plain&path=a.txt"), 409, "/problems/repository-unavailable")
    }

    private fun insertVerification(id: String, repo: Path, tree: String, grade: String, startedAt: Long, kind: String = "full", testCount: Int? = null) {
        jdbcClient.sql(
            "insert into verifications (id, project_id, task_id, repo_path, tree_hash, kind, command_hash, exit_code, test_count, grade, started_at, finished_at) " +
                "values (:id, 'alpha', 'T20', :repo, :tree, :kind, 'c', 0, :testCount, :grade, :startedAt, :startedAt)",
        ).param("id", id).param("repo", repo.toString()).param("tree", tree).param("grade", grade).param("startedAt", startedAt).param("kind", kind).param("testCount", testCount).update()
    }

    private fun linkSession(taskId: String, cwd: Path, projectId: String = "alpha") {
        jdbcClient.sql(
            "insert into sessions (id, project_id, task_id, cwd, state, started_at, last_event_at) " +
                "values (:id, :projectId, :taskId, :cwd, 'active', 1, 1)",
        ).param("id", "s-$projectId-$taskId").param("projectId", projectId).param("taskId", taskId).param("cwd", cwd.toString()).update()
    }

    private fun commit(repo: Path, message: String) {
        git(repo, "add", "-A")
        git(repo, "-c", "user.name=ant", "-c", "user.email=ant@example.com", "-c", "commit.gpgsign=false", "commit", "-q", "-m", message)
    }

    private fun git(repo: Path, vararg args: String): String {
        val process = ProcessBuilder(listOf("git") + args).directory(repo.toFile()).redirectErrorStream(true).start()
        val output = process.inputStream.readAllBytes().toString(Charsets.UTF_8)
        check(process.waitFor() == 0) { output }
        return output.trim()
    }

    private fun writeTask(id: String, vault: Path = alphaVault) {
        Files.createDirectories(vault.resolve("업무"))
        Files.writeString(
            vault.resolve("업무/$id-업무.md"),
            "---\nid: $id\nschema: 1\nstate: 리뷰 대기\nrole: 백엔드\ndeps: []\n---\n\n# $id 업무\n\n## 문제\n- 문제\n",
        )
    }

    private fun encode(value: String): String = URLEncoder.encode(value, StandardCharsets.UTF_8)

    private fun assertProblem(response: HttpResponse<String>, status: Int, type: String) {
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(status)
        assertThat(json(response)["type"].stringValue()).isEqualTo(type)
    }

    private fun JsonNode.items(): List<JsonNode> = (0 until size()).map { get(it) }

    private fun json(response: HttpResponse<String>): JsonNode = objectMapper.readTree(response.body())

    private fun getJson(path: String): JsonNode {
        val response = get(path)
        assertThat(response.statusCode()).describedAs(response.body()).isEqualTo(200)
        return json(response)
    }

    private fun get(path: String): HttpResponse<String> =
        httpClient.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port$path")).asDirector(port, ilgaemiHome).GET().build(), HttpResponse.BodyHandlers.ofString())

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-task-files-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val alphaRoot: Path = scratch.resolve("alpha-repo")
        private val alphaVault: Path = Files.createDirectories(scratch.resolve("alpha-vault"))
        private val plainRoot: Path = Files.createDirectories(scratch.resolve("plain-root"))
        private val plainVault: Path = Files.createDirectories(scratch.resolve("plain-vault"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "alpha" }
            registry.add("ilgaemi.projects[0].root") { alphaRoot.toString() }
            registry.add("ilgaemi.projects[0].vault") { alphaVault.toString() }
            registry.add("ilgaemi.projects[1].name") { "plain" }
            registry.add("ilgaemi.projects[1].root") { plainRoot.toString() }
            registry.add("ilgaemi.projects[1].vault") { plainVault.toString() }
            registry.add("ilgaemi.projects[2].name") { "typo" }
            registry.add("ilgaemi.projects[2].root") { scratch.resolve("typo").toString() }
            registry.add("ilgaemi.projects[2].vault") { scratch.resolve("typo/no-such-vault").toString() }
        }
    }
}
