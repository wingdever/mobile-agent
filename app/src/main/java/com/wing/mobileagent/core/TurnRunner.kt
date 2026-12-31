package com.wing.mobileagent.core

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.SessionEntity
import com.wing.mobileagent.model.AssistantReply
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.tools.ToolCatalog
import com.wing.mobileagent.tools.ToolCatalog.Companion.toolName
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * One turn of a conversation: call the model, run the tools it asks for,
 * feed the results back, until it answers or [MAX_TOOL_STEPS] is reached.
 * Streams events as it goes and stores every step; a stop (cancellation)
 * keeps what was said and closes the turn as stopped.
 */
class TurnRunner(
    private val store: ConversationStore,
    private val prompts: PromptBuilder,
    private val providers: ProviderRegistry,
    private val llm: LlmClient,
    private val tools: ToolCatalog,
    private val deviceStorage: DeviceStorage,
) {
    suspend fun run(
        params: JsonObject,
        sessionId: Long,
        session: SessionEntity?,
        profile: AgentProfile,
        text: String,
        now: Long,
        emit: (RpcEvent) -> Unit,
        routeId: Long? = null,
        resumeTail: Boolean = false,
    ): JsonObject {
        val binding = if (profile.usesFiles()) store.binding(session) else null

        // 会话绑定的目录已从设备目录移除：保留历史，提示重新绑定，不调用模型。
        if (binding != null && !binding.valid) {
            return reply(tr("该会话绑定的设备目录已移除。请在设备目录中重新选择目录后再继续。", "The device folder this chat is bound to was removed. Choose the folder again under Device folders, then continue."))
        }
        // 设备目录访问需要「所有文件访问权限」。未授予时 File API 只能看到目录名、看不到文件，
        // 工具会返回被裁剪的结果。与 UI 的「用到才提示」一致：这里直接拦截并引导授权，不调用模型。
        if (binding != null && !deviceStorage.isAuthorized()) {
            return reply(tr("访问设备目录文件需要「所有文件访问权限」。请到「设置 › 文件 › 设备目录」页面，按引导点「去开启」授予该权限后再使用。", "Device folders need the \"All files access\" permission. Go to Settings › Files › Device folders and tap \"Turn on\" to grant it, then try again."))
        }

        val group = store.startGroup(sessionId)
        if (!resumeTail) {
            // 系统提示词首轮由 profile 组装并随会话持久化（取第一条），UI 回放能读到；
            // 模型请求也从 surface 回放它。绑定目录时追加工作目录说明。
            if (store.systemPrompt(sessionId) == null) {
                val pageContext = params.string("pageContext")?.trim()?.take(2000)
                val prompt = prompts.sessionPrompt(profile, binding?.name, pageContext)
                if (prompt.isNotEmpty()) store.append(sessionId, group, "system", prompt, now)
            }
            // 实时下发系统提示词，供本回合的会话渲染显示（默认折叠）。
            store.systemPrompt(sessionId)?.let { prompt ->
                emit(RpcEvent("system-prompt", buildJsonObject { put("content", prompt) }))
            }
            val first = store.append(sessionId, group, "user", text, now)
            routeId?.let { store.linkRoute(it, first.stepId!!) }
        }

        // 历史从本地消息链回放；调用方只提供本轮输入（重生成时尾巴已是用户输入）。
        val requestMessages = store.surface(sessionId).toMutableList()

        // 本轮参数优先，缺省取 profile 的默认模型与 effort。
        val target = providers.resolve(
            params.string("provider") ?: profile.model.provider.ifBlank { null },
            params.string("model") ?: profile.model.name.ifBlank { null },
        )
        val effort = params.string("effort") ?: profile.model.effort.ifBlank { null }
        // 智能搜索 on: this turn may search the web, whatever the agent.
        val withWeb = params.string("search") == "true"
        val withMemory = prompts.withMemory()
        val specs = tools.specs(profile, binding?.root, withWeb, withMemory)
        prompts.addTurnBlocks(requestMessages, withMemory, withWeb)
        val offered = specs.mapNotNull { it.toolName() }.toSet()
        // What the current model call has streamed, and tool calls still owed a
        // result: what a stop must save so the history stays well-formed.
        val partialText = StringBuilder()
        val partialThought = StringBuilder()
        val owedCalls = mutableListOf<String>()
        fun onReasoning(chunk: String) {
            partialThought.append(chunk)
            emit(RpcEvent("reasoning", buildJsonObject { put("delta", chunk) }))
        }
        fun onToken(chunk: String) {
            partialText.append(chunk)
            emit(RpcEvent("token", buildJsonObject { put("delta", chunk) }))
        }

        try {
            // step 生命周期事件：前端据此把同一 turn 内每步渲染成独立节点。
            emit(RpcEvent("step-start", buildJsonObject { put("seq", group.stepSeq) }))
            var reply = llm.streamChat(target, requestMessages, specs, effort = effort, onReasoning = ::onReasoning, onDelta = ::onToken)
            var toolsUsed = 0

            emitStats(emit, group.stepSeq, reply)
            while (reply.toolCalls.isNotEmpty() && group.stepSeq < MAX_TOOL_STEPS) {
                store.append(sessionId, group, "assistant", reply.text, now, thought = reply.reasoning, reply = reply)
                partialText.setLength(0)
                partialThought.setLength(0)
                owedCalls.addAll(reply.toolCalls.map { it.id })
                requestMessages.add(ModelMessages.assistant(reply.text, reply.toolCalls))
                // 一次性下发本步全部工具调用：前端先把它们都渲染为 wait。
                emit(RpcEvent("tool_calls", buildJsonObject {
                    put("calls", ModelMessages.toolCalls(reply.toolCalls))
                }))
                reply.toolCalls.forEach { call ->
                    // on：标记该工具开始执行，其余仍保持 wait。
                    emit(RpcEvent("tool_call", buildJsonObject {
                        put("id", call.id)
                        put("name", call.name)
                        // Parsed, as agent sends it; a string when it is not JSON.
                        put("arguments", runCatching { Json.parseToJsonElement(call.arguments) }.getOrElse { JsonPrimitive(call.arguments) })
                    }))
                    toolsUsed += 1
                    val result = tools.execute(call, offered, binding?.root, emit)
                    // over：标记该工具执行完成，附带结果。
                    emit(RpcEvent("tool_result", buildJsonObject {
                        put("id", call.id)
                        put("name", call.name)
                        put("content", result)
                    }))
                    requestMessages.add(ModelMessages.tool(call.id, result))
                    store.append(sessionId, group, "tool", result, System.currentTimeMillis(), toolCallId = call.id)
                    owedCalls.remove(call.id)
                }
                // 本步的工具调用与结果已全部产出，标记该步完成。
                emit(RpcEvent("step-done", buildJsonObject { put("seq", group.stepSeq) }))
                store.nextGroup(group)
                emit(RpcEvent("step-start", buildJsonObject { put("seq", group.stepSeq) }))
                // 后续轮次仍传工具规格：模型可能继续发起工具调用（agent 每步都带 toolDefs）。
                reply = llm.streamChat(target, requestMessages, specs, effort = effort, onReasoning = ::onReasoning, onDelta = ::onToken)
                emitStats(emit, group.stepSeq, reply)
            }

            store.append(sessionId, group, "assistant", reply.text, System.currentTimeMillis(), thought = reply.reasoning, reply = reply, withCalls = false)
            partialText.setLength(0) // saved: a late stop must not save it twice
            partialThought.setLength(0)
            emit(RpcEvent("step-done", buildJsonObject { put("seq", group.stepSeq) }))
            val reason = if (reply.toolCalls.isNotEmpty()) "max-steps" else "no-tool-calls"
            emit(turnEnd("succeeded", reason, group.stepSeq + 1, toolsUsed, now))
            return reply(reply.text)
        } catch (e: CancellationException) {
            // Stopped by the user (chat.stop) or the app going away: keep what was
            // said and give owed calls a stand-in result.
            withContext(NonCancellable) {
                store.saveStopped(sessionId, group, partialText.toString(), partialThought.toString(), owedCalls)
            }
            emit(turnEnd("succeeded", "interrupted", null, null, now))
            return buildJsonObject {
                put("role", "assistant")
                put("content", partialText.toString())
                put("stopped", true)
            }
        }
    }

    /**
     * One UI command: the operator profile drives this app's screen through
     * its tools. Nothing is stored; each action is reported as a `ui-step`.
     */
    suspend fun command(profile: AgentProfile, text: String, emit: (RpcEvent) -> Unit): JsonObject {
        val target = providers.resolve(
            profile.model.provider.ifBlank { null },
            profile.model.name.ifBlank { null },
        )
        val effort = profile.model.effort.ifBlank { null }
        val specs = tools.specs(profile, null)
        val offered = specs.mapNotNull { it.toolName() }.toSet()
        val messages = mutableListOf(ModelMessages.system(profile.systemPrompt()), ModelMessages.user(text))
        var reply = llm.streamChat(target, messages, specs, effort = effort) { }
        var steps = 0
        while (reply.toolCalls.isNotEmpty() && steps < MAX_COMMAND_STEPS) {
            messages.add(ModelMessages.assistant(reply.text, reply.toolCalls))
            for (call in reply.toolCalls) {
                emit(RpcEvent("ui-step", buildJsonObject {
                    put("name", call.name)
                    put("arguments", call.arguments)
                }))
                messages.add(ModelMessages.tool(call.id, tools.execute(call, offered, null, emit)))
            }
            steps += 1
            reply = llm.streamChat(target, messages, specs, effort = effort) { }
        }
        return buildJsonObject {
            put("role", "assistant")
            put("content", reply.text.ifBlank { if (steps >= MAX_COMMAND_STEPS) tr("步骤过多，已停止", "Too many steps; stopped") else tr("已完成", "Done") })
            put("steps", steps)
        }
    }

    /** The turn-end event in agent's shape (agent-specs docs/v1/rpc/events.md). */
    private fun turnEnd(status: String, reason: String, steps: Int?, tools: Int?, startedAt: Long) =
        RpcEvent("turn-end", buildJsonObject {
            put("status", status)
            put("reason", reason)
            steps?.let { put("steps", it) }
            tools?.let { put("tools", it) }
            put("durationMs", System.currentTimeMillis() - startedAt)
        })

    // One model call's thinking time and token usage, for the live step.
    private fun emitStats(emit: (RpcEvent) -> Unit, seq: Int, reply: AssistantReply) {
        if (reply.usage == null && reply.thinkMs == null) return
        emit(RpcEvent("stats", buildJsonObject {
            put("seq", seq)
            ConversationStore.stats(reply.thinkMs, reply.usage?.input, reply.usage?.output, reply.usage?.reasoning, reply.usage?.cached)
                .forEach { (k, v) -> put(k, v) }
        }))
    }

    private fun reply(text: String) = buildJsonObject {
        put("role", "assistant")
        put("content", text)
    }

    companion object {
        const val MAX_TOOL_STEPS = 12
        const val MAX_COMMAND_STEPS = 15
    }
}
