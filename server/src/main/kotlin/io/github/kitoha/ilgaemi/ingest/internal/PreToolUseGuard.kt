package io.github.kitoha.ilgaemi.ingest.internal

import io.github.kitoha.ilgaemi.session.SessionQuery
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.vault.TaskId
import org.springframework.stereotype.Component
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import java.io.IOException
import java.nio.file.InvalidPathException
import java.nio.file.Path

@Component
class PreToolUseGuard(
    private val objectMapper: ObjectMapper,
    private val activeConfig: ActiveConfig,
    private val sessionQuery: SessionQuery,
    private val taskQuery: TaskQuery,
) {

    fun decide(projectId: String, sessionId: String, body: String): Map<String, Any> {
        val root = objectMapper.readTree(body)
        val tool = root.get("tool_name")?.takeIf(JsonNode::isString)?.stringValue() ?: return ALLOW
        val input = root.get("tool_input") ?: return ALLOW
        val reason = secretReason(tool, input)
            ?: overviewReason(projectId, tool, input)
            ?: waitingTaskReason(projectId, sessionId, tool)
        return reason?.let(::deny) ?: ALLOW
    }

    private fun secretReason(tool: String, input: JsonNode): String? {
        val texts = strings(input)
        if (texts.any { DIRECTOR_TOKEN in it }) return "디렉터 토큰은 개미가 읽을 수 없어요"
        val reachesNetwork = tool == "Bash" || tool == "WebFetch"
        if (tool == "Bash" && texts.any { DIRECTOR_COMMAND.containsMatchIn(it) }) {
            return "`ilgaemi open`과 `ilgaemi install-hooks`는 디렉터만 실행해요"
        }
        if (reachesNetwork && texts.any(::callsDirectorApi)) return "디렉터·관리 API는 개미가 직접 부를 수 없어요. 개미 선언은 ilgaemi 명령으로 해 주세요"
        return null
    }

    private fun callsDirectorApi(text: String): Boolean {
        val paths = API_PATH.findAll(text).map { it.groupValues[1] }.toList()
        if (paths.none { it != ANT_API }) return false
        return NETWORK_CLIENT.containsMatchIn(text)
    }

    private fun overviewReason(projectId: String, tool: String, input: JsonNode): String? {
        if (tool !in EDIT_TOOLS) return null
        val project = activeConfig.projects().firstOrNull { it.name == projectId } ?: return null
        val overview = normalized(project.vault.resolve(OVERVIEW_FILE).toString())
        val target = EDIT_PATH_FIELDS.firstNotNullOfOrNull { input.get(it)?.takeIf(JsonNode::isString)?.stringValue() } ?: return null
        return if (normalized(target) == overview) "설계 개요는 고칠 수 없어요. 바꾸고 싶으면 업무 문서에 제안으로 남겨 주세요" else null
    }

    private fun waitingTaskReason(projectId: String, sessionId: String, tool: String): String? {
        if (tool !in EDIT_TOOLS) return null
        val taskId = sessionQuery.linkedTaskOf(sessionId)?.takeIf(TaskId::isValid) ?: return null
        val state = taskQuery.stateOf(projectId, TaskId.of(taskId)) ?: return null
        return when (TaskState.fromLabel(state)) {
            TaskState.QUESTION -> "업무 $taskId 는 ${TaskState.QUESTION.label} 상태예요. 디렉터의 답을 기다리는 동안 파일을 고치지 않아요"
            TaskState.WAITING -> "업무 $taskId 는 ${TaskState.WAITING.label} 상태예요. 선행 업무가 끝나기 전에는 파일을 고치지 않아요"
            else -> null
        }
    }

    private fun strings(node: JsonNode): List<String> = when {
        node.isString -> listOf(node.stringValue())
        node.isContainer -> node.values().flatMap(::strings)
        else -> emptyList()
    }

    private fun normalized(raw: String): Path? =
        try {
            val path = Path.of(raw)
            try {
                path.toRealPath()
            } catch (missing: IOException) {
                path.toAbsolutePath().normalize()
            }
        } catch (invalid: InvalidPathException) {
            null
        }

    private fun deny(reason: String): Map<String, Any> = mapOf(
        "hookSpecificOutput" to mapOf(
            "hookEventName" to PRE_TOOL_USE,
            "permissionDecision" to "deny",
            "permissionDecisionReason" to reason,
        ),
    )

    companion object {
        const val PRE_TOOL_USE = "PreToolUse"
        private val ALLOW: Map<String, Any> = emptyMap()
        private const val DIRECTOR_TOKEN = "director-token"
        private const val OVERVIEW_FILE = "00_개요.md"
        private const val ANT_API = "ant"
        private val EDIT_TOOLS = setOf("Edit", "Write", "MultiEdit", "NotebookEdit")
        private val EDIT_PATH_FIELDS = listOf("file_path", "notebook_path")
        private val DIRECTOR_COMMAND = Regex("(?:^|[;&|(`'\"\\n]|\\$\\()\\s*(?:(?:\\w+=\\S*|sudo|env|exec|command|nohup)\\s+)*(?:\\S*/)?ilgaemi\\s+(?:open|install-hooks)(?![\\w-])")
        private val API_PATH = Regex("/api/([A-Za-z][A-Za-z0-9_-]*)")
        private val NETWORK_CLIENT = Regex("\\b(?:curl|wget|httpie|xh|nc|ncat)\\b|://|127\\.0\\.0\\.1|localhost")
    }
}
