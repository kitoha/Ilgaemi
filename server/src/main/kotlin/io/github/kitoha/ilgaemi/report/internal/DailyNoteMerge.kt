package io.github.kitoha.ilgaemi.report.internal

object DailyNoteMerge {

    fun merge(existing: String?, previous: String?, generated: DailyNote): String {
        if (existing == null) return generated.render()
        val newline = if ("\r\n" in existing) "\r\n" else "\n"
        val lines = existing.split(newline).toMutableList()
        val endsWithNewline = lines.lastOrNull() == ""
        if (endsWithNewline) lines.removeAt(lines.lastIndex)
        generated.sections.forEach { section ->
            apply(lines, section, previous?.let { linesOf(it, section.title) }.orEmpty())
        }
        val merged = lines.joinToString(newline)
        return if (endsWithNewline) merged + newline else merged
    }

    private fun apply(lines: MutableList<String>, section: DailyNote.Section, previous: List<String>) {
        val stale = previous.toSet() - section.lines.toSet()
        removeUntouched(lines, section.title, stale)
        val present = bodyOf(lines, section.title)?.let { range -> lines.slice(range).toSet() }.orEmpty()
        val hasItems = present.any { it.startsWith("- ") && it != DailyNote.NOTHING }
        val added = section.lines
            .filter { it !in previous && it !in present }
            .filterNot { it == DailyNote.NOTHING && hasItems }
        if (added.isEmpty()) return
        if (added != listOf(DailyNote.NOTHING)) removeUntouched(lines, section.title, setOf(DailyNote.NOTHING))
        insert(lines, section.title, added)
    }

    private fun removeUntouched(lines: MutableList<String>, title: String, targets: Set<String>) {
        val range = bodyOf(lines, title) ?: return
        range.reversed()
            .filter { index -> lines[index] in targets && !hasChildren(lines, index) }
            .forEach { lines.removeAt(it) }
    }

    private fun hasChildren(lines: List<String>, index: Int): Boolean =
        lines.getOrNull(index + 1)?.let { it.isNotBlank() && it.first().isWhitespace() } == true

    private fun insert(lines: MutableList<String>, title: String, added: List<String>) {
        val range = bodyOf(lines, title)
        if (range == null) {
            if (lines.isNotEmpty() && lines.last().isNotBlank()) lines.add("")
            lines.add("## $title")
            lines.addAll(added)
            return
        }
        val lastContent = range.reversed().firstOrNull { lines[it].isNotBlank() }
        lines.addAll(lastContent?.plus(1) ?: range.first, added)
    }

    private fun linesOf(note: String, title: String): List<String> {
        val lines = note.lines().map { it.trimEnd('\r') }
        return bodyOf(lines, title)?.let { range -> lines.slice(range).filter { it.isNotBlank() } }.orEmpty()
    }

    private fun bodyOf(lines: List<String>, title: String): IntRange? {
        val heading = lines.indexOfFirst { it.trimEnd() == "## $title" }
        if (heading < 0) return null
        val next = (heading + 1..lines.lastIndex).firstOrNull { lines[it].startsWith("# ") || lines[it].startsWith("## ") }
        return heading + 1 until (next ?: lines.size)
    }
}
