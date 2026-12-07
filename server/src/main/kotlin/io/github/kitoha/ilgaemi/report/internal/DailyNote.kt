package io.github.kitoha.ilgaemi.report.internal

data class DailyNote(val date: String, val sections: List<Section>) {

    data class Section(val title: String, val lines: List<String>)

    fun render(): String =
        "# $date 일지\n" + sections.joinToString("") { section -> "\n## ${section.title}\n${section.lines.joinToString("") { "$it\n" }}" }

    companion object {
        const val NOTHING = "- 없어요"

        fun of(
            date: String,
            verdicts: List<String>,
            done: List<String>,
            waiting: List<String>,
            remaining: List<String>,
        ) = DailyNote(
            date,
            listOf("판정" to verdicts, "끝난 업무" to done, "판정 대기" to waiting, "남은 일" to remaining)
                .map { (title, lines) -> Section(title, lines.ifEmpty { listOf(NOTHING) }) },
        )
    }
}
