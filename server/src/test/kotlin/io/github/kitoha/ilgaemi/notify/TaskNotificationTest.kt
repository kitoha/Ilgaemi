package io.github.kitoha.ilgaemi.notify

import io.github.kitoha.ilgaemi.TaskFixtures
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.TaskCommands
import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.vault.TaskId
import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Import(TaskNotificationTest.RecordingSenderConfiguration::class)
class TaskNotificationTest {

    @Autowired
    lateinit var commands: TaskCommands

    @Autowired
    lateinit var sender: RecordingSender

    @Autowired
    lateinit var activeConfig: ActiveConfig

    @BeforeEach
    fun reset() {
        sender.sent.clear()
        sender.failing = false
        enableNotifications(true)
    }

    @Test
    fun `a question is announced with the task title`() {
        writeTask("T10", "진행 중")

        commands.apply(PROJECT, TaskId.of("T10"), TaskEvent.Ask("어느 쪽으로 할까요?"))

        val notification = awaitOne()
        assertThat(notification.title).isEqualTo("질문이 있어요 · alpha")
        assertThat(notification.body).startsWith("T10 ").hasSizeGreaterThan("T10 ".length)
        assertThat(notification.projectId).isEqualTo("alpha")
        assertThat(notification.taskId).isEqualTo("T10")
    }

    @Test
    fun `a blocked task and a task ready for review are announced`() {
        writeTask("T11", "진행 중")
        writeTask("T12", "진행 중")

        commands.apply(PROJECT, TaskId.of("T11"), TaskEvent.Fail("빌드가 안 돼요"))
        commands.apply(PROJECT, TaskId.of("T12"), TaskEvent.VerifyPassed())

        await().atMost(WAIT).untilAsserted {
            assertThat(sender.sent.map { it.title }).containsExactly("일이 막혔어요 · alpha", "판정할 일이 있어요 · alpha")
        }
    }

    @Test
    fun `claiming a task is not announced`() {
        writeTask("T13", "할 일")
        writeTask("T14", "진행 중")

        commands.apply(PROJECT, TaskId.of("T13"), TaskEvent.Claim)
        commands.apply(PROJECT, TaskId.of("T14"), TaskEvent.Ask("끝을 알리는 알림"))

        await().atMost(WAIT).untilAsserted { assertThat(sender.sent.map { it.taskId }).containsExactly("T14") }
    }

    @Test
    fun `nothing is sent while notifications are turned off`() {
        writeTask("T15", "진행 중")
        writeTask("T16", "진행 중")

        enableNotifications(false)
        commands.apply(PROJECT, TaskId.of("T15"), TaskEvent.Ask("꺼져 있을 때"))
        enableNotifications(true)
        commands.apply(PROJECT, TaskId.of("T16"), TaskEvent.Ask("다시 켠 뒤"))

        await().atMost(WAIT).untilAsserted { assertThat(sender.sent.map { it.taskId }).containsExactly("T16") }
    }

    @Test
    fun `a sender that fails does not stop the state change or later notifications`() {
        writeTask("T17", "진행 중")
        writeTask("T18", "진행 중")
        sender.failing = true

        val change = commands.apply(PROJECT, TaskId.of("T17"), TaskEvent.Ask("보내기가 실패해요"))
        await().atMost(WAIT).untilAsserted { assertThat(sender.sent).hasSize(1) }
        sender.failing = false
        commands.apply(PROJECT, TaskId.of("T18"), TaskEvent.Ask("다음 알림"))

        assertThat(change.state).isEqualTo(TaskState.QUESTION)
        assertThat(Files.readString(vault.resolve("업무/T17-업무.md"))).contains("state: 질문 있음")
        await().atMost(WAIT).untilAsserted { assertThat(sender.sent.map { it.taskId }).containsExactly("T17", "T18") }
    }

    private fun awaitOne(): Notification {
        await().atMost(WAIT).untilAsserted { assertThat(sender.sent).hasSize(1) }
        return sender.sent.single()
    }

    private fun enableNotifications(enabled: Boolean) {
        val current = activeConfig.snapshot()
        activeConfig.replace(current.projects, current.env, current.restartRequired, enabled)
    }

    private fun writeTask(id: String, state: String) {
        Files.writeString(vault.resolve("업무/$id-업무.md"), TaskFixtures.task(id, state))
    }

    class RecordingSender : NotificationSender {
        val sent = CopyOnWriteArrayList<Notification>()

        @Volatile
        var failing = false

        override fun send(notification: Notification) {
            sent += notification
            if (failing) error("알림 센터가 응답하지 않아요")
        }
    }

    @TestConfiguration(proxyBeanMethods = false)
    class RecordingSenderConfiguration {

        @Bean
        @Primary
        fun recordingSender() = RecordingSender()
    }

    companion object {
        private const val PROJECT = "alpha"
        private val WAIT: Duration = Duration.ofSeconds(5)
        private val scratch: Path = Files.createTempDirectory("ilgaemi-notify-test").toRealPath()
        private val ilgaemiHome: Path = Files.createDirectories(scratch.resolve(".ilgaemi"))
        private val vault: Path = Files.createDirectories(scratch.resolve("alpha/vault/업무")).parent

        @JvmStatic
        @DynamicPropertySource
        fun properties(registry: DynamicPropertyRegistry) {
            registry.add("ilgaemi.home") { ilgaemiHome.toString() }
            registry.add("ilgaemi.db") { ilgaemiHome.resolve("ilgaemi.db").toString() }
            registry.add("ilgaemi.projects[0].name") { PROJECT }
            registry.add("ilgaemi.projects[0].root") { vault.parent.toString() }
            registry.add("ilgaemi.projects[0].vault") { vault.toString() }
        }
    }
}
