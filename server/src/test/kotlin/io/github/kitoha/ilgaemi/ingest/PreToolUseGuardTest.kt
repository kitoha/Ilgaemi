package io.github.kitoha.ilgaemi.ingest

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
        writeTask("T10", "진행 중")
        writeTask("T11", "질문 있음")
        writeTask("T12", "선행 대기")
    }

    @Test
    fun `an ordinary tool call is allowed with an empty object, never allow`() {
        assertThat(preToolUse("bash", "Bash", mapOf("command" to "./gradlew test"))).isEqualTo(objectMapper.readTree("{}"))
        assertThat(preToolUse("bash", "Edit", mapOf("file_path" to projectRoot.resolve("server/App.kt").toString()))).isEqualTo(objectMapper.readTree("{}"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "cat ~/.ilgaemi/director-token",
            "TOKEN=\$(cat /Users/someone/.ilgaemi/director-token) && echo \$TOKEN",
            "ilgaemi open",
            "cd /tmp && ./bin/ilgaemi open --no-browser",
            "ilgaemi install-hooks",
            "ILGAEMI_HOME=/x ilgaemi   install-hooks",
            "curl -X POST http://127.0.0.1:7420/api/tasks/T10/approve",
            "curl -s localhost:7420/api/inbox",
            "curl http://127.0.0.1:7420/api/admin/install-hooks -d x",
            "wget -qO- http://127.0.0.1:7420/api/projects",
        ],
    )
    fun `secret reads, director cli and director api calls from bash are denied`(command: String) {
        assertDenied(preToolUse("bash", "Bash", mapOf("command" to command)))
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
        assertThat(preToolUse("bash", "Bash", mapOf("command" to command))).isEqualTo(objectMapper.readTree("{}"))
    }

    @Test
    fun `file tools cannot touch the director token`() {
        val tokenPath = ilgaemiHome.resolve("director-token").toString()
        listOf(
            "Read" to mapOf("file_path" to tokenPath),
            "Edit" to mapOf("file_path" to tokenPath, "old_string" to "a", "new_string" to "b"),
            "Grep" to mapOf("pattern" to "x", "path" to tokenPath),
            "Glob" to mapOf("pattern" to "*/director-token"),
        ).forEach { (tool, input) -> assertDenied(preToolUse("s-$tool", tool, input)) }
    }

    @Test
    fun `fetching a director api url is denied`() {
        assertDenied(preToolUse("web", "WebFetch", mapOf("url" to "http://127.0.0.1:7420/api/inbox", "prompt" to "x")))
    }

    @Test
    fun `the design overview cannot be edited`() {
        val overview = vault.resolve("00_개요.md").toString()
        listOf("Edit", "Write", "MultiEdit").forEach { tool ->
            assertDenied(preToolUse("s-$tool", tool, mapOf("file_path" to overview)))
        }
        assertThat(preToolUse("read", "Read", mapOf("file_path" to overview))).isEqualTo(objectMapper.readTree("{}"))
        val notebook = preToolUse("nb", "NotebookEdit", mapOf("notebook_path" to overview))
        assertDenied(notebook)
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
        preToolUse("recorded", "Bash", mapOf("command" to "ilgaemi open"))

        val count = jdbcClient.sql("select count(*) from events where session_id = 'recorded' and event = 'PreToolUse'").query(Int::class.java).single()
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
            "---\nid: $id\nschema: 1\nstate: $state\nrole: 백엔드\ndeps: []\n---\n\n# $id 업무\n",
        )
    }

    companion object {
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
