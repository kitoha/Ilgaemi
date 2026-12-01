package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.vault.TaskDocumentChanged
import io.github.kitoha.ilgaemi.vault.TaskId
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify

class TaskUpdatesRelayTest {

    private val streamHub = mock(StreamHub::class.java)
    private val relay = TaskUpdatesRelay(streamHub)

    @Test
    fun `a document edit that keeps the state still announces task updated`() {
        relay.on(TaskDocumentChanged("alpha", TaskId.of("T27"), "업무/T27.md", "리뷰 대기", "리뷰 대기", false))

        verify(streamHub).broadcast("task.updated", mapOf("taskId" to "T27", "projectId" to "alpha"))
    }
}
