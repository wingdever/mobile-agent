package com.wing.mobileagent.core

import com.wing.mobileagent.data.CallEntity
import com.wing.mobileagent.model.ToolCall
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Chat messages in the OpenAI-style shape the model is sent. */
object ModelMessages {
    fun user(text: String): JsonObject = buildJsonObject {
        put("role", "user")
        put("content", text)
    }

    fun system(text: String): JsonObject = buildJsonObject {
        put("role", "system")
        put("content", text)
    }

    fun assistant(text: String, calls: List<ToolCall>): JsonObject = buildJsonObject {
        put("role", "assistant")
        put("content", text)
        if (calls.isNotEmpty()) put("tool_calls", toolCalls(calls))
    }

    fun tool(callId: String, content: String): JsonObject = buildJsonObject {
        put("role", "tool")
        put("tool_call_id", callId)
        put("content", content)
    }

    fun toolCalls(calls: List<ToolCall>): JsonArray = buildJsonArray {
        calls.forEach { add(toolCall(it.id, it.name, it.arguments)) }
    }

    fun storedToolCalls(calls: List<CallEntity>): JsonArray = buildJsonArray {
        calls.forEach { add(toolCall(it.callId.orEmpty(), it.name, it.arguments)) }
    }

    private fun toolCall(id: String, name: String, arguments: String) = buildJsonObject {
        put("id", id)
        put("type", "function")
        put("function", buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        })
    }
}
