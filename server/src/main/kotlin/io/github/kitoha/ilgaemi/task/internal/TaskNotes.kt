package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.Question
import io.github.kitoha.ilgaemi.task.RejectCategory
import io.github.kitoha.ilgaemi.task.TaskEvent
import io.github.kitoha.ilgaemi.vault.TaskDocument

object TaskNotes {

    const val QUESTION_HEADING = "## 의견 · 질문 있음"
    const val WAITING_HEADING = "## 의견 · 선행 대기"
    const val ANSWER_HEADING = "## 답변"
    const val REJECT_HEADING = "## 반려"

    private val NUMBERED_ITEM = Regex("^\\s*\\d+[.)]\\s+(.*)$")

    fun annotate(document: TaskDocument, event: TaskEvent): TaskDocument = when (event) {
        is TaskEvent.Ask -> document.withSection(QUESTION_HEADING, questionLines(event))
        is TaskEvent.Wait -> document
            .copy(deps = if (event.on in document.deps) document.deps else document.deps + event.on)
            .withSection(WAITING_HEADING, listOf("${event.on} 완료를 기다려요"))
        is TaskEvent.Answer -> document.withSection(ANSWER_HEADING, paragraph(event.text))
        is TaskEvent.Reject -> document.withSection(REJECT_HEADING, rejectLines(event))
        else -> document
    }

    fun question(body: String): Question? {
        val lines = lastSection(body, QUESTION_HEADING) ?: return null
        val options = lines.mapNotNull { NUMBERED_ITEM.find(it)?.groupValues?.get(1)?.trim() }
        val text = lines
            .takeWhile { !NUMBERED_ITEM.matches(it) }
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

    private fun rejectLines(event: TaskEvent.Reject): List<String> {
        val category = event.category?.let { "분류: ${categoryLabel(it)}" }
        return paragraph(event.reason) + listOfNotNull(category?.let { "" }, category)
    }

    private fun categoryLabel(category: RejectCategory): String = when (category) {
        RejectCategory.TEST_MISSING -> "테스트 부족"
        RejectCategory.CRITERIA_UNMET -> "완료 기준 미충족"
        RejectCategory.DESIGN_MISMATCH -> "설계와 다름"
    }

    private fun paragraph(text: String): List<String> = text.trim().lines().map { it.trimEnd() }

    private fun TaskDocument.withSection(heading: String, lines: List<String>): TaskDocument {
        val newline = if ("\r\n" in body) "\r\n" else "\n"
        val trimmed = body.trimEnd('\r', '\n')
        val separator = if (trimmed.isEmpty()) "" else "$newline$newline"
        val section = (listOf(heading) + lines).joinToString(newline)
        return copy(body = trimmed + separator + section + newline)
    }

    private fun lastSection(body: String, heading: String): List<String>? {
        val lines = body.lines().map { it.trimEnd('\r') }
        val start = lines.indexOfLast { it.trim() == heading }
        if (start < 0) return null
        return lines.drop(start + 1).takeWhile { !it.startsWith("## ") && !it.startsWith("# ") }
    }
}
