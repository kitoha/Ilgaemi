package io.github.kitoha.ilgaemi.vault.internal

object MarkdownSections {

    private val FENCE = Regex("^\\s*(```|~~~)")

    class Split(val section: String?, val rest: String)

    fun headingLines(lines: List<String>): List<Int> {
        var inFence = false
        return lines.indices.filter { index ->
            val line = lines[index]
            if (FENCE.containsMatchIn(line)) inFence = !inFence
            !inFence && (line.startsWith("# ") || line.startsWith("## "))
        }
    }

    fun split(text: String, heading: String): Split {
        val lines = text.lines().map { it.trimEnd('\r') }
        val headings = headingLines(lines)
        val start = headings.lastOrNull { lines[it].trim() == heading } ?: return Split(null, text)
        val end = headings.firstOrNull { it > start } ?: lines.size
        val section = lines.subList(start, end).joinToString("\n").trim()
        val rest = (lines.take(start).dropLastWhile { it.isBlank() } + listOf("") + lines.drop(end))
            .joinToString("\n")
            .trim()
        return Split(section, rest)
    }

    fun keepNewest(section: String, limit: Int, location: String): String {
        if (section.length <= limit) return section
        val lines = section.lines()
        val note = "…(앞의 메모는 길어서 뺐어요. 전체: $location)"
        var budget = limit - lines.first().length - note.length - 2
        val kept = lines.drop(1).asReversed().takeWhile { line ->
            budget -= line.length + 1
            budget >= 0
        }.asReversed()
        return (listOf(lines.first(), note) + kept).joinToString("\n")
    }
}
