package com.wing.mobileagent.model

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import java.io.IOException
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

data class ToolCall(val id: String, val name: String, val arguments: String)
data class AssistantReply(
    val text: String,
    val toolCalls: List<ToolCall>,
    val reasoning: String = "",
    /** What the provider reported for this call; null when it reported nothing. */
    val usage: Usage? = null,
    /** From the first reasoning chunk to the first answer or tool-call chunk; null without reasoning. */
    val thinkMs: Long? = null,
)

/** Token counts of one model call. Optional parts are null when not reported. */
data class Usage(
    val input: Int,
    val output: Int,
    val reasoning: Int? = null,
    val cached: Int? = null,
) {
    companion object {
        /**
         * OpenAI-style `usage` (prompt/completion tokens with *_details), the
         * DeepSeek cache-hit field, or Anthropic-style input/output tokens.
         */
        fun parse(usage: JsonObject?): Usage? {
            usage ?: return null
            fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.content?.toIntOrNull()
            val input = usage.int("prompt_tokens") ?: usage.int("input_tokens") ?: return null
            val output = usage.int("completion_tokens") ?: usage.int("output_tokens") ?: 0
            val reasoning = (usage["completion_tokens_details"] as? JsonObject)?.int("reasoning_tokens")
            val cached = (usage["prompt_tokens_details"] as? JsonObject)?.int("cached_tokens")
                ?: usage.int("prompt_cache_hit_tokens")
                ?: usage.int("cache_read_input_tokens")
            return Usage(input, output, reasoning, cached)
        }
    }
}

private class PendingCall {
    var id: String = ""
    var name: String = ""
    var arguments: StringBuilder = StringBuilder()
}

class LlmClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val json = JsonCodec.json

    suspend fun streamChat(
        target: ModelTarget,
        messages: List<JsonObject>,
        tools: List<JsonObject>,
        effort: String? = null,
        onReasoning: (String) -> Unit = {},
        onDelta: (String) -> Unit,
    ): AssistantReply {
        return try {
            streamOnce(target, messages, tools, effort, withUsage = true, onReasoning, onDelta)
        } catch (e: StreamOptionsRejected) {
            // A provider that rejects stream_options still chats; it just reports no usage.
            streamOnce(target, messages, tools, effort, withUsage = false, onReasoning, onDelta)
        }
    }

    private class StreamOptionsRejected : Exception()

    private suspend fun streamOnce(
        target: ModelTarget,
        messages: List<JsonObject>,
        tools: List<JsonObject>,
        effort: String?,
        withUsage: Boolean,
        onReasoning: (String) -> Unit,
        onDelta: (String) -> Unit,
    ): AssistantReply {
        val messageArray = buildJsonArray { messages.forEach { add(it) } }
        val toolArray = buildJsonArray { tools.forEach { add(it) } }
        val body = buildJsonObject {
            put("model", target.model)
            put("messages", messageArray)
            put("stream", true)
            // Most OpenAI-compatible APIs only send usage in streaming mode when asked.
            if (withUsage) put("stream_options", buildJsonObject { put("include_usage", true) })
            if (tools.isNotEmpty()) put("tools", toolArray)
            if (!effort.isNullOrBlank()) {
                val rp = target.reasoningParam
                if (effort == "none" || effort == "off") {
                    if (rp == "thinking") {
                        put("thinking", buildJsonObject { put("type", "disabled") })
                    } else if (rp != "none") {
                        put("reasoning_effort", "none")
                    }
                } else if (rp != "none") {
                    put("reasoning_effort", effort)
                }
            }
        }

        val request = Request.Builder()
            .url("${target.baseUrl}/chat/completions")
            .header("Authorization", "Bearer ${target.apiKey}")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val text = StringBuilder()
        val reasoning = StringBuilder()
        val calls = LinkedHashMap<Int, PendingCall>()
        var usage: Usage? = null
        var thinkStart = 0L
        var thinkEnd = 0L
        fun answerStarted() {
            if (thinkStart != 0L && thinkEnd == 0L) thinkEnd = System.currentTimeMillis()
        }

        val call = client.newCall(request)
        withContext(Dispatchers.IO) {
            // A blocking socket read ignores coroutine cancellation: cancelling the
            // OkHttp call is what makes a stop take effect mid-stream.
            val watcher = launch(start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { call.cancel() }
            }
            try {
                readStream(call, withUsage, text, reasoning, calls, onReasoning, onDelta,
                    onUsage = { usage = it }, onThinkStart = { if (thinkStart == 0L) thinkStart = System.currentTimeMillis() },
                    onAnswer = ::answerStarted)
            } catch (e: IOException) {
                ensureActive() // a cancelled call surfaces as IOException("Canceled")
                throw e
            } finally {
                watcher.cancel()
            }
        }
        val finalText = text.toString().let { if (it.trim() == "null" || it.trim() == "undefined") "" else it }
        return AssistantReply(
            text = finalText,
            toolCalls = calls.values.map { ToolCall(it.id, it.name, it.arguments.toString()) }
                .filter { it.name.isNotBlank() && it.name != "null" && it.name != "undefined" },
            reasoning = reasoning.toString(),
            usage = usage,
            thinkMs = if (thinkStart == 0L) null else (if (thinkEnd != 0L) thinkEnd else System.currentTimeMillis()) - thinkStart,
        )
    }

    private fun readStream(
        call: Call,
        withUsage: Boolean,
        text: StringBuilder,
        reasoning: StringBuilder,
        calls: LinkedHashMap<Int, PendingCall>,
        onReasoning: (String) -> Unit,
        onDelta: (String) -> Unit,
        onUsage: (Usage) -> Unit,
        onThinkStart: () -> Unit,
        onAnswer: () -> Unit,
    ) {
        call.execute().use { response ->
            if (!response.isSuccessful) {
                val detail = response.body?.string().orEmpty().take(500)
                if (withUsage && response.code in 400..422 && detail.contains("stream_options")) {
                    throw StreamOptionsRejected()
                }
                throw IllegalStateException(tr("模型请求失败 ${response.code}: $detail", "Model request failed ${response.code}: $detail"))
            }
            val source = response.body?.source() ?: throw IllegalStateException(tr("模型响应为空", "Empty model response"))
            while (true) {
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val data = line.removePrefix("data:").trim()
                if (data.isEmpty() || data == "[DONE]") break
                val event = json.parseToJsonElement(data) as? JsonObject ?: continue
                // Usage comes on the last chunk (often with empty choices); keep the latest.
                Usage.parse(event["usage"] as? JsonObject)?.let(onUsage)
                val choices = event["choices"] as? JsonArray ?: continue
                val delta = (choices.firstOrNull() as? JsonObject)?.get("delta") as? JsonObject ?: continue
                delta.string("reasoning_content")?.let { chunk ->
                    val trimmed = chunk.trim()
                    if (trimmed == "null" || trimmed == "undefined") return@let
                    if (chunk.isEmpty()) return@let
                    onThinkStart()
                    reasoning.append(chunk)
                    onReasoning(chunk)
                }
                delta.string("content")?.let { chunk ->
                    // 部分模型在工具调用轮次会把 content 置为字符串字面 "null"/"undefined"，
                    // 逐 chunk 过滤（与 reasoning_content 一致），避免渲染出成串 "null"。
                    val trimmed = chunk.trim()
                    if (trimmed == "null" || trimmed == "undefined") return@let
                    if (chunk.isEmpty()) return@let
                    onAnswer()
                    text.append(chunk)
                    onDelta(chunk)
                }
                val toolDeltas = delta["tool_calls"] as? JsonArray ?: continue
                onAnswer()
                for (element in toolDeltas) {
                    val item = element as? JsonObject ?: continue
                    val index = item.string("index")?.toIntOrNull() ?: 0
                    val pending = calls.getOrPut(index) { PendingCall() }
                    item.string("id")?.let { pending.id = it }
                    val function = item["function"] as? JsonObject ?: continue
                    function.string("name")?.let { pending.name += it }
                    function.string("arguments")?.let { pending.arguments.append(it) }
                }
            }
        }
    }
}

private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.content
