package io.github.kitoha.ilgaemi.vault.internal

object MarkdownSections {

    private val FENCE = Regex("^\\s*(```|~~~)")
    private val LIST_ITEM = Regex("^[-*] ")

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
        val heading = lines.first()
        val entries = entriesOf(lines.drop(1).dropWhile { it.isBlank() })
        val omittedNote = "…(앞의 메모는 길어서 뺐어요. 전체: $location)"
        val budget = limit - heading.length - omittedNote.length - 2
        var left = budget
        val whole = entries.asReversed().takeWhile { entry ->
            left -= entry.length + 1
            left >= 0
        }.asReversed()
        val kept = whole.ifEmpty { listOfNotNull(entries.lastOrNull()?.let { cut(it, budget, location) }) }
        return (listOf(heading) + listOfNotNull(omittedNote.takeIf { kept.size < entries.size }) + kept).joinToString("\n")
    }

    private fun entriesOf(lines: List<String>): List<String> {
        val starts = lines.indices.filter { index -> index == 0 || startsEntry(lines[index], lines[index - 1]) }
        return starts.mapIndexed { order, start ->
            lines.subList(start, starts.getOrElse(order + 1) { lines.size }).joinToString("\n")
        }
    }

    private fun startsEntry(line: String, previous: String): Boolean =
        LIST_ITEM.containsMatchIn(line) || (previous.isBlank() && line.isNotBlank() && !line.first().isWhitespace())

    private fun cut(entry: String, limit: Int, location: String): String {
        val note = "\n…(길어서 여기까지만 담았어요. 전체: $location)"
        return entry.take((limit - note.length).coerceAtLeast(0)).trimEnd() + note
    }
}
