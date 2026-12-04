package io.github.kitoha.ilgaemi.report.internal

import io.github.kitoha.ilgaemi.report.ActivityKind
import java.nio.file.InvalidPathException
import java.nio.file.Path

data class ToolLine(
    val kind: ActivityKind,
    val text: String,
    val failed: Boolean = false,
    val editedFile: String? = null,
)

object ToolLines {

    private const val MAX_TEXT_LENGTH = 120
    private const val WORKTREES = ".worktrees"
    private val EXIT_CODE = Regex("^Exit code (\\d+)")
    private val COMMIT_SUMMARY = Regex("(?m)^\\[[^]\\n]*?\\s([0-9a-f]{7,40})] (.+)$")
    private val GIT_COMMIT = Regex("(?:^|[;&|\\n]\\s*)(?:\\w+=\\S*\\s+)*git\\s+(?:-C\\s+\\S+\\s+)?commit(?:\\s|$)")
    private val ILGAEMI = Regex("(?:^|[;&|\\n]\\s*)(?:\\S*/)?ilgaemi\\s+(done|ask|wait)(?:\\s|$)")

    fun of(call: ToolCall, projectRoot: String): ToolLine? = when {
        call.tool in ToolCall.FILE_TOOLS -> fileLine(call, projectRoot)
        call.tool == ToolCall.BASH -> commandLine(call)
        else -> null
    }

    private fun fileLine(call: ToolCall, projectRoot: String): ToolLine? {
        if (call.failed) return null
        val file = call.filePath ?: return null
        val shown = shownPath(file, projectRoot, call.cwd)
        val verb = if (call.tool == "Write" && call.responseType == "create") "새로 만듦" else "고침"
        return ToolLine(ActivityKind.FILE, "$shown $verb", editedFile = file)
    }

    private fun commandLine(call: ToolCall): ToolLine? {
        val command = call.command ?: return null
        val shown = firstLine(command) ?: return null
        if (call.failed) return failedCommand(call, shown)
        commitLine(call, command)?.let { return it }
        return when (ILGAEMI.find(command)?.groupValues?.get(1)) {
            "done" -> ToolLine(ActivityKind.CLOCK_OUT, "퇴근 선언")
            "ask", "wait" -> null
            else -> ToolLine(ActivityKind.COMMAND, "명령 실행: $shown · ${outcomeOf(call)}")
        }
    }

    private fun failedCommand(call: ToolCall, shown: String): ToolLine {
        val exitCode = call.error?.let { EXIT_CODE.find(it) }?.groupValues?.get(1)
        val outcome = when {
            call.interrupted -> "중단됨"
            exitCode != null -> "종료 코드 $exitCode"
            else -> "실행하지 못함"
        }
        return ToolLine(ActivityKind.COMMAND, "명령 실패: $shown · $outcome", failed = true)
    }

    private fun outcomeOf(call: ToolCall): String = when {
        call.interrupted -> "중단됨"
        call.backgroundTaskId != null -> "백그라운드 실행"
        else -> "종료 코드 0"
    }

    private fun commitLine(call: ToolCall, command: String): ToolLine? {
        val summary = call.stdout?.takeIf { call.commitSha != null || GIT_COMMIT.containsMatchIn(command) }
            ?.let { COMMIT_SUMMARY.find(it) }
        val sha = call.commitSha ?: summary?.groupValues?.get(1) ?: return null
        val verb = if (call.commitKind == "amended") "커밋 고침" else "커밋"
        val subject = summary?.groupValues?.get(2)?.let(::firstLine)
        return ToolLine(ActivityKind.COMMIT, listOfNotNull("$verb $sha", subject).joinToString(" · "))
    }

    fun firstLine(text: String): String? =
        text.lineSequence().map(String::trim).firstOrNull(String::isNotEmpty)
            ?.let { if (it.length > MAX_TEXT_LENGTH) it.take(MAX_TEXT_LENGTH - 1) + "…" else it }

    private fun shownPath(file: String, projectRoot: String, cwd: String?): String =
        try {
            val path = Path.of(file)
            relativeUnder(path, Path.of(projectRoot))?.let(::withoutWorktree)
                ?: cwd?.let { relativeUnder(path, Path.of(it)) }?.joinToString("/")
                ?: file
        } catch (invalid: InvalidPathException) {
            file
        }

    private fun relativeUnder(path: Path, base: Path): Path? =
        if (path.isAbsolute && path != base && path.startsWith(base)) base.relativize(path) else null

    private fun withoutWorktree(relative: Path): String {
        val parts = relative.map(Path::toString)
        val inWorktree = parts.size > 2 && parts.first() == WORKTREES
        return (if (inWorktree) parts.drop(2) else parts).joinToString("/")
    }
}
