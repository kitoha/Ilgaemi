package io.github.kitoha.ilgaemi.ingest.internal

import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.ObjectMapper

data class HookPayload(
    val sessionId: String,
    val cwd: String,
    val toolUseId: String?,
    val source: String?,
) {
    companion object {
        fun parse(objectMapper: ObjectMapper, raw: String): HookPayload? {
            val root = try {
                objectMapper.readTree(raw)
            } catch (malformed: JacksonException) {
                return null
            }
            if (root == null || !root.isObject) return null
            return HookPayload(
                sessionId = root.text("session_id") ?: return null,
                cwd = root.text("cwd") ?: return null,
                toolUseId = root.text("tool_use_id"),
                source = root.text("source"),
            )
        }

        private fun JsonNode.text(field: String): String? =
            get(field)?.takeIf(JsonNode::isString)?.stringValue()?.takeIf(String::isNotBlank)
    }
}
