package io.github.kitoha.ilgaemi.shared.config

import org.yaml.snakeyaml.DumperOptions
import org.yaml.snakeyaml.LoaderOptions
import org.yaml.snakeyaml.Yaml
import org.yaml.snakeyaml.constructor.SafeConstructor
import org.yaml.snakeyaml.error.Mark
import org.yaml.snakeyaml.error.YAMLException
import org.yaml.snakeyaml.nodes.CollectionNode
import org.yaml.snakeyaml.nodes.MappingNode
import org.yaml.snakeyaml.nodes.Node
import org.yaml.snakeyaml.nodes.NodeTuple
import org.yaml.snakeyaml.nodes.ScalarNode
import org.yaml.snakeyaml.nodes.SequenceNode
import org.yaml.snakeyaml.nodes.Tag
import java.io.StringReader

data class ProjectEntry(
    val name: String,
    val root: String,
    val vault: String,
    val fast: List<String>,
    val full: List<String>,
)

class UneditableConfigException(reason: String) : RuntimeException(reason)

class ProjectsYaml(private val samePath: (String, String) -> Boolean) {

    fun add(source: String?, entry: ProjectEntry): String {
        val text = source.orEmpty()
        val written = Editor(text).add(entry)
        verify(text, written) { projects -> projects.add(entry.asMap()) }
        return written
    }

    fun replace(source: String, entry: ProjectEntry): String {
        val written = Editor(source).replace(entry)
        verify(source, written) { projects ->
            val target = projects.indexOfFirst { (it as? Map<*, *>)?.get(NAME)?.toString() == entry.name }
            projects[target] = merged(projects[target] as Map<*, *>, entry)
        }
        return written
    }

    private fun ProjectEntry.asMap(): Map<String, Any> = buildMap {
        put(NAME, name)
        put(ROOT, root)
        put(VAULT, vault)
        val commands = buildMap {
            if (fast.isNotEmpty()) put(FAST, fast)
            if (full.isNotEmpty()) put(FULL, full)
        }
        if (commands.isNotEmpty()) put(VERIFY, commands)
    }

    private fun merged(current: Map<*, *>, entry: ProjectEntry): Map<Any?, Any?> {
        val result = LinkedHashMap<Any?, Any?>(current)
        listOf(ROOT to entry.root, VAULT to entry.vault).forEach { (key, value) ->
            if (!samePathValue(current[key], value)) result[key] = value
        }
        val commands = LinkedHashMap<Any?, Any?>(current[VERIFY] as? Map<*, *> ?: emptyMap<Any, Any>())
        var changed = false
        listOf(FAST to entry.fast, FULL to entry.full).forEach { (key, value) ->
            if (commandOf(commands[key]) != value) {
                commands[key] = value
                changed = true
            }
        }
        if (changed) result[VERIFY] = commands
        return result
    }

    private fun samePathValue(current: Any?, wanted: String): Boolean = current is String && samePath(current, wanted)

    private fun commandOf(raw: Any?): List<String> = (raw as? List<*>)?.map { it.toString() }.orEmpty()

    private fun verify(before: String, after: String, change: (MutableList<Any?>) -> Unit) {
        val expected = LinkedHashMap<Any?, Any?>(load(before))
        val ilgaemi = LinkedHashMap<Any?, Any?>(expected[ILGAEMI] as? Map<*, *> ?: emptyMap<Any, Any>())
        val projects = ArrayList<Any?>(ilgaemi[PROJECTS] as? List<*> ?: emptyList<Any>())
        change(projects)
        ilgaemi[PROJECTS] = projects
        expected[ILGAEMI] = ilgaemi
        if (load(after) != expected) throw UneditableConfigException(CANNOT_EDIT)
    }

    private fun load(text: String): Map<*, *> {
        val loaded = try {
            Yaml(SafeConstructor(strictOptions())).load<Any?>(text)
        } catch (failure: YAMLException) {
            throw UneditableConfigException("설정 파일을 YAML로 읽을 수 없어요: ${failure.message}")
        }
        return when (loaded) {
            null -> emptyMap<Any, Any>()
            is Map<*, *> -> loaded
            else -> throw UneditableConfigException(CANNOT_EDIT)
        }
    }

    private inner class Editor(private var text: String) {

        private val newline = if (text.contains("\r\n")) "\r\n" else "\n"

        fun add(entry: ProjectEntry): String {
            val root = rootNode() ?: return appendedToEnd(listOf("$ILGAEMI:", "  $PROJECTS:") + item(entry, 4))
            if (root.value.any { (it.keyNode as? ScalarNode)?.value?.startsWith("$ILGAEMI.") == true }) {
                throw UneditableConfigException(CANNOT_EDIT)
            }
            val ilgaemi = root.tuple(ILGAEMI) ?: return appendedToEnd(listOf("$ILGAEMI:", "  $PROJECTS:") + item(entry, 4))
            val section = ilgaemi.valueNode
            if (section.isEmptyValue()) {
                setValueBlock(ilgaemi, listOf("  $PROJECTS:") + item(entry, 4))
                return text
            }
            val settings = section.asBlockMapping()
            val projects = settings.tuple(PROJECTS)
            if (projects == null) {
                val indent = settings.indent()
                insertAfter(settings, listOf(" ".repeat(indent) + "$PROJECTS:") + item(entry, indent + 2))
                return text
            }
            val list = projects.valueNode
            if (list.isEmptyValue()) {
                setValueBlock(projects, item(entry, projects.keyNode.startMark.column + 2))
                return text
            }
            if (list !is SequenceNode || list.flowStyle == DumperOptions.FlowStyle.FLOW) {
                throw UneditableConfigException(CANNOT_EDIT)
            }
            val indent = dashColumn(list.value.first())
            insertAt(afterTrailingComments(lineEnd(contentEnd(list)), indent), item(entry, indent))
            return text
        }

        fun replace(entry: ProjectEntry): String {
            val project = project(entry.name)
            listOf(ROOT to entry.root, VAULT to entry.vault).forEach { (key, wanted) ->
                val current = project(entry.name).tuple(key)?.valueNode as? ScalarNode
                if (current == null || !samePath(current.value, wanted)) setInline(project(entry.name), key, quoted(wanted))
            }
            replaceCommands(entry, project.tuple(VERIFY)?.valueNode)
            return text
        }

        private fun replaceCommands(entry: ProjectEntry, verify: Node?) {
            val changes = listOf(FAST to entry.fast, FULL to entry.full).filter { (key, wanted) ->
                commands((verify as? MappingNode)?.tuple(key)?.valueNode) != wanted
            }
            if (changes.isEmpty()) return
            if (verify is MappingNode && verify.flowStyle != DumperOptions.FlowStyle.FLOW) {
                changes.forEach { (key, wanted) ->
                    val mapping = project(entry.name).tuple(VERIFY)!!.valueNode as MappingNode
                    setInline(mapping, key, flow(wanted))
                }
                return
            }
            val target = project(entry.name)
            val indent = target.indent()
            val values = listOf(FAST to entry.fast, FULL to entry.full)
            val flowKeys = (verify as? MappingNode)?.value?.map { (it.keyNode as ScalarNode).value }.orEmpty()
            val lines = values.filter { (key, wanted) -> wanted.isNotEmpty() || key in flowKeys }
                .map { (key, wanted) -> " ".repeat(indent + 2) + "$key: ${flow(wanted)}" }
            val existing = target.tuple(VERIFY)
            if (existing == null) {
                insertAfter(target, listOf(" ".repeat(indent) + "$VERIFY:") + lines)
            } else {
                setValueBlock(existing, lines)
            }
        }

        private fun commands(node: Node?): List<String> =
            (node as? SequenceNode)?.value?.map { (it as? ScalarNode)?.value ?: throw UneditableConfigException(CANNOT_EDIT) }
                .orEmpty()

        private fun project(name: String): MappingNode {
            val settings = rootNode()?.tuple(ILGAEMI)?.valueNode?.asBlockMapping()
            val list = settings?.tuple(PROJECTS)?.valueNode as? SequenceNode ?: throw UneditableConfigException(CANNOT_EDIT)
            if (list.flowStyle == DumperOptions.FlowStyle.FLOW) throw UneditableConfigException(CANNOT_EDIT)
            return list.value.filterIsInstance<MappingNode>()
                .firstOrNull { (it.tuple(NAME)?.valueNode as? ScalarNode)?.value == name }
                ?.asBlockMapping()
                ?: throw UneditableConfigException(CANNOT_EDIT)
        }

        private fun rootNode(): MappingNode? {
            val documents = try {
                Yaml(strictOptions()).composeAll(StringReader(text)).toList()
            } catch (failure: YAMLException) {
                throw UneditableConfigException("설정 파일을 YAML로 읽을 수 없어요: ${failure.message}")
            }
            if (documents.size > 1) throw UneditableConfigException(CANNOT_EDIT)
            val document = documents.firstOrNull() ?: return null
            if (document.isEmptyValue()) return null
            return document.asBlockMapping()
        }

        private fun item(entry: ProjectEntry, indent: Int): List<String> {
            val dash = " ".repeat(indent)
            val key = " ".repeat(indent + 2)
            return buildList {
                add("$dash- $NAME: ${quoted(entry.name)}")
                add("$key$ROOT: ${quoted(entry.root)}")
                add("$key$VAULT: ${quoted(entry.vault)}")
                if (entry.fast.isEmpty() && entry.full.isEmpty()) return@buildList
                add("$key$VERIFY:")
                if (entry.fast.isNotEmpty()) add("$key  $FAST: ${flow(entry.fast)}")
                if (entry.full.isNotEmpty()) add("$key  $FULL: ${flow(entry.full)}")
            }
        }

        private fun setInline(mapping: MappingNode, key: String, rendered: String) {
            val tuple = mapping.tuple(key)
            if (tuple == null) {
                insertAfter(mapping, listOf(" ".repeat(mapping.indent()) + "$key: $rendered"))
                return
            }
            text = text.substring(0, colonAfter(tuple.keyNode) + 1) + " " + rendered + text.substring(valueEnd(tuple))
        }

        private fun setValueBlock(tuple: NodeTuple, lines: List<String>) {
            val colon = colonAfter(tuple.keyNode)
            val end = valueEnd(tuple)
            val rest = text.substring(end)
            val lineRest = rest.substringBefore('\n').trimEnd('\r')
            val comment = lineRest.takeIf { it.trimStart().startsWith("#") }.orEmpty()
            val after = rest.substring(lineRest.length)
            val block = lines.joinToString(newline)
            text = text.substring(0, colon + 1) + comment + newline + block + after.ifEmpty { newline }
        }

        private fun valueEnd(tuple: NodeTuple): Int =
            if (tuple.valueNode.isBlank()) colonAfter(tuple.keyNode) + 1 else contentEnd(tuple.valueNode)

        private fun insertAfter(node: Node, lines: List<String>) = insertAt(lineEnd(contentEnd(node)), lines)

        private fun insertAt(position: Int, lines: List<String>) {
            val head = text.substring(0, position)
            val separator = if (head.isEmpty() || head.endsWith("\n")) "" else newline
            text = head + separator + lines.joinToString("") { it + newline } + text.substring(position)
        }

        private fun appendedToEnd(lines: List<String>): String {
            insertAt(text.length, lines)
            return text
        }

        private fun contentEnd(node: Node): Int = when {
            node is MappingNode && node.flowStyle != DumperOptions.FlowStyle.FLOW && node.value.isNotEmpty() ->
                node.value.maxOf { valueEnd(it) }
            node is SequenceNode && node.flowStyle != DumperOptions.FlowStyle.FLOW && node.value.isNotEmpty() ->
                node.value.maxOf { contentEnd(it) }
            else -> trimmedBack(charIndex(node.endMark))
        }

        private fun trimmedBack(index: Int): Int {
            var end = index
            while (end > 0 && text[end - 1].isWhitespace()) end--
            return end
        }

        private fun lineEnd(index: Int): Int {
            val found = text.indexOf('\n', index)
            return if (found < 0) text.length else found + 1
        }

        private fun afterTrailingComments(position: Int, dashColumn: Int): Int {
            var end = position
            while (end < text.length) {
                val next = lineEnd(end)
                val line = text.substring(end, next)
                val content = line.trimStart(' ')
                if (!content.startsWith("#") || line.length - content.length <= dashColumn) break
                end = next
            }
            return end
        }

        private fun dashColumn(item: Node): Int {
            var index = charIndex(item.startMark) - 1
            while (index >= 0 && text[index] != '-') index--
            if (index < 0) throw UneditableConfigException(CANNOT_EDIT)
            return index - (text.lastIndexOf('\n', index) + 1)
        }

        private fun colonAfter(key: Node): Int {
            val found = text.indexOf(':', charIndex(key.endMark))
            if (found < 0) throw UneditableConfigException(CANNOT_EDIT)
            return found
        }

        private fun charIndex(mark: Mark): Int = text.offsetByCodePoints(0, mark.index)
    }

    private fun Node.isBlank(): Boolean = this is ScalarNode && tag == Tag.NULL && value.isEmpty()

    private fun Node.isEmptyValue(): Boolean =
        (this is ScalarNode && tag == Tag.NULL) ||
            (this is CollectionNode<*> && flowStyle == DumperOptions.FlowStyle.FLOW && value.isEmpty())

    private fun Node.asBlockMapping(): MappingNode =
        (this as? MappingNode)?.takeIf { it.flowStyle != DumperOptions.FlowStyle.FLOW && it.value.isNotEmpty() }
            ?: throw UneditableConfigException(CANNOT_EDIT)

    private fun MappingNode.tuple(key: String): NodeTuple? = value.firstOrNull { (it.keyNode as? ScalarNode)?.value == key }

    private fun MappingNode.indent(): Int = value.first().keyNode.startMark.column

    private fun flow(values: List<String>): String = values.joinToString(prefix = "[", postfix = "]", separator = ", ", transform = ::quoted)

    private fun quoted(value: String): String = buildString {
        append('"')
        value.forEach { char ->
            when {
                char == '"' -> append("\\\"")
                char == '\\' -> append("\\\\")
                char == '\n' -> append("\\n")
                char == '\t' -> append("\\t")
                char.isISOControl() -> append("\\u%04x".format(char.code))
                else -> append(char)
            }
        }
        append('"')
    }

    private fun strictOptions() = LoaderOptions().apply { isAllowDuplicateKeys = false }

    private companion object {
        const val ILGAEMI = "ilgaemi"
        const val PROJECTS = "projects"
        const val NAME = "name"
        const val ROOT = "root"
        const val VAULT = "vault"
        const val VERIFY = "verify"
        const val FAST = "fast"
        const val FULL = "full"
        const val CANNOT_EDIT = "설정 파일의 모양 때문에 안전하게 고칠 수 없어요"
    }
}
