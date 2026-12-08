package io.github.kitoha.ilgaemi.ingest.internal

import io.github.kitoha.ilgaemi.session.SessionQuery
import io.github.kitoha.ilgaemi.session.SessionTaskLink
import io.github.kitoha.ilgaemi.shared.config.ActiveConfig
import io.github.kitoha.ilgaemi.task.TaskQuery
import io.github.kitoha.ilgaemi.task.TaskState
import io.github.kitoha.ilgaemi.vault.DirectionTasks
import io.github.kitoha.ilgaemi.vault.TaskId
import io.github.kitoha.ilgaemi.vault.VaultFolders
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
    private val directionTasks: DirectionTasks,
    private val vaultFolders: VaultFolders,
) {

    fun decide(projectId: String, sessionId: String, body: String): Map<String, Any> {
        val root = objectMapper.readTree(body)
        val tool = root.get("tool_name")?.takeIf(JsonNode::isString)?.stringValue() ?: return ALLOW
        val input = root.get("tool_input") ?: return ALLOW
        val link = sessionQuery.linkOf(sessionId) ?: return ALLOW
        val reason = secretReason(tool, input)
            ?: branchReason(tool, input, link)
            ?: forbiddenEditReason(projectId, link, tool, input)
            ?: waitingTaskReason(projectId, link, tool)
        return reason?.let(::deny) ?: ALLOW
    }

    private fun secretReason(tool: String, input: JsonNode): String? {
        val texts = strings(input)
        val tokenCandidates = if (tool in EDIT_TOOLS) editPaths(input) else texts
        if (tokenCandidates.any { DIRECTOR_TOKEN in it }) return "디렉터 토큰은 개미가 읽을 수 없어요"
        val reachesNetwork = tool == "Bash" || tool == "WebFetch"
        if (tool == "Bash" && texts.any { DIRECTOR_COMMAND.containsMatchIn(it) }) {
            return "`ilgaemi open`, `install-hooks`, `uninstall`은 디렉터만 실행해요"
        }
        if (reachesNetwork && texts.any(::callsDirectorApi)) return "디렉터·관리 API는 개미가 직접 부를 수 없어요. 개미 선언은 ilgaemi 명령으로 해 주세요"
        return null
    }

    private fun callsDirectorApi(text: String): Boolean {
        val usesNetworkClient = NETWORK_CLIENT.containsMatchIn(text)
        return API_PATH.findAll(text).any { match ->
            val token = match.value
            match.groupValues[1] != ANT_API && !pointsOutsideDaemon(token) && (DAEMON_HOST.containsMatchIn(token) || usesNetworkClient)
        }
    }

    private fun pointsOutsideDaemon(token: String): Boolean {
        val host = URL_HOST.find(token)?.groupValues?.get(1) ?: return false
        return !DAEMON_HOST.matches(host)
    }

    private fun editPaths(input: JsonNode): List<String> =
        EDIT_PATH_FIELDS.mapNotNull { input.get(it)?.takeIf(JsonNode::isString)?.stringValue() }

    private fun branchReason(tool: String, input: JsonNode, link: SessionTaskLink): String? {
        if (tool != "Bash") return null
        val commands = strings(input)
        if (commands.any { GH_PR_MERGE.containsMatchIn(it) }) return "PR 병합은 디렉터가 해요. 개미는 `gh pr merge`를 쓰지 않아요"
        if (commands.any(::pushesToMain)) return "main으로는 push하지 않아요. 업무 브랜치로 push하고 PR을 열어 주세요"
        if (commands.any { GIT_MERGE.containsMatchIn(it) && (link.branch in MAIN_BRANCHES || SWITCH_TO_MAIN.containsMatchIn(it)) }) {
            return "main에서는 병합하지 않아요. 병합은 디렉터가 해요"
        }
        return null
    }

    private fun pushesToMain(command: String): Boolean = GIT_PUSH.findAll(command).any { push ->
        val rest = command.substring(push.range.last + 1).substringBefore('\n').split(Regex("[;&|]"), limit = 2).first()
        rest.split(Regex("\\s+")).any { argument -> MAIN_REFSPEC.matches(argument) }
    }

    private fun forbiddenEditReason(projectId: String, link: SessionTaskLink, tool: String, input: JsonNode): String? {
        if (tool !in EDIT_TOOLS) return null
        val target = editPaths(input).firstOrNull() ?: return null
        val project = activeConfig.projects().firstOrNull { it.name == projectId }
        val overview = project?.let { normalized(it.vault.resolve(OVERVIEW_FILE).toString()) }
        if (overview != null && normalized(target) == overview) return overviewReason(projectId, link, overview)
        val name = normalized(target)?.fileName?.toString() ?: return null
        if (isEnvFile(name)) return "`.env` 파일은 개미가 고치지 않아요. 비밀 값은 디렉터가 직접 정해요"
        return null
    }

    private fun overviewReason(projectId: String, link: SessionTaskLink, overview: Path): String? {
        val onDirectionTask = runCatching { directionTasks.find(projectId)?.taskId == link.taskId }.getOrDefault(false)
        if (!onDirectionTask) return "설계 개요는 고칠 수 없어요. 바꾸고 싶으면 업무 문서에 제안으로 남겨 주세요"
        if (vaultFolders.isBlankOverview(overview)) return null
        return "설계 개요는 빈 양식일 때 한 번만 쓸 수 있어요. 더 바꿀 것은 업무 문서에 제안으로 남겨 주세요"
    }

    private fun isEnvFile(name: String): Boolean =
        (name == ".env" || name.startsWith(".env.")) && ENV_TEMPLATE_SUFFIXES.none { name.endsWith(it) }

    private fun waitingTaskReason(projectId: String, link: SessionTaskLink, tool: String): String? {
        if (tool !in EDIT_TOOLS) return null
        val taskId = link.taskId.takeIf(TaskId::isValid) ?: return null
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
        private val MAIN_BRANCHES = setOf("main", "master")
        private val ENV_TEMPLATE_SUFFIXES = listOf(".example", ".sample", ".template", ".dist")
        private val GH_PR_MERGE = Regex("(?:^|[;&|(`'\"\\n]|\\$\\()\\s*(?:\\w+=\\S*\\s+)*gh\\s+pr\\s+merge(?![\\w-])")
        private val GIT_PUSH = Regex("(?:^|[;&|(`'\"\\n]|\\$\\()\\s*(?:\\w+=\\S*\\s+)*git\\s+(?:-\\S+\\s+(?:\\S+\\s+)?){0,5}push(?![\\w-])")
        private val GIT_MERGE = Regex("(?:^|[;&|(`'\"\\n]|\\$\\()\\s*(?:\\w+=\\S*\\s+)*git\\s+merge(?![\\w-])")
        private val SWITCH_TO_MAIN = Regex("\\bgit\\s+(?:checkout|switch)\\s+(?:-\\S+\\s+)*(?:main|master)\\b")
        private val MAIN_REFSPEC = Regex("^\\+?(?:[^:\\s]*:)?(?:refs/heads/)?(?:main|master)$")
        private val EDIT_TOOLS = setOf("Edit", "Write", "MultiEdit", "NotebookEdit")
        private val EDIT_PATH_FIELDS = listOf("file_path", "notebook_path")
        private val DIRECTOR_COMMAND = Regex("(?:^|[;&|(`'\"\\n]|\\$\\()\\s*(?:(?:\\w+=\\S*|sudo|env|exec|command|nohup)\\s+)*(?:\\S*/)?ilgaemi\\s+(?:open|install-hooks|uninstall|uninstall-launchd)(?![\\w-])")
        private val API_PATH = Regex("\\S*/api/([A-Za-z][A-Za-z0-9_-]*)")
        private val URL_HOST = Regex("[A-Za-z][A-Za-z0-9+.-]*://(?:[^/@\\s]*@)?(\\[[^\\]]*]|[^/\\s:'\"]+)")
        private val DAEMON_HOST = Regex("127\\.0\\.0\\.1|localhost|\\[::1]|0\\.0\\.0\\.0")
        private val NETWORK_CLIENT = Regex("\\b(?:curl|wget|httpie|xh|nc|ncat)\\b")
    }
}
