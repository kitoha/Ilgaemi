package io.github.kitoha.ilgaemi.api.internal

import io.github.kitoha.ilgaemi.shared.agents.AgentChange
import io.github.kitoha.ilgaemi.shared.agents.ReviewerAgent
import org.slf4j.LoggerFactory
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
    val bundles: Set<HookBundle>,
    val added: List<String>,
    val updated: List<String>,
    val removed: List<String>,
    val reviewerAgentPath: Path,
    val reviewerAgent: AgentChange,
    val reviewerAgentBackupPath: Path?,
)

data class HookRemovalResult(
    val settingsPath: Path,
    val backupPath: Path?,
    val removed: List<String>,
)

data class HookInstallPreview(
    val settingsPath: Path,
    val bundles: Set<HookBundle>,
    val added: List<String>,
    val updated: List<String>,
    val removed: List<String>,
    val addition: String,
    val reviewerAgentPath: Path,
    val reviewerAgent: AgentChange,
)

data class HookBundleStatus(
    val bundle: HookBundle,
    val chosen: Boolean,
    val missingEvents: List<String>,
    val missingAgents: List<String> = emptyList(),
) {
    val installed: Boolean get() = missingEvents.isEmpty() && missingAgents.isEmpty()
}

data class HookInstallStatus(
    val settingsPath: Path,
    val bundles: List<HookBundleStatus>,
    val error: String?,
) {
    val missingEvents: List<String>
        get() = HookSettingsInstaller.EVENTS.filter { event ->
            bundles.any { it.chosen && event in it.missingEvents }
        }

    val missingAgents: List<String>
        get() = bundles.filter { it.chosen }.flatMap { it.missingAgents }.distinct()

    val installed: Boolean get() = missingEvents.isEmpty() && missingAgents.isEmpty() && error == null
}

class HookSettingsInstaller(
    private val settingsPath: Path,
    private val port: Int,
    private val token: String,
    private val clock: Clock,
    private val mapper: ObjectMapper,
    private val choice: HookBundleChoice,
    private val reviewerAgent: ReviewerAgent = ReviewerAgent(settingsPath.resolveSibling(ReviewerAgent.AGENTS_FILE), null, clock, mapper),
    private val legacySettingsPath: Path? = null,
) {

    private val log = LoggerFactory.getLogger(HookSettingsInstaller::class.java)

    fun inspect(): HookInstallStatus {
        val original = try {
            settingsPath.takeIf(Files::exists)?.let(Files::readString)
        } catch (failure: java.io.IOException) {
            return status(EVENTS, "$settingsPath cannot be read: ${failure.message}")
        }
        val root = try {
            parseRoot(settingsPath, original)
        } catch (failure: UnreadableSettingsException) {
            return status(EVENTS, failure.message ?: "settings file cannot be read")
        }
        val hooks = root.get("hooks") as? ObjectNode
        val missing = EVENTS.filter { event ->
            val groups = hooks?.get(event) as? ArrayNode
            groups == null || groups.none { group -> ownHooks(group, event).any { isCurrent(it, event) } }
        }
        return status(missing, null)
    }

    fun preview(requested: Set<HookBundle>? = null): HookInstallPreview {
        val bundles = requested ?: choice.read()
        val root = parseRoot(settingsPath, settingsPath.takeIf(Files::exists)?.let(Files::readString))
        val changes = apply(root, bundles)
        val agentChange = reviewerAgent.plannedChange(HookBundle.GATE in bundles)
        val addition = mapper.createObjectNode()
        val hooks = addition.putObject("hooks")
        (changes.added + changes.updated).forEach { event ->
            hooks.putArray(event).addObject().putArray("hooks").add(desiredHook(event))
        }
        val written = mapper.writerWithDefaultPrettyPrinter().writeValueAsString(addition)
        return HookInstallPreview(
            settingsPath = settingsPath,
            bundles = bundles,
            added = changes.added,
            updated = changes.updated,
            removed = changes.removed,
            addition = written.replace(token, MASKED_TOKEN),
            reviewerAgentPath = reviewerAgent.file,
            reviewerAgent = agentChange,
        )
    }

    @Synchronized
    fun install(requested: Set<HookBundle>? = null): HookInstallResult {
        val bundles = requested ?: choice.read()
        val original = settingsPath.takeIf(Files::exists)?.let(Files::readString)
        val root = parseRoot(settingsPath, original)
        val changes = apply(root, bundles)
        val backupPath = if (changes.isEmpty()) {
            null
        } else {
            val backup = original?.let { backUp(settingsPath) }
            write(settingsPath, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n")
            backup
        }
        removeLegacyHooks()
        val agent = reviewerAgent.apply(HookBundle.GATE in bundles)
        choice.save(bundles)
        return HookInstallResult(
            settingsPath = settingsPath,
            backupPath = backupPath,
            bundles = bundles,
            added = changes.added,
            updated = changes.updated,
            removed = changes.removed,
            reviewerAgentPath = reviewerAgent.file,
            reviewerAgent = agent.change,
            reviewerAgentBackupPath = agent.backupPath,
        )
    }

    @Synchronized
    fun uninstall(): HookRemovalResult {
        val original = settingsPath.takeIf(Files::exists)?.let(Files::readString)
        val root = parseRoot(settingsPath, original)
        reviewerAgent.apply(false)
        removeLegacyHooks()
        val removed = removeOwnHooks(root)
        if (removed.isEmpty()) return HookRemovalResult(settingsPath, null, removed)
        val backupPath = backUp(settingsPath)
        write(settingsPath, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n")
        return HookRemovalResult(settingsPath, backupPath, removed)
    }

    private fun removeOwnHooks(root: ObjectNode): List<String> {
        val hooks = root.get("hooks") as? ObjectNode ?: return emptyList()
        val removed = hooks.propertyNames().toList().filter { event -> removeEvent(hooks, event) }
        if (removed.isNotEmpty() && hooks.isEmpty) root.remove("hooks")
        return removed
    }

    private fun removeLegacyHooks() {
        val legacy = legacySettingsPath?.takeIf { it.toAbsolutePath() != settingsPath.toAbsolutePath() && Files.exists(it) } ?: return
        try {
            val root = parseRoot(legacy, Files.readString(legacy))
            if (removeOwnHooks(root).isEmpty()) return
            backUp(legacy)
            write(legacy, mapper.writerWithDefaultPrettyPrinter().writeValueAsString(root) + "\n")
        } catch (failure: UnreadableSettingsException) {
            log.warn("left {} alone because it cannot be read: {}", legacy, failure.message)
        } catch (failure: java.io.IOException) {
            log.warn("left {} alone because it cannot be read: {}", legacy, failure.message)
        }
    }

    private fun status(missing: List<String>, error: String?): HookInstallStatus {
        val chosen = choice.read()
        val bundles = HookBundle.entries.map { bundle ->
            HookBundleStatus(
                bundle = bundle,
                chosen = bundle in chosen,
                missingEvents = bundle.events.filter { it in missing },
                missingAgents = missingAgentsOf(bundle),
            )
        }
        return HookInstallStatus(settingsPath, bundles, error)
    }

    private fun missingAgentsOf(bundle: HookBundle): List<String> =
        if (bundle == HookBundle.GATE && !reviewerAgent.isCurrent()) listOf(ReviewerAgent.NAME) else emptyList()

    private fun apply(root: ObjectNode, bundles: Set<HookBundle>): Changes {
        val hooks = hooksSection(root)
        val added = mutableListOf<String>()
        val updated = mutableListOf<String>()
        val removed = mutableListOf<String>()
        EVENTS.forEach { event ->
            if (HookBundle.of(event) !in bundles) {
                if (removeEvent(hooks, event)) removed += event
                return@forEach
            }
            when (mergeEvent(hooks, event)) {
                Merge.ADDED -> added += event
                Merge.UPDATED -> updated += event
                Merge.UNCHANGED -> Unit
            }
        }
        return Changes(added, updated, removed)
    }

    private fun removeEvent(hooks: ObjectNode, event: String): Boolean {
        val groups = hooks.get(event) as? ArrayNode ?: return false
        var removed = false
        val emptied = mutableListOf<Int>()
        (0 until groups.size()).forEach { index ->
            val entries = groups.get(index).get("hooks") as? ArrayNode ?: return@forEach
            val ours = (0 until entries.size()).filter { (entries.get(it) as? ObjectNode)?.isIlgaemiHook(event) == true }
            if (ours.isEmpty()) return@forEach
            ours.asReversed().forEach(entries::remove)
            removed = true
            if (entries.isEmpty) emptied += index
        }
        emptied.asReversed().forEach(groups::remove)
        if (removed && groups.isEmpty) hooks.remove(event)
        return removed
    }

    private fun parseRoot(path: Path, original: String?): ObjectNode {
        if (original == null || original.isBlank()) return mapper.createObjectNode()
        val parsed = try {
            mapper.readTree(original)
        } catch (failure: JacksonException) {
            throw UnreadableSettingsException("$path is not valid JSON", failure)
        }
        return parsed as? ObjectNode ?: throw UnreadableSettingsException("$path is not a JSON object")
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

    private fun ObjectNode.isIlgaemiHook(event: String): Boolean = when (get("type")?.asString()) {
        "http" -> get("url")?.asString()?.let { ownUrl(event).matches(it) } == true &&
            (get("headers")?.has(TASK_HEADER) == true || get("headers")?.get("Authorization")?.asString() == bearer())
        "command" -> usesCommandHook(event) &&
            get("command")?.asString()?.let { isOwnCommand(it, event) } == true
        else -> false
    }

    private fun isOwnCommand(command: String, event: String): Boolean =
        command.startsWith("curl ") && command.contains("$TASK_HEADER:") && ownCommandTarget(event).containsMatchIn(command)

    private fun ownUrl(event: String) = Regex(ownUrlPattern(event))

    private fun ownCommandTarget(event: String) = Regex("'${ownUrlPattern(event)}'")

    private fun ownUrlPattern(event: String) = "${Regex.escape(LOCAL_HOOK_PREFIX)}\\d+/hooks/${Regex.escape(event)}"

    private fun usesCommandHook(event: String) = event == SESSION_START_EVENT

    private fun isCurrent(hook: ObjectNode, event: String): Boolean =
        if (usesCommandHook(event)) isCurrentCommandHook(hook, event) else isCurrentHttpHook(hook, event)

    private fun isCurrentCommandHook(hook: ObjectNode, event: String): Boolean =
        hook.get("type")?.asString() == "command" && hook.get("command")?.asString() == hookCommand(event)

    private fun isCurrentHttpHook(hook: ObjectNode, event: String): Boolean =
        hook.get("type")?.asString() == "http" &&
            hook.get("url")?.asString() == hookUrl(event) &&
            hook.get("headers")?.get("Authorization")?.asString() == bearer() &&
            hook.get("headers")?.get(TASK_HEADER)?.asString() == TASK_HEADER_VALUE &&
            hook.get("allowedEnvVars")?.any { it.asString() == TASK_ENV_VAR } == true &&
            (event != STOP_EVENT || hook.get("timeout")?.asInt() == STOP_TIMEOUT_SECONDS)

    private fun refresh(hook: ObjectNode, desired: ObjectNode) {
        if (desired.get("type").asString() == "command") {
            hook.remove(listOf("url", "headers", "allowedEnvVars"))
            hook.put("type", "command")
            hook.put("command", desired.get("command").asString())
            return
        }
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

    private fun hookCommand(event: String): String =
        "curl -q --silent --fail --noproxy '*' --max-time $COMMAND_HOOK_MAX_SECONDS --request POST " +
            "--header 'Content-Type: application/json' " +
            "--header '${shellQuoted("Authorization: ${bearer()}")}' " +
            "--header \"$TASK_HEADER: \${$TASK_ENV_VAR:-}\" " +
            "--data-binary @- '${hookUrl(event)}' 2>/dev/null || true"

    private fun shellQuoted(value: String) = value.replace("'", "'\\''")

    private fun desiredHook(event: String): ObjectNode = mapper.createObjectNode().apply {
        if (usesCommandHook(event)) {
            put("type", "command")
            put("command", hookCommand(event))
            return@apply
        }
        put("type", "http")
        put("url", hookUrl(event))
        putObject("headers")
            .put("Authorization", bearer())
            .put(TASK_HEADER, TASK_HEADER_VALUE)
        putArray("allowedEnvVars").add(TASK_ENV_VAR)
        if (event == STOP_EVENT) put("timeout", STOP_TIMEOUT_SECONDS)
    }

    private fun backUp(path: Path): Path {
        val stamp = BACKUP_STAMP.format(clock.instant().atOffset(ZoneOffset.UTC))
        val backup = path.resolveSibling("${path.fileName}.ilgaemi-backup-$stamp")
        Files.copy(path.toRealPath(), backup, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
        return backup
    }

    private fun write(path: Path, content: String) {
        val target = if (Files.exists(path)) path.toRealPath() else path.toAbsolutePath()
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

    private data class Changes(val added: List<String>, val updated: List<String>, val removed: List<String>) {
        fun isEmpty(): Boolean = added.isEmpty() && updated.isEmpty() && removed.isEmpty()
    }

    companion object {
        val EVENTS: List<String> = listOf(
            "SessionStart",
            "UserPromptSubmit",
            "PreToolUse",
            "PostToolUse",
            "PostToolUseFailure",
            "Stop",
            "SubagentStop",
            "SessionEnd",
        )
        private const val MASKED_TOKEN = "••••••"
        private const val SESSION_START_EVENT = "SessionStart"
        private const val COMMAND_HOOK_MAX_SECONDS = 10
        private const val STOP_EVENT = "Stop"
        private const val STOP_TIMEOUT_SECONDS = 600
        private const val TASK_HEADER = "X-Ilgaemi-Task"
        private const val TASK_ENV_VAR = "ILGAEMI_TASK"
        private const val TASK_HEADER_VALUE = "\$$TASK_ENV_VAR"
        private const val LOCAL_HOOK_PREFIX = "http://127.0.0.1:"
        private val BACKUP_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    }
}
