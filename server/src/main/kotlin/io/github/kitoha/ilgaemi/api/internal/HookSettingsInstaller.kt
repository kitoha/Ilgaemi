package io.github.kitoha.ilgaemi.api.internal

import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Clock
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

class UnreadableSettingsException(message: String, cause: Throwable? = null) : RuntimeException(message, cause)

data class HookInstallResult(
    val settingsPath: Path,
    val backupPath: Path?,
    val added: List<String>,
    val updated: List<String>,
)

data class HookInstallStatus(
    val settingsPath: Path,
    val missingEvents: List<String>,
    val error: String?,
) {
    val installed: Boolean get() = missingEvents.isEmpty() && error == null
}

class HookSettingsInstaller(
    private val settingsPath: Path,
    private val port: Int,
    private val token: String,
    private val clock: Clock,
    private val mapper: ObjectMapper,
) {

    fun inspect(): HookInstallStatus {
        val original = try {
            settingsPath.takeIf(Files::exists)?.let(Files::readString)
        } catch (failure: java.io.IOException) {
            return HookInstallStatus(settingsPath, EVENTS, "$settingsPath cannot be read: ${failure.message}")
        }
        val root = try {
            parseRoot(original)
        } catch (failure: UnreadableSettingsException) {
            return HookInstallStatus(settingsPath, EVENTS, failure.message ?: "settings file cannot be read")
        }
        val hooks = root.get("hooks") as? ObjectNode
        val missing = EVENTS.filter { event ->
            val groups = hooks?.get(event) as? ArrayNode
            groups == null || groups.none { group -> ownHooks(group, event).any { isCurrent(it, event) } }
        }
        return HookInstallStatus(settingsPath, missing, null)
    }

    fun install(): HookInstallResult {
        val original = settingsPath.takeIf(Files::exists)?.let(Files::readString)
        val root = parseRoot(original)
        val hooks = hooksSection(root)
        val added = mutableListOf<String>()
        val updated = mutableListOf<String>()
        EVENTS.forEach { event ->
            when (mergeEvent(hooks, event)) {
                Merge.ADDED -> added += event
                Merge.UPDATED -> updated += event
                Merge.UNCHANGED -> Unit
            }
        }
        if (added.isEmpty() && updated.isEmpty()) {
            return HookInstallResult(settingsPath, null, added, updated)
        }
        val backupPath = original?.let { backUp() }
        write(mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n")
        return HookInstallResult(settingsPath, backupPath, added, updated)
    }

    private fun parseRoot(original: String?): ObjectNode {
        if (original == null || original.isBlank()) return mapper.createObjectNode()
        val parsed = try {
            mapper.readTree(original)
        } catch (failure: JacksonException) {
            throw UnreadableSettingsException("$settingsPath is not valid JSON", failure)
        }
        return parsed as? ObjectNode ?: throw UnreadableSettingsException("$settingsPath is not a JSON object")
    }

    private fun hooksSection(root: ObjectNode): ObjectNode {
        val existing = root.get("hooks") ?: return root.putObject("hooks")
        return existing as? ObjectNode ?: throw UnreadableSettingsException("\"hooks\" in $settingsPath is not an object")
    }

    private fun mergeEvent(hooks: ObjectNode, event: String): Merge {
        val groups = hooks.get(event) ?: hooks.putArray(event)
        if (groups !is ArrayNode) throw UnreadableSettingsException("\"hooks.$event\" in $settingsPath is not an array")
        val desired = desiredHook(event)
        val ours = groups.flatMap { group -> ownHooks(group, event) }
        if (ours.isEmpty()) {
            groups.addObject().putArray("hooks").add(desired)
            return Merge.ADDED
        }
        val stale = ours.filterNot { isCurrent(it, event) }
        stale.forEach { refresh(it, desired) }
        return if (stale.isNotEmpty()) Merge.UPDATED else Merge.UNCHANGED
    }

    private fun ownHooks(group: JsonNode, event: String): List<ObjectNode> {
        val entries = group.get("hooks") as? ArrayNode ?: return emptyList()
        return entries.filterIsInstance<ObjectNode>().filter { it.isIlgaemiHook(event) }
    }

    private fun ObjectNode.isIlgaemiHook(event: String): Boolean =
        get("type")?.asString() == "http" &&
            get("url")?.asString()?.let { it.startsWith(LOCAL_HOOK_PREFIX) && it.endsWith("/hooks/$event") } == true

    private fun isCurrent(hook: ObjectNode, event: String): Boolean =
        hook.get("url")?.asString() == hookUrl(event) &&
            hook.get("headers")?.get("Authorization")?.asString() == bearer() &&
            hook.get("headers")?.get(TASK_HEADER)?.asString() == TASK_HEADER_VALUE &&
            hook.get("allowedEnvVars")?.any { it.asString() == TASK_ENV_VAR } == true &&
            (event != STOP_EVENT || hook.get("timeout")?.asInt() == STOP_TIMEOUT_SECONDS)

    private fun refresh(hook: ObjectNode, desired: ObjectNode) {
        hook.put("type", "http")
        hook.put("url", desired.get("url").asString())
        val headers = hook.get("headers") as? ObjectNode ?: hook.putObject("headers")
        headers.put("Authorization", bearer())
        headers.put(TASK_HEADER, TASK_HEADER_VALUE)
        val allowed = hook.get("allowedEnvVars") as? ArrayNode ?: hook.putArray("allowedEnvVars")
        if (allowed.none { it.asString() == TASK_ENV_VAR }) allowed.add(TASK_ENV_VAR)
        desired.get("timeout")?.let { hook.put("timeout", it.asInt()) }
    }

    private fun hookUrl(event: String) = "http://127.0.0.1:$port/hooks/$event"

    private fun bearer() = "Bearer $token"

    private fun desiredHook(event: String): ObjectNode = mapper.createObjectNode().apply {
        put("type", "http")
        put("url", hookUrl(event))
        putObject("headers")
            .put("Authorization", bearer())
            .put(TASK_HEADER, TASK_HEADER_VALUE)
        putArray("allowedEnvVars").add(TASK_ENV_VAR)
        if (event == STOP_EVENT) put("timeout", STOP_TIMEOUT_SECONDS)
    }

    private fun backUp(): Path {
        val stamp = BACKUP_STAMP.format(clock.instant().atOffset(ZoneOffset.UTC))
        val backup = settingsPath.resolveSibling("${settingsPath.fileName}.ilgaemi-backup-$stamp")
        Files.copy(settingsPath.toRealPath(), backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
        return backup
    }

    private fun write(content: String) {
        val target = if (Files.exists(settingsPath)) settingsPath.toRealPath() else settingsPath.toAbsolutePath()
        val directory = target.parent
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, ".${target.fileName}", ".ilgaemi-tmp")
        try {
            Files.writeString(temp, content)
            if (Files.exists(target)) {
                Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(target))
            }
            Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private enum class Merge { ADDED, UPDATED, UNCHANGED }

    companion object {
        val EVENTS: List<String> = listOf(
            "SessionStart",
            "UserPromptSubmit",
            "PreToolUse",
            "PostToolUse",
            "Stop",
            "SubagentStop",
            "SessionEnd",
        )
        private const val STOP_EVENT = "Stop"
        private const val STOP_TIMEOUT_SECONDS = 600
        private const val TASK_HEADER = "X-Ilgaemi-Task"
        private const val TASK_ENV_VAR = "ILGAEMI_TASK"
        private const val TASK_HEADER_VALUE = "\$$TASK_ENV_VAR"
        private const val LOCAL_HOOK_PREFIX = "http://127.0.0.1:"
        private val BACKUP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    }
}
