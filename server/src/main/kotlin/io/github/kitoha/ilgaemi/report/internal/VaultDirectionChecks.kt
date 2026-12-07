package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.report.DirectionCheck
import io.github.kitoha.ilgaemi.report.DirectionChecks
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskDraft
import org.springframework.core.io.ClassPathResource
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId

@Service
class VaultDirectionChecks(
    private val documents: TaskDocuments,
    private val clock: Clock,
) : DirectionChecks {

    private val template: String =
        ClassPathResource("report/direction-check.md").getContentAsString(Charsets.UTF_8).replace("\r\n", "\n")

    @Synchronized
    override fun request(projectId: String): DirectionCheck {
        val date = LocalDate.ofInstant(clock.instant(), ZoneId.systemDefault()).toString()
        val title = "방향 점검 $date"
        val reportPath = "회의/$date-방향-점검.md"
        val existing = documents.scan(projectId).tasks.map { it.document }.firstOrNull { it.title == title }
        val task = existing ?: documents.create(
            projectId,
            TaskDraft(
                state = TaskState.TODO.label,
                role = null,
                deps = emptyList(),
                body = template.replace("{{date}}", date).replace("{{reportPath}}", reportPath),
            ),
        ).document
        return DirectionCheck(projectId, task.id.value, title, date, existing == null, reportPath)
    }
}
