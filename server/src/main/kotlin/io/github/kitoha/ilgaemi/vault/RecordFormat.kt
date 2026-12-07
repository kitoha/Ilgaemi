package io.github.kitoha.ilgaemi.vault

enum class MissingRecord {
    PROBLEM,
    SOLUTION,
    CONFIRMATION,
}

data class RecordCheck(
    val taskId: TaskId,
    val missing: List<MissingRecord>,
    val details: List<String>,
) {
    val passed: Boolean
        get() = missing.isEmpty()

    val reason: String?
        get() = if (passed) {
            null
        } else {
            "$taskId 업무 문서의 퇴근 기록이 덜 됐어요: ${details.joinToString(" ")} " +
                "형식: `## 문제`, `## 해결` 아래 무엇을 했는지와 `- 확인: 다시 따라 할 수 있는 근거(명령과 결과, 추가한 테스트)`."
        }
}

data class RecordSummary(val solution: String?, val confirmation: String?, val commit: String?)

object RecordFormat {

    private const val PROBLEM_HEADING = "문제"
    private const val SOLUTION_HEADING = "해결"
    private const val NEXT_HEADING = "다음"
    private val sectionHeading = Regex("^#{1,2}\\s+(.*?)\\s*#*\\s*$")
    private val fence = Regex("^\\s*(```|~~~)")
    private val listMarker = Regex("^\\s*(?:[-*+]|\\d+[.)])(?:\\s+\\[[ xX]\\])?(?:\\s+|$)")
    private val confirmation = Regex("^확인\\s*[:：]\\s*(.*)$")
    private val bulletItem = Regex("^[-*+]\\s+(?:\\[( |x|X)\\]\\s+)?(.+)$")
    private val checkboxPrefix = Regex("^\\[[ xX]\\]\\s+")
    private val commitSuffix = Regex("\\s*(?:[·,]\\s*)?커밋\\s+`?([0-9a-fA-F]{7,40})`?\\s*$")

    fun check(document: TaskDocument): RecordCheck {
        val sections = sectionsOf(document.body)
        val problems = sections.filter { it.title == PROBLEM_HEADING }
        val solutions = sections.filter { it.title == SOLUTION_HEADING }
        val missing = mutableListOf<MissingRecord>()
        val details = mutableListOf<String>()

        when {
            problems.isEmpty() -> details += "`## 문제` 절이 없어요."
            problems.none { it.hasContent() } -> details += "`## 문제` 절이 비어 있어요."
        }
        if (problems.none { it.hasContent() }) missing += MissingRecord.PROBLEM

        when {
            solutions.isEmpty() -> details += "`## 해결` 절이 없어요."
            solutions.none { it.hasContent() } -> details += "`## 해결` 절이 비어 있어요."
        }
        if (solutions.none { it.hasContent() }) missing += MissingRecord.SOLUTION

        if (solutions.none { it.hasConfirmation() }) {
            missing += MissingRecord.CONFIRMATION
            details += "`## 해결`에 `- 확인:` 줄이 없어요."
        }
        return RecordCheck(document.id, missing, details)
    }

    fun summarize(document: TaskDocument): RecordSummary {
        val lines = sectionsOf(document.body).filter { it.title == SOLUTION_HEADING }.flatMap { it.contentLines() }
        val commit = lines.firstNotNullOfOrNull { commitSuffix.find(it)?.groupValues?.get(1) }
        val solution = lines.firstOrNull { confirmation.matchEntire(it) == null }?.replace(commitSuffix, "")?.trim()
        val confirmationText = lines.firstNotNullOfOrNull { confirmation.matchEntire(it)?.groupValues?.get(1)?.trim() }
        return RecordSummary(solution?.ifEmpty { null }, confirmationText?.ifEmpty { null }, commit)
    }

    fun openNextSteps(document: TaskDocument): List<String> =
        sectionsOf(document.body)
            .filter { it.title == NEXT_HEADING }
            .flatMap { it.lines }
            .mapNotNull { bulletItem.matchEntire(it.trimEnd()) }
            .filter { it.groupValues[1].isBlank() }
            .map { it.groupValues[2].trim() }

    fun confirmationOf(listItem: String): String? =
        confirmation.matchEntire(plain(listItem))?.groupValues?.get(1)?.trim()

    private fun plain(text: String): String = text.replace(checkboxPrefix, "").replace("**", "").trim()

    private fun sectionsOf(body: String): List<Section> {
        val sections = mutableListOf<Section>()
        var current: Section? = null
        var insideFence = false
        body.lines().map { it.trimEnd('\r') }.forEach { line ->
            if (fence.containsMatchIn(line)) {
                insideFence = !insideFence
                current?.lines?.add(line)
                return@forEach
            }
            val heading = if (insideFence) null else sectionHeading.matchEntire(line)
            if (heading != null) {
                current = Section(heading.groupValues[1].trim()).also(sections::add)
            } else {
                current?.lines?.add(line)
            }
        }
        return sections
    }

    private class Section(val title: String) {
        val lines = mutableListOf<String>()

        private fun texts(): List<String> =
            lines.map { line -> plain(line.replace(listMarker, "")) }

        fun contentLines(): List<String> = texts().filter { it.isNotEmpty() && !it.startsWith("#") }

        fun hasContent(): Boolean =
            texts().any { text -> text.isNotEmpty() && !text.startsWith("#") && confirmationText(text) != "" }

        fun hasConfirmation(): Boolean = texts().any { text -> !confirmationText(text).isNullOrEmpty() }

        private fun confirmationText(text: String): String? = confirmationOf(text)
    }
}
