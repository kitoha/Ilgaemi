package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.report.Activity
import io.github.kitoha.ilgaemi.report.ActivityKind

data class ActivityEntry(val activity: Activity, val order: Long, val editedFile: String? = null)

object ActivityFeed {

    fun newestFirst(entries: List<ActivityEntry>, limit: Int): List<Activity> {
        val lines = mutableListOf<ActivityEntry>()
        val lastLineOfSession = mutableMapOf<String, Int>()
        entries.sortedWith(compareBy({ it.activity.at }, { it.order })).forEach { entry ->
            val sessionId = entry.activity.sessionId
            val previousIndex = sessionId?.let(lastLineOfSession::get)
            val previous = previousIndex?.let(lines::get)
            if (previous != null && continuesEditing(previous, entry)) {
                lines[previousIndex] = merged(previous, entry)
            } else {
                lines += entry
                if (sessionId != null) lastLineOfSession[sessionId] = lines.lastIndex
            }
        }
        return lines.sortedWith(compareByDescending<ActivityEntry> { it.activity.at }.thenByDescending { it.order })
            .take(limit)
            .map { it.activity }
    }

    private fun continuesEditing(previous: ActivityEntry, next: ActivityEntry): Boolean =
        next.activity.kind == ActivityKind.FILE.code &&
            previous.activity.kind == ActivityKind.FILE.code &&
            previous.editedFile == next.editedFile &&
            previous.activity.taskId == next.activity.taskId

    private fun merged(previous: ActivityEntry, next: ActivityEntry): ActivityEntry {
        val count = previous.activity.count + 1
        return previous.copy(
            order = next.order,
            activity = previous.activity.copy(at = next.activity.at, count = count),
        )
    }
}
