package io.github.kitoha.ilgaemi.api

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

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class InboxAttentionTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var objectMapper: ObjectMapper

    @Autowired
    lateinit var jdbcClient: JdbcClient

    private val httpClient: HttpClient = HttpClient.newHttpClient()

    @BeforeEach
    fun reset() {
        jdbcClient.sql("delete from events").update()
        jdbcClient.sql("delete from sessions").update()
        writeTask("T10", "진행 중", record = false)
        writeTask("T11", "리뷰 대기", record = true)
    }

    @Test
    fun `a session that ended while its task has no record shows up in the inbox`() {
        insertSession("s1", "T10", "ended", endedAgo = Duration.ofMinutes(5))

        val attention = attention()

        assertThat(attention).hasSize(1)
        assertThat(attention[0]["kind"].stringValue()).isEqualTo("record-missing")
        assertThat(attention[0]["sessionId"].stringValue()).isEqualTo("s1")
        assertThat(attention[0]["taskId"].stringValue()).isEqualTo("T10")
        assertThat(attention[0]["reason"].stringValue()).contains("퇴근 기록이 덜 됐어요")
    }

    @Test
    fun `a session whose task has problem, solution and confirmation is not flagged`() {
        insertSession("s1", "T11", "ended", endedAgo = Duration.ofMinutes(5))

        assertThat(attention()).isEmpty()
    }

    @Test
    fun `the flag goes away once the record is written`() {
        insertSession("s1", "T10", "ended", endedAgo = Duration.ofMinutes(5))
        assertThat(attention()).hasSize(1)

        writeTask("T10", "진행 중", record = true)

        assertThat(attention()).isEmpty()
    }

    @Test
    fun `only the latest ended session of a task is reported`() {
        insertSession("old", "T10", "ended", endedAgo = Duration.ofHours(3))
        insertSession("new", "T10", "ended", endedAgo = Duration.ofMinutes(5))

        assertThat(attention().map { it["sessionId"].stringValue() }).containsExactly("new")
    }

    @Test
    fun `sessions that ended long ago or are still talking are left alone`() {
        insertSession("ancient", "T10", "ended", endedAgo = Duration.ofDays(8))
        insertSession("live", "T10", "active", lastEventAgo = Duration.ofMinutes(1))

        assertThat(attention()).isEmpty()
    }

    @Test
    fun `an active session that went silent without ending is reported as disconnected`() {
        insertSession("silent", "T11", "active", lastEventAgo = Duration.ofMinutes(45))

        val attention = attention()

        assertThat(attention).hasSize(1)
        assertThat(attention[0]["kind"].stringValue()).isEqualTo("disconnected")
        assertThat(attention[0]["sessionId"].stringValue()).isEqualTo("silent")
        assertThat(attention[0]["reason"].stringValue()).isEqualTo("30분 넘게 아무 신호가 없어요.")
    }

    @Test
    fun `tasks that stopped to ask, wait or because of a block are not missing a record`() {
        listOf("질문 있음", "선행 대기", "막힘").forEachIndexed { index, state ->
            val id = "T2$index"
            writeTask(id, state, record = false)
            insertSession("s$index", id, "ended", endedAgo = Duration.ofMinutes(5))
        }

        assertThat(attention()).isEmpty()
    }

    @Test
    fun `a newer active session on the same task means the work goes on`() {
        insertSession("ended", "T10", "ended", endedAgo = Duration.ofMinutes(20))
        insertSession("continuing", "T10", "active", lastEventAgo = Duration.ofMinutes(1))

        assertThat(attention()).isEmpty()
    }

    @Test
    fun `an active session that started before the ended one does not hide it`() {
        insertSession("long-running", "T10", "active", lastEventAgo = Duration.ofMinutes(1), startedAgo = Duration.ofHours(5))
        insertSession("ended", "T10", "ended", endedAgo = Duration.ofMinutes(20))

        assertThat(attention().map { it["sessionId"].stringValue() }).containsExactly("ended")
    }

    @Test
    fun `a session that went silent long ago is no longer reported`() {
        insertSession("stale", "T11", "active", lastEventAgo = Duration.ofDays(8))
        insertSession("recent", "T11", "active", lastEventAgo = Duration.ofDays(2))

        assertThat(attention().map { it["sessionId"].stringValue() }).containsExactly("recent")
    }

    @Test
    fun `sessions without a task are the director's own and are never reported`() {
        insertSession("loose", null, "ended", endedAgo = Duration.ofMinutes(5))
        insertEdit("loose", "tu1", "/work/a.kt")
        insertSession("quiet", null, "active", lastEventAgo = Duration.ofHours(2))

        assertThat(attention()).isEmpty()
    }

    private fun attention(): List<JsonNode> {
        val request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/inbox")).asDirector(port, ilgaemiHome).GET().build()
        val response = httpClient.send(request, HttpResponse.BodyHandlers.ofString())
        assertThat(response.statusCode()).isEqualTo(200)
        return objectMapper.readTree(response.body())["attention"].values().toList()
    }

    private fun insertSession(
        id: String,
        taskId: String?,
        state: String,
        endedAgo: Duration? = null,
        lastEventAgo: Duration? = null,
        startedAgo: Duration? = null,
    ) {
        val now = Instant.now()
        val endedAt = endedAgo?.let { now.minus(it).toEpochMilli() }
        val lastEventAt = (lastEventAgo?.let { now.minus(it) } ?: endedAgo?.let { now.minus(it) } ?: now).toEpochMilli()
        jdbcClient.sql(
            """
            insert into sessions (id, project_id, task_id, role, cwd, state, started_at, last_event_at, ended_at)
            values (:id, 'alpha', :taskId, '백엔드', '/work', :state, :startedAt, :lastEventAt, :endedAt)
            """.trimIndent(),
        )
            .param("id", id)
            .param("taskId", taskId)
            .param("state", state)
            .param("startedAt", startedAgo?.let { now.minus(it).toEpochMilli() } ?: (lastEventAt - 60_000))
            .param("lastEventAt", lastEventAt)
            .param("endedAt", endedAt)
            .update()
    }

    private fun insertEdit(sessionId: String, toolUseId: String, file: String) {
        jdbcClient.sql(
            """
            insert into events (session_id, seq, event, tool_use_id, received_at, payload)
            values (:sessionId, (select coalesce(max(seq), 0) + 1 from events where session_id = :sessionId),
                    'PostToolUse', :toolUseId, 1, :payload)
            """.trimIndent(),
        )
            .param("sessionId", sessionId)
            .param("toolUseId", toolUseId)
            .param("payload", """{"tool_name":"Edit","tool_input":{"file_path":"$file"}}""")
            .update()
    }

    private fun writeTask(id: String, state: String, record: Boolean) {
        val solution = if (record) "\n## 해결\n- 했어요\n- 확인: 테스트 통과\n" else ""
        Files.writeString(
            vault.resolve("업무/$id-업무.md"),
            "---\nid: $id\nschema: 1\nstate: $state\nrole: 백엔드\ndeps: []\n---\n\n# $id 업무\n\n## 문제\n- 문제\n$solution",
        )
    }

    companion object {
        private val scratch: Path = Files.createTempDirectory("ilgaemi-attention-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val vault: Path = Files.createDirectories(scratch.resolve("alpha/vault/업무")).parent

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
