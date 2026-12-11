package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.Briefing
import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import io.github.kitoha.ilgaemi.vault.TaskSections
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

class BriefingComposer(vault: Path, private val project: String) {

    private val vaultRoot: Path? = try {
        vault.toRealPath()
    } catch (missing: IOException) {
        null
    }

    fun compose(task: StoredTaskDocument?, source: String?): Briefing? {
        val root = vaultRoot ?: return null
        val overview = readOverview(root)
        val procedure = task?.let { workProcedure(root, it) }
        val reserved = header(source).length + listOfNotNull(overview, procedure).sumOf { it.length + SECTION_OVERHEAD }
        val taskText = task?.let { taskSection(it, TOTAL_LIMIT - reserved - SECTION_OVERHEAD - TRUNCATION_NOTE_RESERVE) }
        val linked = task?.let { linkedDecisions(root, it) }.orEmpty()
        val meetings = recentMeetings(root)

        val fixed = listOfNotNull(overview, taskText, procedure)
        var remaining = TOTAL_LIMIT - header(source).length - fixed.sumOf { it.length + SECTION_OVERHEAD }
        val decisions = fit(linked.take(DECISION_COUNT), remaining, "연결된 결정", extraOmitted = linked.drop(DECISION_COUNT))
        remaining -= decisions.sumOf { it.length + SECTION_OVERHEAD }.coerceAtLeast(0)
        val meetingText = fit(meetings, remaining, "최근 회의록", extraOmitted = emptyList())

        val sections = linkedMapOf<String, String>()
        overview?.let { sections["개요"] = it }
        taskText?.let { sections["맡은 업무"] = it }
        procedure?.let { sections["근무 절차"] = it }
        if (decisions.isNotEmpty()) sections["연결된 결정"] = decisions.joinToString("\n\n")
        if (meetingText.isNotEmpty()) sections["최근 회의록"] = meetingText.joinToString("\n\n")

        if (sections.isEmpty()) return null
        val body = sections.entries.mapIndexed { index, (title, content) -> "## ${index + 1}. $title\n\n$content" }
        return Briefing(
            text = (listOf(header(source)) + body).joinToString("\n\n"),
            sections = sections.keys.toList(),
        )
    }

    private fun fit(entries: List<Entry>, budget: Int, label: String, extraOmitted: List<Entry>): List<String> {
        val kept = mutableListOf<String>()
        val omitted = extraOmitted.map { it.name }.toMutableList()
        var left = budget - NOTE_RESERVE
        entries.forEach { entry ->
            val cost = entry.text.length + SEPARATOR
            when {
                cost <= left -> {
                    kept += entry.text
                    left -= cost
                }
                left >= MIN_TRUNCATED -> {
                    kept += truncated(entry.text, left - SEPARATOR - TRUNCATION_NOTE_RESERVE, entry.location)
                    left = 0
                }
                else -> omitted += entry.name
            }
        }
        if (kept.isEmpty()) return emptyList()
        if (omitted.isNotEmpty()) kept += "(${label} ${omitted.size}개는 길이 제한으로 담지 못했어요: ${omitted.joinToString(", ")})"
        return kept
    }

    private fun header(source: String?): String =
        "# 일개미 출근 문서\n\n${INTRO_BY_SOURCE[source] ?: DEFAULT_INTRO} 아래를 읽고 시작하세요."

    private fun taskSection(task: StoredTaskDocument, limit: Int): String {
        val document = task.document
        val facts = listOfNotNull(
            "상태: ${document.state}",
            document.role?.let { "역할: $it" },
            document.deps.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "선행: ") { it.value },
        ).joinToString(" · ")
        val split = MarkdownSections.split(document.body.trim(), TaskSections.VERDICT)
        val verdicts = split.section?.let { MarkdownSections.keepNewest(it, MEMO_LIMIT, task.docPath) }
        val body = truncated(split.rest, TASK_LIMIT - (verdicts?.length ?: 0), task.docPath)
        val section = (listOf("### ${document.id.value} ${document.title}\n$facts") + listOfNotNull(verdicts, body.ifBlank { null })).joinToString("\n\n")
        return truncated(section, limit, task.docPath)
    }

    private fun workProcedure(root: Path, task: StoredTaskDocument): String {
        val values = mapOf(
            "taskDocument" to root.resolve(task.docPath).normalize().toString(),
            "taskId" to task.document.id.value,
            "project" to shellWord(project),
        )
        return PLACEHOLDER.replace(WORK_PROCEDURE) { match -> values[match.groupValues[1]] ?: match.value }
    }

    private fun shellWord(value: String): String =
        if (SHELL_SAFE.matches(value)) value else "'" + value.replace("'", "'\\''") + "'"

    private fun readOverview(root: Path): String? {
        val text = readText(root, root.resolve(OVERVIEW_FILE)) ?: return null
        if (text.length <= OVERVIEW_LIMIT) return text
        val split = MarkdownSections.split(text, TaskSections.DIRECTOR_MEMO)
        val memos = split.section?.let { MarkdownSections.keepNewest(it, MEMO_LIMIT, OVERVIEW_FILE) }
        val rest = truncated(split.rest, OVERVIEW_LIMIT - (memos?.length ?: 0), OVERVIEW_FILE)
        return listOfNotNull(rest.ifBlank { null }, memos).joinToString("\n\n")
    }

    private fun linkedDecisions(root: Path, task: StoredTaskDocument): List<Entry> {
        val body = task.document.body
        return markdownFiles(root.resolve(DECISION_DIR))
            .filter { file -> isMentioned(file.fileName.toString().removeSuffix(".md"), body) }
            .mapNotNull { file -> entryOf(root, file, DECISION_LIMIT) }
    }

    private fun entryOf(root: Path, file: Path, limit: Int): Entry? {
        val name = file.fileName.toString().removeSuffix(".md")
        val text = readLimited(root, file, limit) ?: return null
        return Entry(name, "### $name\n$text", root.relativize(file).toString())
    }

    private class Entry(val name: String, val text: String, val location: String)

    private fun isMentioned(stem: String, body: String): Boolean {
        if (body.contains(stem)) return true
        val number = stem.takeWhile(Char::isDigit).takeIf { it.isNotEmpty() } ?: return false
        return Regex("결정[ /]*$number(?!\\d)").containsMatchIn(body)
    }

    private fun recentMeetings(root: Path): List<Entry> =
        markdownFiles(root.resolve(MEETING_DIR))
            .sortedByDescending { it.fileName.toString() }
            .take(MEETING_COUNT)
            .mapNotNull { file -> entryOf(root, file, MEETING_LIMIT) }

    private fun markdownFiles(directory: Path): List<Path> =
        try {
            Files.list(directory).use { stream ->
                stream.filter { it.fileName.toString().endsWith(".md") && Files.isRegularFile(it) }
                    .sorted()
                    .toList()
            }
        } catch (missing: IOException) {
            emptyList()
        }

    private fun readLimited(root: Path, file: Path, limit: Int): String? =
        readText(root, file)?.let { truncated(it, limit, root.relativize(file).toString()) }

    private fun readText(root: Path, file: Path): String? {
        val real = try {
            file.toRealPath()
        } catch (missing: IOException) {
            return null
        }
        if (!real.startsWith(root)) return null
        val text = try {
            Files.readString(real).trim()
        } catch (unreadable: IOException) {
            return null
        }
        return text.takeIf { it.isNotEmpty() }
    }

    private fun truncated(text: String, limit: Int, location: String): String =
        if (text.length <= limit) text else "${text.take(limit).trimEnd()}\n…(길어서 여기까지만 담았어요. 전체: $location)"

    private companion object {
        const val OVERVIEW_FILE = "00_개요.md"
        const val DECISION_DIR = "설계/결정"
        const val MEETING_DIR = "회의"
        const val TOTAL_LIMIT = 9_000
        const val OVERVIEW_LIMIT = 3_000
        const val MEMO_LIMIT = 1_500
        const val TASK_LIMIT = 4_000
        const val DECISION_LIMIT = 1_500
        const val DECISION_COUNT = 3
        const val MEETING_LIMIT = 1_500
        const val MEETING_COUNT = 2
        const val SECTION_OVERHEAD = 30
        const val SEPARATOR = 2
        const val NOTE_RESERVE = 160
        const val MIN_TRUNCATED = 300
        const val TRUNCATION_NOTE_RESERVE = 120
        const val DEFAULT_INTRO = "새 세션이 시작됐어요."
        const val WORK_PROCEDURE_RESOURCE = "/briefing/work-procedure.md"
        val PLACEHOLDER = Regex("\\{\\{(\\w+)}}")
        val SHELL_SAFE = Regex("[A-Za-z0-9._/-]+")
        val WORK_PROCEDURE: String by lazy {
            checkNotNull(BriefingComposer::class.java.getResourceAsStream(WORK_PROCEDURE_RESOURCE)) { "missing $WORK_PROCEDURE_RESOURCE" }
                .use { it.readAllBytes().toString(Charsets.UTF_8).trim() }
        }
        val INTRO_BY_SOURCE = mapOf(
            "startup" to "새 세션이 시작됐어요.",
            "resume" to "이전 세션을 이어서 해요.",
            "clear" to "대화를 비워서 처음부터 다시 시작해요.",
            "compact" to "대화가 요약되어 앞의 내용이 줄었어요. 같은 문서를 다시 전달해요.",
        )
    }
}
