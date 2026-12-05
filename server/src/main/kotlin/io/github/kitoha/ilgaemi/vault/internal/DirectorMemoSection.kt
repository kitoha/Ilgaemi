package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.TaskSections

object DirectorMemoSection {

    private const val HEADING = TaskSections.DIRECTOR_MEMO

    fun append(document: String?, entry: List<String>): String {
        if (document.isNullOrBlank()) return (listOf(HEADING, "") + entry).joinToString("\n", postfix = "\n")
        val newline = if ("\r\n" in document) "\r\n" else "\n"
        val lines = document.lines().map { it.trimEnd('\r') }
        val headings = MarkdownSections.headingLines(lines)
        val start = headings.lastOrNull { lines[it].trim() == HEADING }
        val merged = if (start == null) {
            lines.dropLastWhile { it.isBlank() } + listOf("", HEADING, "") + entry
        } else {
            val end = headings.firstOrNull { it > start } ?: lines.size
            val lastFilled = (end - 1 downTo start).first { lines[it].isNotBlank() }
            val gap = if (lastFilled == start) listOf("") else emptyList()
            val after = lines.drop(lastFilled + 1)
            val spacing = if (after.firstOrNull()?.isNotBlank() == true) listOf("") else emptyList()
            lines.take(lastFilled + 1) + gap + entry + spacing + after
        }
        return merged.joinToString(newline).trimEnd('\r', '\n') + newline
    }
}
