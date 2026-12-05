package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.Question
import io.github.kitoha.ilgaemi.task.RejectCategory
import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskSections
import java.time.LocalDate

object TaskNotes {

    const val QUESTION_HEADING = "## 의견 · 질문 있음"
    const val WAITING_HEADING = "## 의견 · 선행 대기"
    const val ANSWER_HEADING = "## 답변"
    const val VERDICT_HEADING = TaskSections.VERDICT

    private const val PROBLEM_HEADING = "## 문제"
    private const val CRITERIA_HEADING = "## 완료 기준"
    private val FENCE_LINE = Regex("^\\s*(```|~~~)")
    private val NUMBERED_ITEM = Regex("^\\s*\\d+[.)]\\s+(.*)$")
    private val HEADING_LIKE = Regex("^(\\s*)(\\\\*)(#)")
    private val ESCAPED_HEADING = Regex("^(\\s*)\\\\(\\\\*#)")
    private val NUMBER_LIKE = Regex("^(\\s*\\d+)(\\\\*)([.)])")
    private val ESCAPED_NUMBER = Regex("^(\\s*\\d+)\\\\(\\\\*[.)])")

    fun annotate(document: TaskDocument, event: TaskEvent, today: LocalDate): TaskDocument = when (event) {
        is TaskEvent.Ask -> document.withSection(QUESTION_HEADING, questionLines(event))
        is TaskEvent.Wait -> document
            .copy(deps = if (event.on in document.deps) document.deps else document.deps + event.on)
            .withSection(WAITING_HEADING, listOf("${event.on} 완료를 기다려요"))
        is TaskEvent.Answer -> document.withSection(ANSWER_HEADING, paragraph(event.text))
        is TaskEvent.Reject -> document.withEntry(VERDICT_HEADING, verdictEntry(event, today))
        else -> document
    }

    fun newBody(title: String, description: String?): String {
        val problem = description?.trim()?.takeIf { it.isNotEmpty() }?.let(::contained).orEmpty()
        return (listOf("", "# $title", "", PROBLEM_HEADING) + problem + listOf("", CRITERIA_HEADING))
            .joinToString("\n", postfix = "\n")
    }

    private fun contained(text: String): List<String> =
        closingFences(text.lines().map { it.trimEnd() }) { it.replace(HEADING_LIKE, "$1\\\\$2$3") }

    private fun closingFences(lines: List<String>, escapeOutside: (String) -> String): List<String> {
        var openFence: String? = null
        val safe = lines.map { line ->
            val fence = FENCE_LINE.find(line)?.groupValues?.get(1)
            when {
                fence != null -> {
                    openFence = if (openFence == null) fence else null
                    line
                }
                openFence != null -> line
                else -> escapeOutside(line)
            }
        }
        return safe + listOfNotNull(openFence)
    }

    fun question(body: String): Question? {
        val lines = lastSection(body, QUESTION_HEADING) ?: return null
        val options = lines.mapNotNull { NUMBERED_ITEM.find(it)?.groupValues?.get(1)?.trim() }
        val text = lines
            .takeWhile { !NUMBERED_ITEM.matches(it) }
            .map(::unescape)
            .joinToString("\n")
            .trim()
        if (text.isEmpty() && options.isEmpty()) return null
        return Question(text, options)
    }

    private fun questionLines(event: TaskEvent.Ask): List<String> {
        val options = event.options.map { it.replace(Regex("\\s*\\R\\s*"), " ").trim() }.filter { it.isNotEmpty() }
        val numbered = options.mapIndexed { index, option -> "${index + 1}. $option" }
        return if (numbered.isEmpty()) paragraph(event.reason) else paragraph(event.reason) + "" + numbered
    }

    private fun verdictEntry(event: TaskEvent.Reject, today: LocalDate): List<String> {
        val category = event.category?.let { "분류: ${categoryLabel(it)}" }
        return listEntry("$today ${event.verdict.label}: ", event.reason, listOfNotNull(category))
    }

    fun listEntry(prefix: String, text: String, extraLines: List<String> = emptyList()): List<String> {
        val lines = text.trim().lines().map { it.trimEnd() }
        val startsWithFence = FENCE_LINE.containsMatchIn(lines.first())
        val first = if (startsWithFence) "" else lines.first()
        val rest = if (startsWithFence) lines else lines.drop(1)
        val continuation = closingFences(rest, ::escape) + extraLines
        return listOf("- $prefix$first".trimEnd()) + continuation.map { if (it.isEmpty()) it else "  $it" }
    }

    fun categoryLabel(category: RejectCategory): String = when (category) {
        RejectCategory.TEST_MISSING -> "테스트 부족"
        RejectCategory.CRITERIA_UNMET -> "완료 기준 미충족"
        RejectCategory.DESIGN_MISMATCH -> "설계와 다름"
    }

    private fun paragraph(text: String): List<String> = text.trim().lines().map { escape(it.trimEnd()) }

    private fun escape(line: String): String = line
        .replace(HEADING_LIKE, "$1\\\\$2$3")
        .replace(NUMBER_LIKE, "$1\\\\$2$3")

    private fun unescape(line: String): String = line
        .replace(ESCAPED_HEADING, "$1$2")
        .replace(ESCAPED_NUMBER, "$1$2")

    private fun TaskDocument.withSection(heading: String, lines: List<String>): TaskDocument {
        val newline = if ("\r\n" in body) "\r\n" else "\n"
        val trimmed = body.trimEnd('\r', '\n')
        val separator = if (trimmed.isEmpty()) "" else "$newline$newline"
        val section = (listOf(heading) + lines).joinToString(newline)
        return copy(body = trimmed + separator + section + newline)
    }

    private fun TaskDocument.withEntry(heading: String, entry: List<String>): TaskDocument {
        val newline = if ("\r\n" in body) "\r\n" else "\n"
        val lines = body.lines().map { it.trimEnd('\r') }
        val start = lines.indexOfLast { it.trim() == heading }
        if (start < 0) return withSection(heading, entry)
        val end = (start + 1 until lines.size).firstOrNull { lines[it].startsWith("## ") || lines[it].startsWith("# ") } ?: lines.size
        val lastFilled = (end - 1 downTo start).first { lines[it].isNotBlank() }
        val after = lines.drop(lastFilled + 1)
        val spacing = if (after.firstOrNull()?.isNotBlank() == true) listOf("") else emptyList()
        val merged = lines.take(lastFilled + 1) + entry + spacing + after
        val text = merged.joinToString(newline).trimEnd('\r', '\n') + newline
        return copy(body = text)
    }

    private fun lastSection(body: String, heading: String): List<String>? {
        val lines = body.lines().map { it.trimEnd('\r') }
        val start = lines.indexOfLast { it.trim() == heading }
        if (start < 0) return null
        return lines.drop(start + 1).takeWhile { !it.startsWith("## ") && !it.startsWith("# ") }
    }
}
