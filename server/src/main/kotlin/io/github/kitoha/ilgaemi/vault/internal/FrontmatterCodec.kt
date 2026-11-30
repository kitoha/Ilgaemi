package io.github.kitoha.ilgaemi.vault.internal

import io.github.kitoha.ilgaemi.vault.TaskDocument
import io.github.kitoha.ilgaemi.vault.TaskId

class InvalidFrontmatterException(reason: String) : RuntimeException(reason)

object FrontmatterCodec {

    private const val FENCE = "---"
    private const val KEY_ID = "id"
    private const val KEY_SCHEMA = "schema"
    private const val KEY_STATE = "state"
    private const val KEY_ROLE = "role"
    private const val KEY_DEPS = "deps"
    private val KEY_LINE = Regex("^([A-Za-z_][A-Za-z0-9_-]*)[ \t]*:(.*)$")
    private val BLOCK_ITEM = Regex("^[ \t]*-[ \t]+(.*)$")
    private val YAML_LOOKALIKE = Regex("^(true|false|yes|no|on|off|null|~|[-+]?\\d+(\\.\\d+)?)$", RegexOption.IGNORE_CASE)
    private const val PLAIN_UNSAFE_START = "-?:,[]{}#&*!|>'\"%@`"

    fun decode(text: String): TaskDocument? {
        val split = split(text) ?: return null
        val values = split.entries
            .filter { it.key != null }
            .distinctBy { it.key }
            .associateBy({ it.key!! }, { it.value() })
        if (!values.containsKey(KEY_ID)) return null
        return toDocument(values, split.body)
    }

    fun encode(document: TaskDocument, template: String? = null): String {
        val split = template?.let(::split) ?: return canonical(document)
        val previous = decode(template)
            ?: throw IllegalArgumentException("템플릿 문서에 업무 frontmatter가 없어요")
        val newline = split.newline
        val entries = split.entries.toMutableList()
        val appended = mutableListOf<String>()

        fun apply(key: String, changed: Boolean, rendered: String?) {
            if (!changed) return
            val index = entries.indexOfFirst { it.key == key }
            when {
                index < 0 && rendered != null -> appended += "$key: $rendered$newline"
                index >= 0 && rendered == null -> entries.removeAt(index)
                index >= 0 -> entries[index] = entries[index].rewritten(key, rendered!!, newline)
            }
        }

        apply(KEY_ID, previous.id != document.id, renderScalar(document.id.value))
        apply(KEY_SCHEMA, previous.schema != document.schema, document.schema.toString())
        apply(KEY_STATE, previous.state != document.state, renderScalar(document.state))
        apply(KEY_ROLE, previous.role != document.role, document.role?.let(::renderScalar))
        apply(KEY_DEPS, previous.deps != document.deps, renderList(document.deps.map { it.value }))

        val closing = if (split.closing == FENCE && document.body.isNotEmpty()) FENCE + newline else split.closing
        return buildString {
            append(split.opening)
            entries.forEach { entry -> entry.lines.forEach(::append) }
            appended.forEach(::append)
            append(closing)
            append(document.body)
        }
    }

    private fun canonical(document: TaskDocument): String = buildString {
        append("$FENCE\n")
        append("$KEY_ID: ${renderScalar(document.id.value)}\n")
        append("$KEY_SCHEMA: ${document.schema}\n")
        append("$KEY_STATE: ${renderScalar(document.state)}\n")
        document.role?.let { append("$KEY_ROLE: ${renderScalar(it)}\n") }
        append("$KEY_DEPS: ${renderList(document.deps.map { it.value })}\n")
        append("$FENCE\n")
        append(document.body)
    }

    private fun toDocument(values: Map<String, Value>, body: String): TaskDocument {
        val rawId = values[KEY_ID].scalar(KEY_ID)
            ?: throw InvalidFrontmatterException("id가 비어 있어요")
        if (!TaskId.isValid(rawId)) {
            throw InvalidFrontmatterException("id '$rawId'가 업무 ID 형식(T와 숫자 두 자리 이상)이 아니에요")
        }
        val state = values[KEY_STATE].scalar(KEY_STATE)?.takeIf { it.isNotBlank() }
            ?: throw InvalidFrontmatterException("state가 없어요")
        val schema = values[KEY_SCHEMA].scalar(KEY_SCHEMA)?.let {
            it.toIntOrNull() ?: throw InvalidFrontmatterException("schema '$it'가 숫자가 아니에요")
        } ?: 1
        val role = values[KEY_ROLE].scalar(KEY_ROLE)?.takeIf { it.isNotEmpty() }
        val deps = when (val raw = values[KEY_DEPS]) {
            null, Value.Empty -> emptyList()
            is Value.Sequence -> raw.items.map { dep ->
                if (!TaskId.isValid(dep)) {
                    throw InvalidFrontmatterException("deps의 '$dep'가 업무 ID 형식이 아니에요")
                }
                TaskId.of(dep)
            }
            is Value.Scalar -> throw InvalidFrontmatterException("deps는 목록이어야 해요: '${raw.text}'")
        }
        return TaskDocument(id = TaskId.of(rawId), state = state, schema = schema, role = role, deps = deps, body = body)
    }

    private fun Value?.scalar(key: String): String? = when (this) {
        null, Value.Empty -> null
        is Value.Scalar -> text
        is Value.Sequence -> throw InvalidFrontmatterException("${key}는 목록이 아니라 값 하나여야 해요")
    }

    private fun split(text: String): Split? {
        val lines = linesWithTerminators(text)
        if (lines.isEmpty() || lines[0].trimEnd('\r', '\n') != FENCE || !lines[0].endsWith("\n")) return null
        val closingIndex = (1 until lines.size).firstOrNull { lines[it].trimEnd('\r', '\n') == FENCE } ?: return null
        val newline = if (lines[0].endsWith("\r\n")) "\r\n" else "\n"
        val inner = lines.subList(1, closingIndex)
        return Split(
            opening = lines[0],
            entries = group(inner),
            closing = lines[closingIndex],
            body = lines.drop(closingIndex + 1).joinToString(""),
            newline = newline,
        )
    }

    private fun linesWithTerminators(text: String): List<String> {
        val lines = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            val end = text.indexOf('\n', start)
            if (end < 0) {
                lines += text.substring(start)
                break
            }
            lines += text.substring(start, end + 1)
            start = end + 1
        }
        return lines
    }

    private fun group(lines: List<String>): List<Entry> {
        val entries = mutableListOf<Entry>()
        for (line in lines) {
            val content = line.trimEnd('\r', '\n')
            val match = KEY_LINE.matchEntire(content)
            when {
                match != null -> entries += Entry(match.groupValues[1], mutableListOf(line))
                entries.isNotEmpty() && entries.last().key != null && continuesEntry(content) ->
                    entries.last().lines += line
                else -> entries += Entry(null, mutableListOf(line))
            }
        }
        return entries
    }

    private fun continuesEntry(content: String): Boolean =
        content.isEmpty() || content[0] == ' ' || content[0] == '\t' || content.startsWith("- ") || content == "-"

    private class Split(
        val opening: String,
        val entries: List<Entry>,
        val closing: String,
        val body: String,
        val newline: String,
    )

    private class Entry(val key: String?, val lines: MutableList<String>) {

        private val firstContent: String
            get() = lines.first().trimEnd('\r', '\n')

        private val inline: ValueAndComment
            get() = splitComment(KEY_LINE.matchEntire(firstContent)!!.groupValues[2])

        fun value(): Value {
            val inlineText = inline.value
            if (inlineText.isEmpty()) {
                val items = lines.drop(1).mapNotNull { line ->
                    BLOCK_ITEM.matchEntire(line.trimEnd('\r', '\n'))?.let { unquote(splitComment(it.groupValues[1]).value) }
                }
                return if (items.isEmpty()) Value.Empty else Value.Sequence(items)
            }
            if (inlineText.startsWith("[") && inlineText.endsWith("]")) {
                val items = splitFlow(inlineText.substring(1, inlineText.length - 1)).map(::unquote).filter { it.isNotEmpty() }
                return Value.Sequence(items)
            }
            return Value.Scalar(unquote(inlineText))
        }

        fun rewritten(key: String, rendered: String, newline: String): Entry {
            val terminator = when {
                lines.first().endsWith("\r\n") -> "\r\n"
                lines.first().endsWith("\n") -> "\n"
                else -> newline
            }
            val comment = if (lines.size == 1) inline.comment else ""
            return Entry(key, mutableListOf("$key: $rendered$comment$terminator"))
        }
    }

    private sealed interface Value {
        data object Empty : Value
        data class Scalar(val text: String) : Value
        data class Sequence(val items: List<String>) : Value
    }

    private data class ValueAndComment(val value: String, val comment: String)

    private fun splitComment(raw: String): ValueAndComment {
        var quote: Char? = null
        var index = 0
        while (index < raw.length) {
            val char = raw[index]
            when {
                quote == '"' && char == '\\' -> index++
                quote != null && char == quote -> quote = null
                quote == null && (char == '"' || char == '\'') -> quote = char
                quote == null && char == '#' && (index == 0 || raw[index - 1].isWhitespace()) -> {
                    val valueEnd = raw.substring(0, index).trimEnd().length
                    return ValueAndComment(raw.substring(0, valueEnd).trim(), raw.substring(valueEnd))
                }
            }
            index++
        }
        return ValueAndComment(raw.trim(), "")
    }

    private fun splitFlow(raw: String): List<String> {
        val items = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        var index = 0
        while (index < raw.length) {
            val char = raw[index]
            when {
                quote == '"' && char == '\\' && index + 1 < raw.length -> {
                    current.append(char).append(raw[index + 1])
                    index++
                }
                quote != null && char == quote -> {
                    current.append(char)
                    quote = null
                }
                quote == null && (char == '"' || char == '\'') -> {
                    current.append(char)
                    quote = char
                }
                quote == null && char == ',' -> items += current.toString().trim().also { current.clear() }
                else -> current.append(char)
            }
            index++
        }
        items += current.toString().trim()
        return items
    }

    private fun unquote(raw: String): String {
        val text = raw.trim()
        if (text.length >= 2 && text.startsWith("'") && text.endsWith("'")) {
            return text.substring(1, text.length - 1).replace("''", "'")
        }
        if (text.length >= 2 && text.startsWith("\"") && text.endsWith("\"")) {
            val inner = text.substring(1, text.length - 1)
            return buildString {
                var index = 0
                while (index < inner.length) {
                    val char = inner[index]
                    if (char == '\\' && index + 1 < inner.length) {
                        when (val escaped = inner[index + 1]) {
                            'n' -> append('\n')
                            'r' -> append('\r')
                            't' -> append('\t')
                            else -> append(escaped)
                        }
                        index += 2
                    } else {
                        append(char)
                        index++
                    }
                }
            }
        }
        return text
    }

    private fun renderList(items: List<String>): String =
        items.joinToString(prefix = "[", postfix = "]", separator = ", ") { renderScalar(it, inList = true) }

    private fun renderScalar(value: String, inList: Boolean = false): String {
        val plain = value.isNotEmpty() &&
            value == value.trim() &&
            value[0] !in PLAIN_UNSAFE_START &&
            !value.endsWith(":") &&
            !value.contains(": ") &&
            !value.contains(" #") &&
            value.none { it == '\n' || it == '\r' || it == '\t' } &&
            !(inList && value.any { it == ',' || it == '[' || it == ']' }) &&
            !YAML_LOOKALIKE.matches(value)
        if (plain) return value
        val escaped = value
            .replace("\\", "\\\\")
            .replace("\"", "\\\"")
            .replace("\n", "\\n")
            .replace("\r", "\\r")
            .replace("\t", "\\t")
        return "\"$escaped\""
    }
}
