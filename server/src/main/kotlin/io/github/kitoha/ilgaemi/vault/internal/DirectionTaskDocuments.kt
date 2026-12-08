package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.CasResult
import io.github.kitoha.ilgaemi.vault.DirectionAnswers
import io.github.kitoha.ilgaemi.vault.DirectionTask
import io.github.kitoha.ilgaemi.vault.DirectionTaskBusyException
import io.github.kitoha.ilgaemi.vault.DirectionTaskStartedException
import io.github.kitoha.ilgaemi.vault.DirectionTasks
import io.github.kitoha.ilgaemi.vault.NoDirectionTaskException
import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskDocuments
import io.github.kitoha.ilgaemi.vault.TaskId
import org.springframework.stereotype.Component

@Component
class DirectionTaskDocuments(private val documents: TaskDocuments) : DirectionTasks {

    override fun find(projectId: String): DirectionTask? = read(projectId)?.let { summary(it.document) }

    override fun answer(projectId: String, answers: DirectionAnswers): DirectionTask {
        repeat(MAX_ATTEMPTS) {
            val stored = read(projectId) ?: throw NoDirectionTaskException(projectId)
            val state = stored.document.state
            if (state != OPEN_STATE) throw DirectionTaskStartedException(ID.value, state)
            val result = documents.update(projectId, ID, stored.hash) { withAnswers(it, answers) }
            if (result is CasResult.Written) return DirectionTask(ID.value, state, true)
        }
        throw DirectionTaskBusyException(ID.value)
    }

    private fun read(projectId: String): StoredTaskDocument? =
        documents.read(projectId, ID)?.takeIf { it.document.title == TITLE }

    private fun summary(document: TaskDocument): DirectionTask {
        val answered = document.body.lineSequence().any { it.startsWith("- ${LABELS.first()}:") }
        return DirectionTask(ID.value, document.state, answered)
    }

    private fun withAnswers(document: TaskDocument, answers: DirectionAnswers): TaskDocument {
        val newline = if ("\r\n" in document.body) "\r\n" else "\n"
        val lines = document.body.split(newline).toMutableList()
        val heading = lines.indexOfFirst { it.trim() == PROBLEM_HEADING }
        if (heading < 0) {
            val body = document.body.trimEnd('\r', '\n')
            val section = listOf(PROBLEM_HEADING) + answerLines(answers)
            return document.copy(body = body + newline + newline + section.joinToString(newline) + newline)
        }
        val next = (heading + 1 until lines.size).firstOrNull { lines[it].startsWith("## ") } ?: lines.size
        val section = lines.subList(heading + 1, next)
        val (position, others) = withoutAnswers(section)
        val rewritten = if (position == null) {
            others.dropLastWhile { it.isBlank() } + answerLines(answers) + ""
        } else {
            others.take(position) + answerLines(answers) + others.drop(position)
        }
        section.clear()
        lines.addAll(heading + 1, rewritten)
        return document.copy(body = lines.joinToString(newline))
    }

    private fun withoutAnswers(section: List<String>): Pair<Int?, List<String>> {
        var position: Int? = null
        var insideAnswer = false
        val others = mutableListOf<String>()
        section.forEach { line ->
            val startsAnswer = LABELS.any { line.startsWith("- $it:") }
            insideAnswer = startsAnswer || (insideAnswer && line.startsWith(CONTINUATION) && line.isNotBlank())
            if (!insideAnswer) {
                others += line
            } else if (position == null) {
                position = others.size
            }
        }
        return position to others
    }

    private fun answerLines(answers: DirectionAnswers): List<String> =
        LABELS.zip(listOf(answers.building, answers.mustKeep, answers.mustNotDo)).flatMap { (label, answer) ->
            val written = answer.trim().lines().map { it.trim() }.filter { it.isNotEmpty() }.map(::contained)
            val first = written.firstOrNull() ?: NO_ANSWER
            listOf("- $label: $first") + written.drop(1).map { "$CONTINUATION$it" }
        }

    private fun contained(line: String): String =
        if (BLOCK_MARKERS.any(line::startsWith)) "\\$line" else line

    private companion object {
        val ID = TaskId.of("T01")
        const val TITLE = "방향 문서 초안 쓰기"
        const val OPEN_STATE = "할 일"
        const val PROBLEM_HEADING = "## 문제"
        const val NO_ANSWER = "(답 없음)"
        const val CONTINUATION = "  "
        const val MAX_ATTEMPTS = 3
        val LABELS = listOf("무엇을 만드나", "꼭 지킬 것", "하지 않을 것")
        val BLOCK_MARKERS = listOf("#", "```", "~~~")
    }
}
