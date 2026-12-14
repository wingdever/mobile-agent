package com.wing.mobileagent.core

import com.wing.mobileagent.data.AgentDao
import com.wing.mobileagent.data.CallEntity
import com.wing.mobileagent.data.MessageEntity
import com.wing.mobileagent.data.SessionEntity
import com.wing.mobileagent.data.StepEntity
import com.wing.mobileagent.data.TurnEntity
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.tools.ToolRegistry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AgentCore(
    private val dao: AgentDao,
    private val providers: ProviderRegistry,
    private val llm: LlmClient,
    private val tools: ToolRegistry,
) {
    suspend fun chat(params: JsonObject, emit: (RpcEvent) -> Unit): JsonObject {
        val incoming = (params["messages"] as? JsonArray)
            ?.mapNotNull { it as? JsonObject }
            ?: throw IllegalArgumentException("messages 不能为空")
        val opening = incoming.lastOrNull()
            ?.takeIf { it.string("role") == "user" }
            ?: throw IllegalArgumentException("最后一条消息必须是 user")
        val text = opening.string("content").orEmpty()

        val now = System.currentTimeMillis()
        val sessionId = params.long("sessionId") ?: createSession(text, now)
        val turnId = dao.insertTurn(TurnEntity(sessionId = sessionId, status = "running", startedAt = now))

        // 历史从本地 surface 回放；调用方只提供本轮输入。
        val requestMessages = surface(sessionId).toMutableList()
        requestMessages.add(userMessage(text))

        var stepId = dao.insertStep(StepEntity(turnId = turnId, seq = 0, startedAt = now))
        dao.insertMessage(MessageEntity(stepId = stepId, role = "user", content = text, createdAt = now))

        val target = providers.resolve(params.string("provider"), params.string("model"))
        val effort = params.string("effort")
        val specs = tools.specs()
        fun onReasoning(chunk: String) {
            emit(RpcEvent("reasoning", buildJsonObject { put("delta", chunk) }))
        }

        var reply = llm.streamChat(target, requestMessages, specs, effort = effort, onReasoning = ::onReasoning) { chunk -> emitDelta(emit, chunk) }
        var stepSeq = 0

        while (reply.toolCalls.isNotEmpty()) {
            persistAssistant(stepId, reply.text, reply.toolCalls, reply.reasoning, now)
            requestMessages.add(assistantMessage(reply.text, reply.toolCalls))
            reply.toolCalls.forEach { call ->
                val result = tools.execute(call, emit)
                requestMessages.add(toolMessage(call.id, result))
                dao.insertMessage(
                    MessageEntity(
                        stepId = stepId,
                        role = "tool",
                        content = result,
                        toolCallId = call.id,
                        createdAt = System.currentTimeMillis(),
                    ),
                )
            }
            stepSeq += 1
            stepId = dao.insertStep(
                StepEntity(turnId = turnId, seq = stepSeq, startedAt = System.currentTimeMillis()),
            )
            reply = llm.streamChat(target, requestMessages, emptyList(), effort = effort, onReasoning = ::onReasoning) { chunk -> emitDelta(emit, chunk) }
        }

        dao.insertMessage(
            MessageEntity(
                stepId = stepId,
                role = "assistant",
                content = reply.text,
                thought = reply.reasoning,
                createdAt = System.currentTimeMillis(),
            ),
        )
        val endedAt = System.currentTimeMillis()
        dao.finishSteps(turnId, "done", endedAt)
        dao.finishTurn(turnId, "done", endedAt)
        dao.getSession(sessionId)?.copy(updatedAt = endedAt)?.let { dao.updateSession(it) }

        return buildJsonObject {
            put("role", "assistant")
            put("content", reply.text)
        }
    }

    suspend fun listSessions(): JsonObject {
        val items = buildJsonArray {
            dao.listSessions().forEach { session ->
                add(buildJsonObject {
                    put("sessionId", session.id)
                    put("title", session.title)
                    put("model", session.model.orEmpty())
                    put("updatedAt", session.updatedAt)
                    put("stepIds", buildJsonArray {
                        dao.listStepIdsBySession(session.id).forEach { add(it) }
                    })
                })
            }
        }
        return buildJsonObject { put("sessions", items) }
    }

    suspend fun listMessages(stepId: Long): JsonObject {
        val items = buildJsonArray {
            dao.listMessagesByStep(stepId).forEach { message ->
                add(buildJsonObject {
                    put("id", message.id)
                    put("role", message.role)
                    put("content", message.content)
                    put("toolCallId", message.toolCallId.orEmpty())
                    put("thought", message.thought.orEmpty())
                })
            }
        }
        return buildJsonObject {
            put("stepId", stepId)
            put("messages", items)
        }
    }

    fun modelCapabilities(providerName: String?, modelName: String): JsonObject {
        val candidates = providers.list()
        val providerConfig = if (!providerName.isNullOrBlank()) {
            candidates.firstOrNull { it.name == providerName }
        } else {
            candidates.firstOrNull { p -> p.models.any { m -> m.name == modelName } }
        } ?: throw IllegalArgumentException("未知 provider 或模型: $modelName")
        val model = providerConfig.models.firstOrNull { it.name == modelName }
            ?: throw IllegalArgumentException("未知模型: $modelName")
        return buildJsonObject {
            put("model", model.name)
            put("contextWindow", model.context_window)
            put("fee", model.fee)
        }
    }

    // 本地 surface：按 step / message 自增 id 顺序回放，assistant 调用从 calls 表还原。
    private suspend fun surface(sessionId: Long): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        for (stepId in dao.listStepIdsBySession(sessionId)) {
            for (message in dao.listMessagesByStep(stepId)) {
                val calls = if (message.role == "assistant") dao.listCallsByReply(message.id) else emptyList()
                result.add(buildJsonObject {
                    put("role", message.role)
                    put("content", message.content)
                    if (calls.isNotEmpty()) put("tool_calls", storedToolCalls(calls))
                    if (message.toolCallId != null) put("tool_call_id", message.toolCallId)
                })
            }
        }
        return result
    }

    private suspend fun persistAssistant(stepId: Long, text: String, calls: List<ToolCall>, thought: String, createdAt: Long) {
        val messageId = dao.insertMessage(
            MessageEntity(stepId = stepId, role = "assistant", content = text, thought = thought, createdAt = createdAt),
        )
        calls.forEachIndexed { seq, call ->
            dao.insertCall(
                CallEntity(replyId = messageId, seq = seq, callId = call.id, name = call.name, arguments = call.arguments),
            )
        }
    }

    private fun assistantMessage(text: String, calls: List<ToolCall>): JsonObject = buildJsonObject {
        put("role", "assistant")
        put("content", text)
        if (calls.isNotEmpty()) put("tool_calls", modelToolCalls(calls))
    }

    private fun modelToolCalls(calls: List<ToolCall>): JsonArray = buildJsonArray {
        calls.forEach { call ->
            add(buildJsonObject {
                put("id", call.id)
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", call.name)
                    put("arguments", call.arguments)
                })
            })
        }
    }

    private fun storedToolCalls(calls: List<CallEntity>): JsonArray = buildJsonArray {
        calls.forEach { call ->
            add(buildJsonObject {
                put("id", call.callId.orEmpty())
                put("type", "function")
                put("function", buildJsonObject {
                    put("name", call.name)
                    put("arguments", call.arguments)
                })
            })
        }
    }

    private fun toolMessage(callId: String, content: String): JsonObject = buildJsonObject {
        put("role", "tool")
        put("tool_call_id", callId)
        put("content", content)
    }

    private fun userMessage(text: String): JsonObject = buildJsonObject {
        put("role", "user")
        put("content", text)
    }

    private suspend fun createSession(text: String, now: Long): Long {
        val title = text.take(40).ifEmpty { "新会话" }
        return dao.insertSession(SessionEntity(title = title, model = null, createdAt = now, updatedAt = now))
    }

    private fun emitDelta(emit: (RpcEvent) -> Unit, chunk: String) {
        emit(RpcEvent("token", buildJsonObject { put("delta", chunk) }))
    }
}
