package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.vault.Briefing
import io.github.kitoha.ilgaemi.vault.Briefings
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import org.springframework.stereotype.Component

@Component
class VaultBriefings(
    private val activeConfig: ActiveConfig,
    private val taskDocuments: TaskDocuments,
) : Briefings {

    override fun compose(projectId: String, taskId: TaskId?, source: String?): Briefing? {
        val project = activeConfig.projects().firstOrNull { it.name == projectId } ?: return null
        val task = taskId?.let { taskDocuments.read(projectId, it) }
        return BriefingComposer(project.vault, projectId).compose(task, source)
    }
}
