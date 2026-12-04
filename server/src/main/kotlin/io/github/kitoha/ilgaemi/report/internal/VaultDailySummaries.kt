package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.report.DailySummaries
import io.github.kitoha.ilgaemi.report.DailySummary
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.task.TaskTransition
import io.github.kitoha.ilgaemi.vault.RecordFormat
import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.VaultNotes
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Service
class VaultDailySummaries(
    private val query: TaskQuery,
    private val documents: TaskDocuments,
    private val notes: VaultNotes,
    private val baselines: JournalBaselines,
    private val clock: Clock,
) : DailySummaries {

    @Synchronized
    override fun write(projectId: String): DailySummary {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.ofInstant(clock.instant(), zone)
        val tasks = documents.scan(projectId).tasks.map { it.document }
        val generated = compose(projectId, today, zone, tasks)
        val date = today.toString()
        val written = notes.write(projectId, "$JOURNAL_FOLDER/$date.md") { existing ->
            DailyNoteMerge.merge(existing, baselines.read(projectId, date), generated)
        }
        baselines.save(projectId, date, generated.render())
        return DailySummary(projectId, date, written.path, written.result.code, written.content)
    }

    private fun compose(projectId: String, today: LocalDate, zone: ZoneId, tasks: List<TaskDocument>): DailyNote {
        val byId = tasks.associateBy { it.id.value }
        val moves = query.transitionsSince(projectId, today.atStartOfDay(zone).toInstant())
            .filter { LocalDate.ofInstant(Instant.ofEpochMilli(it.at), zone) == today }
        val waiting = tasks.filter { TaskState.fromLabel(it.state) == TaskState.REVIEW }.sortedBy { it.id.value }
        val finished = moves.filter { it.to == TaskState.DONE.label }.map { it.taskId }.distinct()
        val touched = (moves.map { it.taskId } + waiting.map { it.id.value }).distinct().sorted()

        fun named(id: String) = byId[id]?.let { "$id ${it.title}" } ?: id

        return DailyNote.of(
            date = today.toString(),
            verdicts = moves.filter(::isVerdict).map { verdictLine(it, zone, named(it.taskId)) },
            done = finished.map { "- ${named(it)}" },
            waiting = waiting.map { "- ${named(it.id.value)}" },
            remaining = touched.mapNotNull(byId::get).flatMap { task ->
                RecordFormat.openNextSteps(task).map { "- [ ] ${task.id} · $it" }
            },
        )
    }

    private fun isVerdict(move: TaskTransition): Boolean =
        move.from == TaskState.REVIEW.label && move.actor != SYSTEM_ACTOR

    private fun verdictLine(move: TaskTransition, zone: ZoneId, task: String): String {
        val time = TIME.format(Instant.ofEpochMilli(move.at).atZone(zone))
        val verdict = if (move.to == TaskState.DONE.label) "승인" else "반려"
        val reason = move.reason?.replace(Regex("\\s+"), " ")?.trim()?.takeIf { it.isNotEmpty() }
        return "- $time $verdict · $task" + reason?.let { " — $it" }.orEmpty()
    }

    private companion object {
        const val JOURNAL_FOLDER = "일지"
        const val SYSTEM_ACTOR = "system"
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }
}
