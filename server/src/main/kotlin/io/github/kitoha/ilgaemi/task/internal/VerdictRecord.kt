package io.github.kitoha.ilgaemi.task.internal

import io.github.kitoha.ilgaemi.task.SolutionItem

class VerdictRecord private constructor(sections: Map<String, List<String>>) {

    val solutions: List<SolutionItem>
    val confirmations: List<String>
    val review: List<String>?
    val openNextSteps: List<String>

    init {
        val solutionItems = items(sections[SOLUTION].orEmpty())
        confirmations = solutionItems.mapNotNull { CONFIRMATION.matchEntire(it)?.groupValues?.get(1)?.trim() }.filter { it.isNotEmpty() }
        solutions = solutionItems.filterNot { CONFIRMATION.matches(it) }.map { item ->
            val commit = COMMIT_SUFFIX.find(item)
            SolutionItem(text = commit?.let { item.removeRange(it.range).trim() } ?: item, commit = commit?.groupValues?.get(1))
        }
        review = sections[REVIEW]?.let(::items)?.takeIf { it.isNotEmpty() }
        openNextSteps = items(sections[NEXT].orEmpty()).mapNotNull { item ->
            val box = CHECKBOX.matchEntire(item)
            when {
                box == null -> item
                box.groupValues[1].isBlank() -> box.groupValues[2].trim()
                else -> null
            }
        }
    }

    companion object {
        private const val SOLUTION = "해결"
        private const val REVIEW = "검토"
        private const val NEXT = "다음"
        private val HEADING = Regex("^#{1,2}\\s+(.*?)\\s*#*\\s*$")
        private val FENCE = Regex("^\\s*(```|~~~)")
        private val LIST_MARKER = Regex("^\\s*(?:[-*+]|\\d+[.)])\\s+")
        private val CHECKBOX = Regex("^\\[( |x|X)]\\s+(.+)$")
        private val CONFIRMATION = Regex("^확인\\s*[:：]\\s*(.*)$")
        private val COMMIT_SUFFIX = Regex("\\s*(?:[·,]\\s*)?커밋\\s+`?([0-9a-fA-F]{7,40})`?\\s*$")

        fun of(body: String): VerdictRecord {
            val sections = linkedMapOf<String, MutableList<String>>()
            var current: MutableList<String>? = null
            var inFence = false
            body.lines().map { it.trimEnd('\r') }.forEach { line ->
                if (FENCE.containsMatchIn(line)) {
                    inFence = !inFence
                    return@forEach
                }
                if (inFence) return@forEach
                val heading = HEADING.matchEntire(line)
                if (heading != null) {
                    current = sections.getOrPut(heading.groupValues[1]) { mutableListOf() }
                } else {
                    current?.add(line)
                }
            }
            return VerdictRecord(sections)
        }

        private fun items(lines: List<String>): List<String> {
            val items = mutableListOf<String>()
            lines.filter { it.isNotBlank() }.forEach { line ->
                val marker = LIST_MARKER.find(line)
                when {
                    marker != null -> items += line.substring(marker.range.last + 1).trim()
                    line.first().isWhitespace() && items.isNotEmpty() -> items[items.lastIndex] = "${items.last()} ${line.trim()}"
                    else -> items += line.trim()
                }
            }
            return items
        }
    }
}
