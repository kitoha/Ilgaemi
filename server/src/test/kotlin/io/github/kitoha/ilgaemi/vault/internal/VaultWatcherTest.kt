package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.DirectorLogin.asDirector
import io.github.kitoha.ilgaemi.vault.TaskDocumentChanged
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.deleteRecursively

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(VaultWatcherTest.Recorder::class)
class VaultWatcherTest {

    @LocalServerPort
    var port: Int = 0

    @Autowired
    lateinit var watcher: VaultWatcher

    @Autowired
    lateinit var documents: TaskDocuments

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Autowired
    lateinit var recorder: Recorder

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun reset() {
        vault.resolve("업무").deleteRecursively()
        Files.createDirectories(vault.resolve("업무"))
        listOf("task_transitions", "task_deps", "tasks").forEach { jdbcClient.sql("delete from $it").update() }
        watcher.tick()
        recorder.changes.clear()
    }

    @Test
    fun `own writes are not taken for human edits`() {
        humanWrite("T20", "할 일")
        watcher.tick()
        recorder.changes.clear()
        val stored = documents.read(PROJECT, TaskId.of("T20"))!!

        documents.update(PROJECT, TaskId.of("T20"), stored.hash) { it.copy(state = "진행 중") }
        jdbcClient.sql("update tasks set content_hash = 'stale', state = '할 일' where id = 'T20'").update()
        watcher.tick()

        assertThat(recorder.changes).isEmpty()
        assertThat(cachedState("T20")).isEqualTo("진행 중")
        assertThat(transitions()).isEmpty()
    }

    @Test
    fun `human edit updates the cache and records a manual transition`() {
        humanWrite("T20", "할 일")
        watcher.tick()
        assertThat(recorder.changes.single().previousState).isNull()
        assertThat(transitions()).isEmpty()

        humanWrite("T20", "진행 중")
        watcher.tick()

        assertThat(cachedState("T20")).isEqualTo("진행 중")
        assertThat(recorder.changes.last()).isEqualTo(
            TaskDocumentChanged(PROJECT, TaskId.of("T20"), "업무/T20-업무.md", "할 일", "진행 중", suspectedOverwrite = false),
        )
        assertThat(transitions()).containsExactly(listOf("T20", "할 일", "진행 중", "manual", null))
    }

    @Test
    fun `body only edits refresh the cache without a transition`() {
        humanWrite("T20", "할 일")
        watcher.tick()

        humanWrite("T20", "할 일", body = "고친 본문")
        watcher.tick()

        assertThat(cachedHash("T20")).isEqualTo(ContentHash.of(Files.readAllBytes(docOf("T20"))))
        assertThat(transitions()).isEmpty()
    }

    @Test
    fun `marking a task done by hand releases the tasks waiting on it`() {
        humanWrite("T18", "진행 중")
        humanWrite("T20", "선행 대기", deps = listOf("T18"))
        watcher.tick()

        humanWrite("T18", "완료")
        watcher.tick()

        assertThat(stateOnDisk("T20")).isEqualTo("할 일")
        assertThat(transitions()).containsExactly(
            listOf("T18", "진행 중", "완료", "manual", null),
            listOf("T20", "선행 대기", "할 일", "system", "선행 T18 완료"),
        )
        watcher.tick()
        assertThat(transitions()).hasSize(2)
    }

    @Test
    fun `a different hash right after our own write is flagged as a possibly lost edit`() {
        humanWrite("T20", "할 일")
        watcher.tick()
        val stored = documents.read(PROJECT, TaskId.of("T20"))!!
        documents.update(PROJECT, TaskId.of("T20"), stored.hash) { it.copy(state = "진행 중") }

        humanWrite("T20", "막힘")
        watcher.tick()

        assertThat(recorder.changes.last().suspectedOverwrite).isTrue()
        assertThat(transitions().single()[4] as String).contains("덮인 편집")
    }

    @Test
    fun `deleted documents leave the cache`() {
        humanWrite("T20", "할 일")
        humanWrite("T21", "할 일")
        watcher.tick()

        Files.delete(docOf("T21"))
        watcher.tick()

        assertThat(cachedIds()).containsExactly("T20")
    }

    @Test
    fun `rebuild empties the cache and reads the whole vault again`() {
        humanWrite("T20", "할 일")
        humanWrite("T21", "진행 중")
        Files.writeString(vault.resolve("업무/broken.md"), "---\nid: X1\nstate: 할 일\n---\n")
        jdbcClient.sql(
            "insert into tasks (project_id, id, title, state, doc_path, content_hash, mtime) values (:p, 'T99', 'x', '완료', 'gone.md', 'h', 0)",
        ).param("p", PROJECT).update()

        val response = HttpClient.newHttpClient().send(
            HttpRequest.newBuilder(URI.create("http://127.0.0.1:$port/api/admin/rebuild")).asDirector(port, base.resolve(".ilgaemi")).POST(HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString(),
        )

        assertThat(response.statusCode()).isEqualTo(200)
        assertThat(response.body()).contains("\"tasks\":2").contains("\"invalidDocuments\":1")
        assertThat(cachedIds()).containsExactly("T20", "T21")
        assertThat(cachedState("T21")).isEqualTo("진행 중")
        watcher.tick()
        assertThat(recorder.changes).isEmpty()
    }

    @Test
    fun `read and update go straight to the known path of a task`() {
        humanWrite("T18", "할 일", file = "업무/T18-b.md")
        assertThat(documents.read(PROJECT, TaskId.of("T18"))!!.docPath).isEqualTo("업무/T18-b.md")
        humanWrite("T18", "진행 중", file = "업무/T18-a.md")

        val stored = documents.read(PROJECT, TaskId.of("T18"))!!

        assertThat(stored.docPath).isEqualTo("업무/T18-b.md")
        assertThat(stored.document.state).isEqualTo("할 일")
        Files.delete(vault.resolve("업무/T18-b.md"))
        assertThat(documents.read(PROJECT, TaskId.of("T18"))!!.docPath).isEqualTo("업무/T18-a.md")
    }

    private fun humanWrite(
        id: String,
        state: String,
        deps: List<String> = emptyList(),
        body: String = "본문",
        file: String = "업무/$id-업무.md",
    ) {
        val path = vault.resolve(file)
        val previous = if (Files.exists(path)) Files.getLastModifiedTime(path).toMillis() else 0L
        Files.writeString(
            path,
            "---\nid: $id\nschema: 1\nstate: $state\nrole: 백엔드\ndeps: [${deps.joinToString(", ")}]\n---\n\n# $id 업무\n\n$body\n",
        )
        val now = Files.getLastModifiedTime(path).toMillis()
        if (now <= previous) Files.setLastModifiedTime(path, FileTime.fromMillis(previous + 1_000))
    }

    private fun docOf(id: String): Path = vault.resolve("업무/$id-업무.md")

    private fun stateOnDisk(id: String): String = Regex("(?m)^state: (.*)$").find(Files.readString(docOf(id)))!!.groupValues[1]

    private fun cachedState(id: String): String? = cachedColumn(id, "state")

    private fun cachedHash(id: String): String? = cachedColumn(id, "content_hash")

    private fun cachedColumn(id: String, column: String): String? =
        jdbcClient.sql("select $column from tasks where project_id = :p and id = :id")
            .param("p", PROJECT).param("id", id)
            .query(String::class.java).optional().orElse(null)

    private fun cachedIds(): List<String?> =
        jdbcClient.sql("select id from tasks where project_id = :p order by id").param("p", PROJECT).query(String::class.java).list()

    private fun transitions(): List<List<Any?>> =
        jdbcClient.sql("select task_id, from_state, to_state, actor, reason from task_transitions order by id")
            .query { rs, _ -> listOf(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5)) }
            .list()

    @TestConfiguration
    class Recorder {
        val changes = CopyOnWriteArrayList<TaskDocumentChanged>()

        @EventListener
        fun on(change: TaskDocumentChanged) {
            changes += change
        }
    }

    companion object {
        private const val PROJECT = "alpha"
        private val base: Path = Files.createTempDirectory("ilgaemi-watch-test").toRealPath()
        private val vault: Path = Files.createDirectories(base.resolve("alpha/vault"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { base.resolve(".ilgaemi").toString() }
            registry.add("ilgaemi.db") { base.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { PROJECT }
            registry.add("ilgaemi.projects[0].root") { vault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
