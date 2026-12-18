package com.wing.mobileagent.core

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ModelTarget
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One non-streaming-style request whose answer must be a single JSON object.
 * No tools, no reasoning. Returns null when the reply holds no parsable object,
 * so callers decide their own fallback.
 */
suspend fun LlmClient.askJson(target: ModelTarget, system: String, user: String): JsonObject? {
    val messages = listOf(
        buildJsonObject { put("role", "system"); put("content", system) },
        buildJsonObject { put("role", "user"); put("content", user) },
    )
    val reply = streamChat(target, messages, emptyList(), effort = "none") { }
    return extractJsonObject(reply.text)
}

/** The first balanced {...} in text (models often wrap JSON in prose or fences). */
fun extractJsonObject(text: String): JsonObject? {
    var start = text.indexOf('{')
    while (start >= 0) {
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until text.length) {
            val c = text[i]
            if (inString) {
                if (escaped) escaped = false
                else if (c == '\\') escaped = true
                else if (c == '"') inString = false
                continue
            }
            when (c) {
                '"' -> inString = true
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        val parsed = runCatching { JsonCodec.json.parseToJsonElement(text.substring(start, i + 1)) }
                            .getOrNull() as? JsonObject
                        if (parsed != null) return parsed
                        break
                    }
                }
            }
        }
        start = text.indexOf('{', start + 1)
    }
    return null
}
