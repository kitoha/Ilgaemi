package io.github.kitoha.ilgaemi.ingest

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ObjectNode
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class SessionTaskLinkTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var writerJdbcClient: JdbcClient

    @Autowired
    @Qualifier("readerJdbcClient")
    lateinit var readerJdbcClient: JdbcClient

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    private val token: String
        get() = Files.readString(ilgaemiHome.resolve("hook-token")).trim()

    @BeforeEach
    fun reset() {
        writerJdbcClient.sql("delete from events").update()
        writerJdbcClient.sql("delete from sessions").update()
        checkOut(alphaRoot, "main")
    }

    @Test
    fun `the task header links the session and records the role of that task`() {
        postHook("SessionStart", "session-start", alphaRoot, task = "T10")

        val session = sessionRow()
        assertThat(session["task_id"]).isEqualTo("T10")
        assertThat(session["role"]).isEqualTo("백엔드")
        assertThat(session["branch"]).isEqualTo("main")
    }

    @Test
    fun `an ilgaemi branch links the session when there is no header`() {
        checkOut(alphaRoot, "ilgaemi/T11")

        postHook("SessionStart", "session-start", alphaRoot)

        val session = sessionRow()
        assertThat(session["task_id"]).isEqualTo("T11")
        assertThat(session["role"]).isEqualTo("프런트")
        assertThat(session["branch"]).isEqualTo("ilgaemi/T11")
    }

    @Test
    fun `the header wins over the branch`() {
        checkOut(alphaRoot, "ilgaemi/T11")

        postHook("SessionStart", "session-start", alphaRoot, task = "T10")

        assertThat(sessionRow()["task_id"]).isEqualTo("T10")
        assertThat(sessionRow()["role"]).isEqualTo("백엔드")
    }

    @Test
    fun `an empty or blank task header counts as no header and falls back to the branch`() {
        checkOut(alphaRoot, "ilgaemi/T11")

        listOf("", "   ").forEach { header ->
            writerJdbcClient.sql("delete from sessions").update()

            postHook("SessionStart", "session-start", alphaRoot, task = header)

            assertThat(sessionRow()["task_id"]).describedAs("'$header'").isEqualTo("T11")
            assertThat(sessionRow()["role"]).describedAs("'$header'").isEqualTo("프런트")
        }
    }

    @Test
    fun `an empty task header on a later event keeps the link`() {
        postHook("SessionStart", "session-start", alphaRoot, task = "T10")

        postHook("PostToolUse", "post-tool-use-bash", alphaRoot, task = "")

        assertThat(sessionRow()["task_id"]).isEqualTo("T10")
        assertThat(sessionRow()["role"]).isEqualTo("백엔드")
    }

    @Test
    fun `a session without a link is only observed`() {
        listOf("session-start", "user-prompt-submit", "post-tool-use-bash", "stop").forEach { fixture ->
            postHook(eventOf(fixture), fixture, alphaRoot)
        }

        val session = sessionRow()
        assertThat(session["task_id"]).isNull()
        assertThat(session["role"]).isNull()
        assertThat(session["branch"]).isEqualTo("main")
        assertThat(session["state"]).isEqualTo("active")
        assertThat(eventCount()).isEqualTo(4)
    }

    @Test
    fun `a linked task without a role leaves the role empty`() {
        postHook("SessionStart", "session-start", alphaRoot, task = "T12")

        assertThat(sessionRow()["task_id"]).isEqualTo("T12")
        assertThat(sessionRow()["role"]).isNull()
    }

    @Test
    fun `task ids that are malformed or have no document do not link`() {
        listOf("T99", "abc", "ilgaemi/T10", " ").forEach { header ->
            writerJdbcClient.sql("delete from sessions").update()

            postHook("SessionStart", "session-start", alphaRoot, task = header)

            assertThat(sessionRow()["task_id"]).describedAs(header).isNull()
            assertThat(sessionRow()["role"]).describedAs(header).isNull()
        }
    }

    @Test
    fun `an ilgaemi branch naming a missing task does not link`() {
        checkOut(alphaRoot, "ilgaemi/T99")

        postHook("SessionStart", "session-start", alphaRoot)

        assertThat(sessionRow()["task_id"]).isNull()
        assertThat(sessionRow()["branch"]).isEqualTo("ilgaemi/T99")
    }

    @Test
    fun `a session first seen mid-way reads its branch then`() {
        checkOut(alphaRoot, "ilgaemi/T11")

        postHook("PostToolUse", "post-tool-use-bash", alphaRoot)

        assertThat(sessionRow()["task_id"]).isEqualTo("T11")
        assertThat(sessionRow()["branch"]).isEqualTo("ilgaemi/T11")
    }

    @Test
    fun `the branch is read when the session starts, not on every event`() {
        postHook("SessionStart", "session-start", alphaRoot)
        checkOut(alphaRoot, "ilgaemi/T11")

        postHook("PostToolUse", "post-tool-use-bash", alphaRoot)

        assertThat(sessionRow()["task_id"]).isNull()
        assertThat(sessionRow()["branch"]).isEqualTo("main")
    }

    @Test
    fun `a later event without the header keeps the link`() {
        postHook("SessionStart", "session-start", alphaRoot, task = "T10")

        postHook("PostToolUse", "post-tool-use-bash", alphaRoot)
        postHook("Stop", "stop", alphaRoot, stopHookActive = true)

        assertThat(sessionRow()["task_id"]).isEqualTo("T10")
        assertThat(sessionRow()["role"]).isEqualTo("백엔드")
    }

    @Test
    fun `a header naming another task moves the session and its role`() {
        postHook("SessionStart", "session-start", alphaRoot, task = "T10")

        postHook("PostToolUse", "post-tool-use-bash", alphaRoot, task = "T11")

        assertThat(sessionRow()["task_id"]).isEqualTo("T11")
        assertThat(sessionRow()["role"]).isEqualTo("프런트")
    }

    @Test
    fun `a restart with no link clears the earlier link`() {
        postHook("SessionStart", "session-start", alphaRoot, task = "T10")
        postHook("SessionEnd", "session-end", alphaRoot)

        postHook("SessionStart", "session-start", alphaRoot, source = "resume")

        assertThat(sessionRow()["task_id"]).isNull()
        assertThat(sessionRow()["role"]).isNull()
    }

    @Test
    fun `events from another project keep the session in the project it started in`() {
        postHook("SessionStart", "session-start", alphaRoot)

        postHook("PostToolUse", "post-tool-use-bash", betaRoot, task = "T10")

        val session = sessionRow()
        assertThat(session["project_id"]).isEqualTo(ALPHA)
        assertThat(session["cwd"]).isEqualTo(alphaRoot.toString())
        assertThat(session["task_id"]).isEqualTo("T10")
        assertThat(session["role"]).isEqualTo("백엔드")
        assertThat(eventCount()).isEqualTo(2)
    }

    @Test
    fun `a session start from another project moves the session there`() {
        postHook("SessionStart", "session-start", alphaRoot, task = "T10")

        postHook("SessionStart", "session-start", betaRoot, task = "T10", source = "resume")

        val session = sessionRow()
        assertThat(session["project_id"]).isEqualTo(BETA)
        assertThat(session["cwd"]).isEqualTo(betaRoot.toString())
        assertThat(session["role"]).isEqualTo("디자인")
        assertThat(session["branch"]).isNull()
    }

    private fun postHook(
        event: String,
        fixture: String,
        cwd: Path,
        task: String? = null,
        source: String? = null,
        stopHookActive: Boolean? = null,
    ) {
        val node = ClassPathResource("hooks/$fixture.json").inputStream.use { objectMapper.readTree(it) } as ObjectNode
        node.put("cwd", cwd.toString())
        stopHookActive?.let { node.put("stop_hook_active", it) }
        source?.let { node.put("source", it) }
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/hooks/$event"))
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer $token")
            .apply { task?.let { header(TASK_HEADER, it) } }
            .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(node)))
            .build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        assertThat(response.statusCode()).isEqualTo(200)
        val answer = objectMapper.readTree(response.body())
        if (event == "SessionStart") {
            assertThat(answer.propertyNames().asSequence().toList()).isSubsetOf("hookSpecificOutput")
            answer["hookSpecificOutput"]?.let { assertThat(it["hookEventName"].stringValue()).isEqualTo("SessionStart") }
        } else {
            assertThat(answer).isEqualTo(objectMapper.readTree("{}"))
        }
    }

    private fun eventOf(fixture: String): String =
        ClassPathResource("hooks/$fixture.json").inputStream.use { objectMapper.readTree(it) }
            .get("hook_event_name").stringValue()

    private fun eventCount(): Int =
        readerJdbcClient.sql("select count(*) from events").query(Int::class.java).single()

    private fun sessionRow(): Map<String, Any?> =
        readerJdbcClient.sql("select * from sessions where id = :id")
            .param("id", SESSION_ID)
            .query { rs, _ -> (1..rs.metaData.columnCount).associate { rs.metaData.getColumnName(it) to rs.getObject(it) } }
            .single()

    companion object {
        private const val TASK_HEADER = "X-Ilgaemi-Task"
        private const val ALPHA = "alpha"
        private const val BETA = "beta"
        private const val SESSION_ID = "200bf70a-6653-4dcf-ba98-5609b6e37c64"
        private val scratch: Path = Files.createTempDirectory("ilgaemi-link-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val alphaRoot: Path = Files.createDirectories(scratch.resolve("alpha")).also { root ->
            git(root, "init", "--quiet")
            writeTask(root, "T10", "role: 백엔드\n")
            writeTask(root, "T11", "role: 프런트\n")
            writeTask(root, "T12", "")
        }
        private val betaRoot: Path = Files.createDirectories(scratch.resolve("beta")).also { root ->
            writeTask(root, "T10", "role: 디자인\n")
        }

        private fun writeTask(root: Path, id: String, roleLine: String) {
            val tasks = Files.createDirectories(root.resolve("vault/업무"))
            Files.writeString(
                tasks.resolve("$id-sample.md"),
                "---\nid: $id\nschema: 1\nstate: 진행 중\n${roleLine}deps: []\n---\n\n# $id sample\n",
            )
        }

        private fun checkOut(root: Path, branch: String) = git(root, "symbolic-ref", "HEAD", "refs/heads/$branch")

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
            registry.add("ilgaemi.projects[0].name") { ALPHA }
            registry.add("ilgaemi.projects[0].root") { alphaRoot.toString() }
            registry.add("ilgaemi.projects[0].vault") { alphaRoot.resolve("vault").toString() }
            registry.add("ilgaemi.projects[1].name") { BETA }
            registry.add("ilgaemi.projects[1].root") { betaRoot.toString() }
            registry.add("ilgaemi.projects[1].vault") { betaRoot.resolve("vault").toString() }
        }
    }
}
