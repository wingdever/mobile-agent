package com.wing.mobileagent.core

import com.wing.mobileagent.data.AgentDao
import com.wing.mobileagent.data.CallEntity
import com.wing.mobileagent.data.MessageEntity
import com.wing.mobileagent.data.SessionEntity
import com.wing.mobileagent.data.StepEntity
import com.wing.mobileagent.data.TurnEntity
import com.wing.mobileagent.data.WorkspaceEntity
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.tools.NoteTools
import com.wing.mobileagent.tools.RecordTools
import com.wing.mobileagent.tools.ToolRegistry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

class AgentCore(
    private val dao: AgentDao,
    private val providers: ProviderRegistry,
    private val llm: LlmClient,
    private val tools: ToolRegistry,
    private val noteTools: NoteTools,
    private val recordTools: RecordTools,
    private val deviceStorage: DeviceStorage,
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
        val sessionId = params.long("sessionId")
            ?: createSession(text, now, params.string("workspacePath"), params.string("agent"))
        val session = dao.getSession(sessionId)
        val binding = resolveBinding(session)
        val noteMode = session?.agentKind == "note"
        val recordMode = session?.agentKind == "record"

        // 会话绑定的目录已从设备目录移除：保留历史，提示重新绑定，不调用模型。
        if (binding != null && !binding.valid) {
            return buildJsonObject {
                put("role", "assistant")
                put("content", "该会话绑定的设备目录已移除。请在设备目录中重新选择目录后再继续。")
            }
        }
        // 设备目录访问需要「所有文件访问权限」。未授予时 File API 只能看到目录名、看不到文件，
        // 工具会返回被裁剪的结果。与 UI 的「用到才提示」一致：这里直接拦截并引导授权，不调用模型。
        if (binding != null && !deviceStorage.isAuthorized()) {
            return buildJsonObject {
                put("role", "assistant")
                put("content", "访问设备目录文件需要「所有文件访问权限」。请到「云盘 → 设备目录」页面，按引导点「去开启」授予该权限后再使用。")
            }
        }

        val turnId = dao.insertTurn(TurnEntity(sessionId = sessionId, status = "running", startedAt = now))

        var stepId = dao.insertStep(StepEntity(turnId = turnId, seq = 0, startedAt = now))
        // 系统提示词随会话持久化（取第一条），UI 回放能读到；模型请求也从 surface 回放它。
        if (noteMode && dao.getSystemPrompt(sessionId) == null) {
            dao.insertMessage(
                MessageEntity(stepId = stepId, role = "system", content = noteSystemText(), createdAt = now),
            )
        }
        if (recordMode && dao.getSystemPrompt(sessionId) == null) {
            dao.insertMessage(
                MessageEntity(stepId = stepId, role = "system", content = recordSystemText(), createdAt = now),
            )
        }
        if (binding != null && dao.getSystemPrompt(sessionId) == null) {
            dao.insertMessage(
                MessageEntity(stepId = stepId, role = "system", content = workspaceSystemText(binding.name), createdAt = now),
            )
        }
        // 实时下发系统提示词，供本回合的会话渲染显示（默认折叠）。
        if (noteMode || recordMode || binding != null) {
            dao.getSystemPrompt(sessionId)?.let { prompt ->
                emit(RpcEvent("system", buildJsonObject { put("content", prompt) }))
            }
        }
        dao.insertMessage(MessageEntity(stepId = stepId, role = "user", content = text, createdAt = now))

        // 历史从本地 surface 回放；调用方只提供本轮输入。
        val requestMessages = surface(sessionId).toMutableList()

        val target = providers.resolve(params.string("provider"), params.string("model"))
        val effort = params.string("effort")
        val specs = when {
            noteMode -> noteTools.specs()
            recordMode -> recordTools.specs()
            else -> tools.specs(binding?.root)
        }
        fun onReasoning(chunk: String) {
            emit(RpcEvent("reasoning", buildJsonObject { put("delta", chunk) }))
        }

        // step 生命周期事件：前端据此把同一 turn 内每步渲染成独立节点。
        emit(RpcEvent("step-start", buildJsonObject { put("seq", 0) }))
        var reply = llm.streamChat(target, requestMessages, specs, effort = effort, onReasoning = ::onReasoning) { chunk -> emitDelta(emit, chunk) }
        var stepSeq = 0

        while (reply.toolCalls.isNotEmpty() && stepSeq < MAX_TOOL_STEPS) {
            persistAssistant(stepId, reply.text, reply.toolCalls, reply.reasoning, now)
            requestMessages.add(assistantMessage(reply.text, reply.toolCalls))
            // 一次性下发本步全部工具调用：前端先把它们都渲染为 wait。
            emit(RpcEvent("tool_calls", buildJsonObject {
                put("calls", modelToolCalls(reply.toolCalls))
            }))
            reply.toolCalls.forEach { call ->
                // on：标记该工具开始执行，其余仍保持 wait。
                emit(RpcEvent("tool_start", buildJsonObject { put("id", call.id) }))
                val result = when {
                    noteMode -> noteTools.execute(call, emit)
                    recordMode -> recordTools.execute(call, emit)
                    else -> tools.execute(call, binding?.root, emit)
                }
                // over：标记该工具执行完成，附带结果。
                emit(RpcEvent("tool_end", buildJsonObject {
                    put("id", call.id)
                    put("content", result)
                }))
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
            // 本步的工具调用与结果已全部产出，标记该步完成。
            emit(RpcEvent("step-done", buildJsonObject { put("seq", stepSeq) }))
            stepSeq += 1
            stepId = dao.insertStep(
                StepEntity(turnId = turnId, seq = stepSeq, startedAt = System.currentTimeMillis()),
            )
            emit(RpcEvent("step-start", buildJsonObject { put("seq", stepSeq) }))
            // 后续轮次仍传工具规格：模型可能继续发起工具调用（agent 每步都带 toolDefs）。
            reply = llm.streamChat(target, requestMessages, specs, effort = effort, onReasoning = ::onReasoning) { chunk -> emitDelta(emit, chunk) }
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
        emit(RpcEvent("step-done", buildJsonObject { put("seq", stepSeq) }))
        emit(RpcEvent("turn-end", buildJsonObject { put("status", "done") }))
        val endedAt = System.currentTimeMillis()
        dao.finishSteps(turnId, "done", endedAt)
        dao.finishTurn(turnId, "done", endedAt)
        dao.getSession(sessionId)?.copy(updatedAt = endedAt)?.let { dao.updateSession(it) }

        return buildJsonObject {
            put("role", "assistant")
            put("content", reply.text)
        }
    }

    // 会话绑定解析：null 表示未绑定（用应用私有 workspace）；否则给出根目录、显示名与是否仍有效。
    private suspend fun resolveBinding(session: SessionEntity?): Binding? {
        val workspaceId = session?.workspaceId ?: return null
        val workspace = dao.getWorkspace(workspaceId) ?: return Binding(null, "", false)
        val valid = deviceStorage.entries().any { it.path == workspace.folderPath }
        return Binding(File(workspace.folderPath), workspace.folderName, valid)
    }

    private data class Binding(val root: File?, val name: String, val valid: Boolean)

    private fun workspaceSystemText(name: String): String =
        "你在管理一个设备目录，目录名「$name」即工作目录根。所有文件路径都相对这个根目录，" +
            "使用 POSIX 风格（空字符串表示根目录），不得使用绝对路径或 .. 越界。" +
            "列出或操作根目录本身时，path 必须传空字符串 \"\"；不要把目录名「$name」当作 path 传入，" +
            "那会指向根下名为「$name」的子目录。" +
            "删除只能删文件或空目录，非空目录须先清空；删除永久不可恢复。移动/重命名不允许覆盖已存在项。"

    private fun noteSystemText(): String =
        "你在帮用户记录灵感记忆。用户会告诉你想要记住的内容，把它整理成一条标题加简短描述。" +
            "先用 note.list 查看已有笔记：同一主题已有笔记时用 note.update 更新它，否则用 note.create 新建。" +
            "用户明确要求删除时用 note.delete，其余情况不要删除。" +
            "title 用 1 到 3 个小写英文单词，单词之间用 '-' 连接，例如 weekly-report-style。" +
            "description 只写用户想记住的内容。写好后用一句话向用户确认。"

    private fun recordSystemText(): String =
        "你在帮用户记录日常。用户说的话就是一条事件正文，用 record.add 新增；" +
            "记录时刻由系统自动生成，不要编造或复述时间。" +
            "用户要求修改或删除某条记录时，先用 record.list 找到目标 id，再用 record.update 修改正文或 record.delete 删除；" +
            "其余情况不要删除。record.update 只改正文，记录时刻不变。写好后用一句话向用户确认。"

    suspend fun listSessions(workspacePath: String? = null): JsonObject {
        val sessions = if (workspacePath == null) {
            dao.listSessions()
        } else {
            val ws = dao.getWorkspaceByPath(workspacePath)
            if (ws != null) dao.listSessionsByWorkspace(ws.id) else emptyList()
        }
        val items = buildJsonArray {
            sessions.forEach { session ->
                val workspace = session.workspaceId?.let { dao.getWorkspace(it) }
                add(buildJsonObject {
                    put("sessionId", session.id)
                    put("title", session.title)
                    put("model", session.model.orEmpty())
                    put("workspacePath", workspace?.folderPath.orEmpty())
                    put("agentKind", session.agentKind)
                    put("updatedAt", session.updatedAt)
                    put("stepIds", buildJsonArray {
                        dao.listStepIdsBySession(session.id).forEach { add(it) }
                    })
                })
            }
        }
        return buildJsonObject { put("sessions", items) }
    }

    suspend fun deleteSession(sessionId: Long): JsonObject {
        dao.deleteSession(sessionId)
        return buildJsonObject { put("ok", true) }
    }

    suspend fun renameSession(sessionId: Long, title: String): JsonObject {
        val name = title.trim().ifEmpty { "未命名会话" }
        dao.getSession(sessionId)?.copy(title = name)?.let { dao.updateSession(it) }
        return buildJsonObject { put("ok", true) }
    }

    suspend fun listMessages(stepId: Long): JsonObject {
        val items = buildJsonArray {
            dao.listMessagesByStep(stepId).forEach { message ->
                val calls = if (message.role == "assistant") dao.listCallsByReply(message.id) else emptyList()
                add(buildJsonObject {
                    put("id", message.id)
                    put("role", message.role)
                    put("content", message.content)
                    put("toolCallId", message.toolCallId.orEmpty())
                    put("thought", message.thought.orEmpty())
                    // assistant 消息带上它触发的工具调用，供 UI 回放工具调用过程。
                    if (calls.isNotEmpty()) put("tool_calls", storedToolCalls(calls))
                })
            }
        }
        return buildJsonObject {
            put("stepId", stepId)
            put("messages", items)
        }
    }

    fun modelCapabilities(providerName: String?, modelName: String): JsonObject {
        val candidates = providers.listLlm()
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

    private suspend fun createSession(text: String, now: Long, workspacePath: String?, agentKind: String?): Long {
        val title = text.take(40).ifEmpty { "新会话" }
        val kind = when (agentKind) {
            "note" -> "note"
            "record" -> "record"
            else -> "chat"
        }
        var workspaceId: Long? = null
        if (kind != "record" && !workspacePath.isNullOrBlank()) {
            val canonical = File(workspacePath).canonicalFile.path
            if (deviceStorage.entries().any { it.path == canonical }) {
                workspaceId = dao.getWorkspaceByPath(canonical)?.id ?: dao.insertWorkspace(
                    WorkspaceEntity(
                        folderPath = canonical,
                        folderName = File(canonical).name,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
            }
        }
        return dao.insertSession(
            SessionEntity(
                title = title,
                model = null,
                workspaceId = workspaceId,
                agentKind = kind,
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    private fun emitDelta(emit: (RpcEvent) -> Unit, chunk: String) {
        emit(RpcEvent("token", buildJsonObject { put("delta", chunk) }))
    }

    companion object {
        const val MAX_TOOL_STEPS = 12
    }
}
