package com.wing.mobileagent.core

import com.wing.mobileagent.data.AgentDao
import com.wing.mobileagent.data.MessageEntity
import com.wing.mobileagent.data.SessionEntity
import com.wing.mobileagent.data.StepEntity
import com.wing.mobileagent.data.TurnEntity
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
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
            ?.toMutableList()
            ?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("messages 不能为空")

        val sessionId = params.long("sessionId") ?: createSession(incoming)
        val now = System.currentTimeMillis()
        val turnId = dao.insertTurn(
            TurnEntity(sessionId = sessionId, status = "running", startedAt = now),
        )
        val stepId = dao.insertStep(StepEntity(turnId = turnId, seq = 0, startedAt = now))

        incoming.filter { it.string("role") == "user" }.forEach { message ->
            dao.insertMessage(
                MessageEntity(
                    stepId = stepId,
                    role = "user",
                    content = message.string("content").orEmpty(),
                    createdAt = now,
                ),
            )
        }

        val target = providers.resolve(params.string("provider"), params.string("model"))
        var reply = llm.streamChat(target, incoming, tools.specs()) { chunk -> emitDelta(emit, chunk) }

        if (reply.toolCalls.isNotEmpty()) {
            incoming.add(buildJsonObject {
                put("role", "assistant")
                put("content", reply.text)
                put("tool_calls", buildJsonArray {
                    reply.toolCalls.forEach { call ->
                        add(buildJsonObject {
                            put("id", call.id)
                            put("type", "function")
                            put("function", buildJsonObject {
                                put("name", call.name)
                                put("arguments", call.arguments)
                            })
                        })
                    }
                })
            })
            reply.toolCalls.forEach { call ->
                val result = tools.execute(call, emit)
                incoming.add(buildJsonObject {
                    put("role", "tool")
                    put("tool_call_id", call.id)
                    put("content", result)
                })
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
            val followUp = llm.streamChat(target, incoming, emptyList()) { chunk -> emitDelta(emit, chunk) }
            reply = reply.copy(text = reply.text + followUp.text)
        }

        val messageId = dao.insertMessage(
            MessageEntity(
                stepId = stepId,
                role = "assistant",
                content = reply.text,
                createdAt = System.currentTimeMillis(),
            ),
        )
        dao.finishStep(stepId, "done", System.currentTimeMillis())
        dao.finishTurn(turnId, "done", System.currentTimeMillis())
        dao.getSession(sessionId)?.copy(updatedAt = System.currentTimeMillis())?.let { dao.updateSession(it) }

        return buildJsonObject {
            put("sessionId", sessionId)
            put("stepId", stepId)
            put("messageId", messageId)
            put("text", reply.text)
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

    private suspend fun createSession(messages: List<JsonObject>): Long {
        val title = messages.firstOrNull { it.string("role") == "user" }
            ?.string("content").orEmpty().take(40).ifEmpty { "新会话" }
        val now = System.currentTimeMillis()
        return dao.insertSession(SessionEntity(title = title, model = null, createdAt = now, updatedAt = now))
    }

    private fun emitDelta(emit: (RpcEvent) -> Unit, chunk: String) {
        emit(RpcEvent("token", buildJsonObject { put("delta", chunk) }))
    }
}
