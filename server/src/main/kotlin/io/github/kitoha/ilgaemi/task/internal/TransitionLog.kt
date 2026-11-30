package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.TaskStateChanged
import org.springframework.context.ApplicationEventPublisher
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional

@Repository
class TransitionLog(
    private val jdbcClient: JdbcClient,
    private val events: ApplicationEventPublisher,
) {

    @Transactional
    fun record(change: TaskStateChanged) {
        jdbcClient.sql(
            """
            insert into task_transitions (project_id, task_id, from_state, to_state, actor, reason, at)
            values (:projectId, :taskId, :from, :to, :actor, :reason, :at)
            """.trimIndent(),
        )
            .param("projectId", change.projectId)
            .param("taskId", change.taskId.value)
            .param("from", change.from.label)
            .param("to", change.to.label)
            .param("actor", change.actor.code)
            .param("reason", change.reason)
            .param("at", change.at.toEpochMilli())
            .update()
        events.publishEvent(change)
    }
}
