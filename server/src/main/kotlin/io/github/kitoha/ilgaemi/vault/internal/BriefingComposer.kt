package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.Briefing
import io.github.kitoha.ilgaemi.vault.StoredTaskDocument
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

class BriefingComposer(vault: Path) {

    private val vaultRoot: Path? = try {
        vault.toRealPath()
    } catch (missing: IOException) {
        null
    }

    fun compose(task: StoredTaskDocument?, source: String?): Briefing? {
        val root = vaultRoot ?: return null
        val sections = linkedMapOf<String, String>()

        readLimited(root, root.resolve(OVERVIEW_FILE), OVERVIEW_LIMIT)?.let { sections["개요"] = it }
        if (task != null) {
            sections["맡은 업무"] = taskSection(task)
            val decisions = linkedDecisions(root, task)
            if (decisions.isNotEmpty()) sections["연결된 결정"] = decisions.joinToString("\n\n")
        }
        val meetings = recentMeetings(root)
        if (meetings.isNotEmpty()) sections["최근 회의록"] = meetings.joinToString("\n\n")

        if (sections.isEmpty()) return null
        val body = sections.entries.mapIndexed { index, (title, content) -> "## ${index + 1}. $title\n\n$content" }
        return Briefing(
            text = (listOf(header(source)) + body).joinToString("\n\n"),
            sections = sections.keys.toList(),
        )
    }

    private fun header(source: String?): String =
        "# 일개미 출근 문서\n\n${INTRO_BY_SOURCE[source] ?: DEFAULT_INTRO} 아래를 읽고 시작하세요."

    private fun taskSection(task: StoredTaskDocument): String {
        val document = task.document
        val facts = listOfNotNull(
            "상태: ${document.state}",
            document.role?.let { "역할: $it" },
            document.deps.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "선행: ") { it.value },
        ).joinToString(" · ")
        val body = truncated(document.body.trim(), TASK_LIMIT, task.docPath)
        return "### ${document.id.value} ${document.title}\n$facts\n\n$body"
    }

    private fun linkedDecisions(root: Path, task: StoredTaskDocument): List<String> {
        val body = task.document.body
        return markdownFiles(root.resolve(DECISION_DIR))
            .filter { file -> isMentioned(file.fileName.toString().removeSuffix(".md"), body) }
            .take(DECISION_COUNT)
            .mapNotNull { file -> readLimited(root, file, DECISION_LIMIT)?.let { "### ${file.fileName.toString().removeSuffix(".md")}\n$it" } }
    }

    private fun isMentioned(stem: String, body: String): Boolean {
        if (body.contains(stem)) return true
        val number = stem.takeWhile(Char::isDigit).takeIf { it.isNotEmpty() } ?: return false
        return Regex("결정[ /]*$number(?!\\d)").containsMatchIn(body)
    }

    private fun recentMeetings(root: Path): List<String> =
        markdownFiles(root.resolve(MEETING_DIR))
            .sortedByDescending { it.fileName.toString() }
            .take(MEETING_COUNT)
            .mapNotNull { file -> readLimited(root, file, MEETING_LIMIT)?.let { "### ${file.fileName.toString().removeSuffix(".md")}\n$it" } }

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

    private fun readLimited(root: Path, file: Path, limit: Int): String? {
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
        if (text.isEmpty()) return null
        return truncated(text, limit, root.relativize(real).toString())
    }

    private fun truncated(text: String, limit: Int, location: String): String =
        if (text.length <= limit) text else "${text.take(limit).trimEnd()}\n…(길어서 여기까지만 담았어요. 전체: $location)"

    private companion object {
        const val OVERVIEW_FILE = "00_개요.md"
        const val DECISION_DIR = "설계/결정"
        const val MEETING_DIR = "회의"
        const val OVERVIEW_LIMIT = 4_000
        const val TASK_LIMIT = 6_000
        const val DECISION_LIMIT = 2_500
        const val DECISION_COUNT = 3
        const val MEETING_LIMIT = 2_500
        const val MEETING_COUNT = 2
        const val DEFAULT_INTRO = "새 세션이 시작됐어요."
        val INTRO_BY_SOURCE = mapOf(
            "startup" to "새 세션이 시작됐어요.",
            "resume" to "이전 세션을 이어서 해요.",
            "clear" to "대화를 비워서 처음부터 다시 시작해요.",
            "compact" to "대화가 요약되어 앞의 내용이 줄었어요. 같은 문서를 다시 전달해요.",
        )
    }
}
