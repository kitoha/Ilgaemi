package io.github.kitoha.ilgaemi.notify.internal

import io.github.kitoha.ilgaemi.notify.Notification
import io.github.kitoha.ilgaemi.notify.NotificationSender
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskStateChanged
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionPhase
import org.springframework.transaction.event.TransactionalEventListener
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

@Component
class TaskNotifier(
    private val sender: NotificationSender,
    private val activeConfig: ActiveConfig,
    private val documents: TaskDocuments,
) {

    private val log = LoggerFactory.getLogger(javaClass)
    private val executor: ExecutorService = Executors.newSingleThreadExecutor(Thread.ofVirtual().name("notify").factory())

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    fun on(change: TaskStateChanged) {
        val headline = headlineFor(change.to) ?: return
        if (!activeConfig.notificationsEnabled()) return
        executor.execute { deliver(change, headline) }
    }

    @PreDestroy
    fun stop() {
        executor.shutdownNow()
    }

    private fun deliver(change: TaskStateChanged, headline: String) {
        try {
            sender.send(
                Notification(
                    title = "$headline · ${change.projectId}",
                    body = "${change.taskId} ${titleOf(change)}".trim(),
                    projectId = change.projectId,
                    taskId = change.taskId.value,
                ),
            )
        } catch (failure: Exception) {
            log.warn("업무 {}/{} 알림을 보내지 못했어요", change.projectId, change.taskId, failure)
        }
    }

    private fun titleOf(change: TaskStateChanged): String =
        runCatching { documents.read(change.projectId, change.taskId)?.document?.title }
            .getOrNull()
            ?.takeIf { it != change.taskId.value }
            .orEmpty()

    private fun headlineFor(state: TaskState): String? = when (state) {
        TaskState.QUESTION -> "질문이 있어요"
        TaskState.BLOCKED -> "일이 막혔어요"
        TaskState.REVIEW -> "판정할 일이 있어요"
        else -> null
    }
}
