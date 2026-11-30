package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.InvalidTransitionException
import io.github.kitoha.ilgaemi.task.TaskChange
import io.github.kitoha.ilgaemi.task.TaskCommands
import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskStateChanged
import io.github.kitoha.ilgaemi.task.UnknownTaskStateException
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Import
import org.springframework.context.event.EventListener
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.io.path.deleteRecursively

@SpringBootTest
@Import(TaskTransitionsTest.Recorder::class)
class TaskTransitionsTest {

    @Autowired
    lateinit var commands: TaskCommands

    @Autowired
    lateinit var documents: TaskDocuments

    @Autowired
    lateinit var jdbcClient: JdbcClient

    @Autowired
    lateinit var recorder: Recorder

    @BeforeEach
    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    fun resetVault() {
        vault.resolve("업무").deleteRecursively()
        Files.createDirectories(vault.resolve("업무"))
        jdbcClient.sql("delete from task_transitions").update()
        jdbcClient.sql("delete from task_deps").update()
        jdbcClient.sql("delete from tasks").update()
        recorder.changes.clear()
    }

    @Test
    fun `claim moves the document to in progress and records who moved it`() {
        writeTask("T20", "할 일")

        val change = commands.apply(PROJECT, id("T20"), TaskEvent.Claim)

        assertThat(change).isInstanceOf(TaskChange.Moved::class.java)
        assertThat(stateOf("T20")).isEqualTo("진행 중")
        assertThat(transitions()).containsExactly(Row("T20", "할 일", "진행 중", "ant", null))
        assertThat(recorder.changes.map { it.taskId to it.to }).containsExactly(id("T20") to TaskState.IN_PROGRESS)
        assertThat(Files.readString(docOf("T20"))).contains("# T20 업무").contains("본문은 그대로")
    }

    @Test
    fun `rejected transition leaves the document and the log untouched`() {
        writeTask("T20", "완료")
        val before = Files.readString(docOf("T20"))

        assertThatThrownBy { commands.apply(PROJECT, id("T20"), TaskEvent.Claim) }
            .isInstanceOf(InvalidTransitionException::class.java)
            .hasMessageContaining("'완료' 상태에서는 착수")

        assertThat(Files.readString(docOf("T20"))).isEqualTo(before)
        assertThat(transitions()).isEmpty()
    }

    @Test
    fun `reason from the event is kept in the transition log`() {
        writeTask("T20", "리뷰 대기")

        commands.apply(PROJECT, id("T20"), TaskEvent.Reject("테스트가 없어요"))

        assertThat(transitions()).containsExactly(Row("T20", "리뷰 대기", "할 일", "director", "테스트가 없어요"))
    }

    @Test
    fun `done keeps the task in progress until verification passes`() {
        writeTask("T20", "진행 중")

        val change = commands.apply(PROJECT, id("T20"), TaskEvent.Done)

        assertThat(change).isEqualTo(TaskChange.Kept(id("T20"), TaskState.IN_PROGRESS))
        assertThat(stateOf("T20")).isEqualTo("진행 중")
        assertThat(transitions()).isEmpty()
    }

    @Test
    fun `unknown state in the document is reported instead of guessed`() {
        writeTask("T20", "진행중")

        assertThatThrownBy { commands.apply(PROJECT, id("T20"), TaskEvent.Claim) }
            .isInstanceOf(UnknownTaskStateException::class.java)
    }

    @Test
    fun `approving the last dependency releases waiting tasks automatically`() {
        writeTask("T18", "리뷰 대기")
        writeTask("T07", "완료")
        writeTask("T20", "선행 대기", deps = listOf("T18"))
        writeTask("T21", "선행 대기", deps = listOf("T07", "T18"))

        commands.apply(PROJECT, id("T18"), TaskEvent.Approve)

        assertThat(stateOf("T18")).isEqualTo("완료")
        assertThat(stateOf("T20")).isEqualTo("할 일")
        assertThat(stateOf("T21")).isEqualTo("할 일")
        assertThat(transitions()).containsExactly(
            Row("T18", "리뷰 대기", "완료", "director", null),
            Row("T20", "선행 대기", "할 일", "system", "선행 T18 완료"),
            Row("T21", "선행 대기", "할 일", "system", "선행 T18 완료"),
        )
    }

    @Test
    fun `waiting tasks stay while another dependency is unfinished or unrelated`() {
        writeTask("T18", "리뷰 대기")
        writeTask("T19", "진행 중")
        writeTask("T20", "선행 대기", deps = listOf("T18", "T19"))
        writeTask("T22", "선행 대기", deps = listOf("T19"))
        writeTask("T23", "할 일", deps = listOf("T18"))
        writeTask("T24", "선행 대기", deps = listOf("T18", "T99"))

        commands.apply(PROJECT, id("T18"), TaskEvent.Approve)

        assertThat(stateOf("T20")).isEqualTo("선행 대기")
        assertThat(stateOf("T22")).isEqualTo("선행 대기")
        assertThat(stateOf("T23")).isEqualTo("할 일")
        assertThat(stateOf("T24")).isEqualTo("선행 대기")
        assertThat(transitions().map { it.taskId }).containsExactly("T18")
    }

    @Test
    fun `release can be asked again for a task completed elsewhere`() {
        writeTask("T18", "완료")
        writeTask("T20", "선행 대기", deps = listOf("T18"))

        val released = commands.releaseDependentsOf(PROJECT, id("T18"))

        assertThat(released).containsExactly(id("T20"))
        assertThat(stateOf("T20")).isEqualTo("할 일")
        assertThat(commands.releaseDependentsOf(PROJECT, id("T18"))).isEmpty()
    }

    private fun writeTask(id: String, state: String, deps: List<String> = emptyList()) {
        Files.writeString(
            docOf(id),
            listOf(
                "---",
                "id: $id",
                "schema: 1",
                "state: $state",
                "role: 백엔드",
                "deps: [${deps.joinToString(", ")}]",
                "---",
                "",
                "# $id 업무",
                "",
                "본문은 그대로",
                "",
            ).joinToString("\n"),
        )
    }

    private fun stateOf(id: String): String = documents.read(PROJECT, id(id))!!.document.state

    private fun docOf(id: String): Path = vault.resolve("업무/$id-업무.md")

    private fun id(raw: String) = TaskId.of(raw)

    private fun transitions(): List<Row> =
        jdbcClient.sql("select task_id, from_state, to_state, actor, reason from task_transitions where project_id = :p order by id")
            .param("p", PROJECT)
            .query { rs, _ ->
                Row(rs.getString("task_id"), rs.getString("from_state"), rs.getString("to_state"), rs.getString("actor"), rs.getString("reason"))
            }
            .list()

    data class Row(val taskId: String, val from: String, val to: String, val actor: String, val reason: String?)

    @TestConfiguration
    class Recorder {
        val changes = CopyOnWriteArrayList<TaskStateChanged>()

        @EventListener
        fun on(change: TaskStateChanged) {
            changes += change
        }
    }

    companion object {
        private const val PROJECT = "alpha"
        private val base: Path = Files.createTempDirectory("ilgaemi-task-test")
        private val vault: Path = Files.createDirectories(base.resolve("alpha/vault"))

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.db") { base.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { PROJECT }
            registry.add("ilgaemi.projects[0].root") { vault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
