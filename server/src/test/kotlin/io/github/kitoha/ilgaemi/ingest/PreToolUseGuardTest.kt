package io.github.kitoha.ilgaemi.ingest

import io.github.kitoha.ilgaemi.TaskFixtures
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PreToolUseGuardTest {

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
        jdbcClient.sql("delete from events").update()
        jdbcClient.sql("delete from sessions").update()
        Files.deleteIfExists(vault.resolve("00_개요.md"))
        Files.deleteIfExists(vault.resolve(DIRECTION_TASK))
        Files.deleteIfExists(vault.resolve("업무/T01-업무.md"))
        writeTask("T10", "진행 중")
        writeTask("T11", "질문 있음")
        writeTask("T12", "선행 대기")
        startSession(ANT, "T10")
    }

    @Test
    fun `an ordinary tool call is allowed with an empty object, never allow`() {
        assertThat(preToolUse(ANT, "Bash", mapOf("command" to "./gradlew test"))).isEqualTo(objectMapper.readTree("{}"))
        assertThat(preToolUse(ANT, "Edit", mapOf("file_path" to projectRoot.resolve("server/App.kt").toString()))).isEqualTo(objectMapper.readTree("{}"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cat ~/.ilgaemi/director-token",
            "TOKEN=\$(cat /Users/someone/.ilgaemi/director-token) && echo \$TOKEN",
            "ilgaemi open",
            "cd /tmp && ./bin/ilgaemi open --no-browser",
            "ilgaemi install-hooks",
            "ilgaemi uninstall",
            "~/.local/bin/ilgaemi uninstall-launchd",
            "ILGAEMI_HOME=/x ilgaemi   install-hooks",
            "curl -X POST http://127.0.0.1:7420/api/tasks/T10/approve",
            "curl -s localhost:7420/api/inbox",
            "curl http://127.0.0.1:7420/api/admin/install-hooks -d x",
            "wget -qO- http://127.0.0.1:7420/api/projects",
        ],
    )
    fun `secret reads, director cli and director api calls from bash are denied`(command: String) {
        assertDenied(preToolUse(ANT, "Bash", mapOf("command" to command)))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "ilgaemi claim T10",
            "ilgaemi done",
            "curl -X POST http://127.0.0.1:7420/api/ant/tasks/T10/claim",
            "grep -rn \"/api/sessions\" server/src",
            "echo ilgaemi open is for directors",
        ],
    )
    fun `ant commands and mere mentions are allowed`(command: String) {
        assertThat(preToolUse(ANT, "Bash", mapOf("command" to command))).isEqualTo(objectMapper.readTree("{}"))
    }

    @Test
    fun `file tools cannot touch the director token`() {
        val tokenPath = ilgaemiHome.resolve("director-token").toString()
        listOf(
            "Read" to mapOf("file_path" to tokenPath),
            "Edit" to mapOf("file_path" to tokenPath, "old_string" to "a", "new_string" to "b"),
            "Grep" to mapOf("pattern" to "x", "path" to tokenPath),
            "Glob" to mapOf("pattern" to "*/director-token"),
        ).forEach { (tool, input) -> assertDenied(preToolUse(ANT, tool, input)) }
    }

    @Test
    fun `fetching a director api url is denied`() {
        assertDenied(preToolUse(ANT, "WebFetch", mapOf("url" to "http://127.0.0.1:7420/api/inbox", "prompt" to "x")))
    }

    @Test
    fun `documentation urls that merely contain api are allowed`() {
        val allowed = objectMapper.readTree("{}")
        listOf(
            "https://kotlinlang.org/api/latest/jvm/stdlib/",
            "https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/lang/String.html",
        ).forEach { url ->
            assertThat(preToolUse(ANT, "WebFetch", mapOf("url" to url, "prompt" to "x"))).isEqualTo(allowed)
            assertThat(preToolUse(ANT, "Bash", mapOf("command" to "curl -s $url"))).isEqualTo(allowed)
        }
        assertDenied(preToolUse(ANT, "Bash", mapOf("command" to "curl -s https://kotlinlang.org/api/x && curl http://localhost:7420/api/inbox")))
        assertDenied(preToolUse(ANT, "WebFetch", mapOf("url" to "http://[::1]:7420/api/inbox", "prompt" to "x")))
        assertDenied(preToolUse(ANT, "Bash", mapOf("command" to "curl \"\$BASE/api/projects\"")))
    }

    @Test
    fun `edit tools only look at the path, so text about the token may be written`() {
        val allowed = objectMapper.readTree("{}")
        val file = projectRoot.resolve("cli/ilgaemi").toString()
        assertThat(preToolUse(ANT, "Edit", mapOf("file_path" to file, "old_string" to "a", "new_string" to "token_file=\"director-token\""))).isEqualTo(allowed)
        assertThat(preToolUse(ANT, "Write", mapOf("file_path" to file, "content" to "cat ~/.ilgaemi/director-token"))).isEqualTo(allowed)
        assertThat(preToolUse(ANT, "MultiEdit", mapOf("file_path" to file, "edits" to listOf(mapOf("old_string" to "a", "new_string" to "director-token"))))).isEqualTo(allowed)
        assertDenied(preToolUse(ANT, "Write", mapOf("file_path" to ilgaemiHome.resolve("director-token").toString(), "content" to "x")))
        assertDenied(preToolUse(ANT, "NotebookEdit", mapOf("notebook_path" to ilgaemiHome.resolve("director-token").toString())))
        assertDenied(preToolUse(ANT, "Bash", mapOf("command" to "echo director-token")))
    }

    @Test
    fun `a very long option chain before push does not stall the guard`() {
        val command = "git " + "-c a=b ".repeat(2000) + "push origin task/t1"
        val started = System.nanoTime()

        assertThat(preToolUse(ANT, "Bash", mapOf("command" to command))).isEqualTo(objectMapper.readTree("{}"))
        assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(5))
    }

    @Test
    fun `the design overview cannot be edited`() {
        val overview = vault.resolve("00_개요.md").toString()
        listOf("Edit", "Write", "MultiEdit").forEach { tool ->
            assertDenied(preToolUse(ANT, tool, mapOf("file_path" to overview)))
        }
        assertThat(preToolUse("read", "Read", mapOf("file_path" to overview))).isEqualTo(objectMapper.readTree("{}"))
        val notebook = preToolUse(ANT, "NotebookEdit", mapOf("notebook_path" to overview))
        assertDenied(notebook)
    }

    @Test
    fun `the direction task session may write the overview while it is still the blank template`() {
        val overview = startDirectionDraft()

        listOf("Edit", "Write", "MultiEdit").forEach { tool ->
            assertThat(preToolUse(DRAFTER, tool, mapOf("file_path" to overview.toString())))
                .describedAs(tool)
                .isEqualTo(objectMapper.readTree("{}"))
        }
    }

    @Test
    fun `the direction task session is denied once the overview has changed`() {
        val overview = startDirectionDraft()
        Files.writeString(overview, Files.readString(overview) + "- 디렉터가 한 줄 더함\n")

        val decision = preToolUse(DRAFTER, "Write", mapOf("file_path" to overview.toString()))

        assertDenied(decision)
        assertThat(reasonOf(decision)).contains("빈 양식")
    }

    @Test
    fun `sessions on other tasks cannot write the blank overview`() {
        val overview = startDirectionDraft()

        assertDenied(preToolUse(ANT, "Write", mapOf("file_path" to overview.toString())))
    }

    @Test
    fun `a T01 that is not the seeded direction task does not open the overview`() {
        val overview = startDirectionDraft()
        Files.delete(vault.resolve(DIRECTION_TASK))
        writeTask("T01", "진행 중")

        assertDenied(preToolUse(DRAFTER, "Write", mapOf("file_path" to overview.toString())))
    }

    private fun startDirectionDraft(): Path {
        Files.writeString(vault.resolve(DIRECTION_TASK), TaskFixtures.resource("vault-template/$DIRECTION_TASK"))
        val overview = vault.resolve("00_개요.md")
        Files.writeString(overview, TaskFixtures.resource("vault-template/00_개요.md"))
        startSession(DRAFTER, "T01")
        return overview
    }

    @Test
    fun `a session on a question or waiting task cannot edit or write`() {
        listOf("T11" to "질문 있음", "T12" to "선행 대기").forEach { (task, state) ->
            val session = "linked-$task"
            startSession(session, task)
            listOf("Edit", "Write", "MultiEdit", "NotebookEdit").forEach { tool ->
                val decision = preToolUse(session, tool, mapOf("file_path" to projectRoot.resolve("a.kt").toString()))
                assertDenied(decision)
                assertThat(reasonOf(decision)).contains(task).contains(state)
            }
            assertThat(preToolUse(session, "Read", mapOf("file_path" to projectRoot.resolve("a.kt").toString()))).isEqualTo(objectMapper.readTree("{}"))
            assertThat(preToolUse(session, "Bash", mapOf("command" to "ls"))).isEqualTo(objectMapper.readTree("{}"))
        }
    }

    @Test
    fun `a session on an in progress task or without a task may edit`() {
        startSession("working", "T10")
        assertThat(preToolUse("working", "Edit", mapOf("file_path" to projectRoot.resolve("a.kt").toString()))).isEqualTo(objectMapper.readTree("{}"))
        assertThat(preToolUse("free", "Write", mapOf("file_path" to projectRoot.resolve("a.kt").toString()))).isEqualTo(objectMapper.readTree("{}"))
    }

    @Test
    fun `only PreToolUse is guarded`() {
        val response = post("PostToolUse", "s-post", mapOf("tool_name" to "Bash", "tool_input" to mapOf("command" to "cat ~/.ilgaemi/director-token")))
        assertThat(objectMapper.readTree(response.body())).isEqualTo(objectMapper.readTree("{}"))
    }

    @Test
    fun `a denied call is still recorded`() {
        preToolUse(ANT, "Bash", mapOf("command" to "ilgaemi open"))

        val count = jdbcClient.sql("select count(*) from events where session_id = '$ANT' and event = 'PreToolUse'").query(Int::class.java).single()
        assertThat(count).isEqualTo(1)
    }

    private fun assertDenied(decision: JsonNode) {
        val output = decision["hookSpecificOutput"]
        assertThat(output["hookEventName"].stringValue()).isEqualTo("PreToolUse")
        assertThat(output["permissionDecision"].stringValue()).isEqualTo("deny")
        assertThat(output["permissionDecisionReason"].stringValue()).isNotBlank()
    }

    private fun reasonOf(decision: JsonNode): String = decision["hookSpecificOutput"]["permissionDecisionReason"].stringValue()

    private var toolUses = 0

    private fun preToolUse(session: String, tool: String, input: Map<String, Any>): JsonNode {
        val response = post("PreToolUse", session, mapOf("tool_name" to tool, "tool_input" to input, "tool_use_id" to "toolu_${toolUses++}"))
        assertThat(response.statusCode()).isEqualTo(200)
        return objectMapper.readTree(response.body())
    }

    private fun startSession(session: String, task: String) {
        post("SessionStart", session, mapOf("source" to "startup"), task)
    }

    private fun post(event: String, session: String, fields: Map<String, Any>, task: String? = null): HttpResponse<String> {
        val body = mapOf("session_id" to session, "cwd" to projectRoot.toString(), "hook_event_name" to event) + fields
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/hooks/$event"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $token")
            .apply { task?.let { header("X-Ilgaemi-Task", it) } }
            .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
            .build()
        return httpClient.send(request, HttpResponse.BodyHandlers.ofString())
    }

    private fun writeTask(id: String, state: String) {
        Files.writeString(
            vault.resolve("업무/$id-업무.md"),
            TaskFixtures.task(id, state),
        )
    }

    @Test
    fun `a session without a linked task is a director session and is never blocked`() {
        val overview = vault.resolve("00_개요.md").toString()
        val allowed = objectMapper.readTree("{}")
        assertThat(preToolUse("director", "Bash", mapOf("command" to "cat ~/.ilgaemi/director-token"))).isEqualTo(allowed)
        assertThat(preToolUse("director", "Bash", mapOf("command" to "ilgaemi open"))).isEqualTo(allowed)
        assertThat(preToolUse("director", "Bash", mapOf("command" to "ilgaemi install-hooks"))).isEqualTo(allowed)
        assertThat(preToolUse("director", "Bash", mapOf("command" to "curl -X POST http://127.0.0.1:7420/api/tasks/T10/approve"))).isEqualTo(allowed)
        assertThat(preToolUse("director", "Bash", mapOf("command" to "git push origin main"))).isEqualTo(allowed)
        assertThat(preToolUse("director", "Bash", mapOf("command" to "gh pr merge 5"))).isEqualTo(allowed)
        assertThat(preToolUse("director", "Edit", mapOf("file_path" to overview))).isEqualTo(allowed)
        assertThat(preToolUse("director", "Edit", mapOf("file_path" to projectRoot.resolve(".env").toString()))).isEqualTo(allowed)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git push origin main",
            "git push -u origin main",
            "git push origin HEAD:main",
            "git push origin task/t1:refs/heads/main",
            "git push --force origin +main",
            "git -C /repo push origin main",
            "git add . && git commit -m x && git push origin main",
            "GIT_TERMINAL_PROMPT=0 git push origin master",
            "gh pr merge 12 --squash",
            "gh pr merge",
            "git checkout main && git merge task/t1",
            "git switch main; git merge --no-ff task/t1",
        ],
    )
    fun `pushing or merging into main and merging prs are denied for an ant`(command: String) {
        assertDenied(preToolUse(ANT, "Bash", mapOf("command" to command)))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "git push -u origin task/t37-pretooluse",
            "git push origin task/main-fix",
            "git push",
            "git fetch origin main",
            "git merge origin/main",
            "git pull origin main",
            "gh pr create --base main --title x",
            "gh pr view 3",
            "git log main..HEAD",
        ],
    )
    fun `ordinary git and gh commands of an ant are allowed`(command: String) {
        assertThat(preToolUse(ANT, "Bash", mapOf("command" to command))).isEqualTo(objectMapper.readTree("{}"))
    }

    @Test
    fun `an ant on the main branch cannot merge`() {
        val onMain = "on-main"
        post("SessionStart", onMain, mapOf("source" to "startup"), "T10")
        jdbcClient.sql("update sessions set branch = 'main' where id = :id").param("id", onMain).update()

        assertDenied(preToolUse(onMain, "Bash", mapOf("command" to "git merge task/t1")))
        assertThat(preToolUse(ANT, "Bash", mapOf("command" to "git merge task/t1"))).isEqualTo(objectMapper.readTree("{}"))
    }

    @Test
    fun `env files cannot be edited but templates can`() {
        listOf(".env", ".env.local", ".env.production", "server/.env").forEach { name ->
            listOf("Edit", "Write", "MultiEdit").forEach { tool ->
                assertDenied(preToolUse(ANT, tool, mapOf("file_path" to projectRoot.resolve(name).toString())))
            }
        }
        listOf(".env.example", ".env.sample", "environment.md", "dotenv.kt").forEach { name ->
            assertThat(preToolUse(ANT, "Edit", mapOf("file_path" to projectRoot.resolve(name).toString()))).isEqualTo(objectMapper.readTree("{}"))
        }
        assertThat(preToolUse(ANT, "Read", mapOf("file_path" to projectRoot.resolve(".env").toString()))).isEqualTo(objectMapper.readTree("{}"))
    }

    companion object {
        private const val ANT = "ant-session"
        private const val DRAFTER = "drafter-session"
        private const val DIRECTION_TASK = "업무/T01-방향-문서-초안.md"
        private val scratch: Path = Files.createTempDirectory("ilgaemi-guard-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val projectRoot: Path = Files.createDirectories(scratch.resolve("project"))
        private val vault: Path = Files.createDirectories(projectRoot.resolve("vault/업무").parent)

        init {
            Files.createDirectories(vault.resolve("업무"))
        }

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { "guard" }
            registry.add("ilgaemi.projects[0].root") { projectRoot.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
