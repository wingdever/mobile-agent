package com.wing.mobileagent.core

import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.AgentDao
import com.wing.mobileagent.data.CallEntity
import com.wing.mobileagent.data.MessageEntity
import com.wing.mobileagent.data.SessionEntity
import com.wing.mobileagent.data.StepEntity
import com.wing.mobileagent.data.TurnEntity
import com.wing.mobileagent.data.WorkspaceEntity
import com.wing.mobileagent.model.AssistantReply
import com.wing.mobileagent.storage.DeviceStorage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Conversations in the database: sessions, the turns and steps of each, and
 * their messages and tool calls. The model's view of a conversation is
 * replayed from here ([surface]); callers only ever send the new input.
 */
class ConversationStore(
    private val dao: AgentDao,
    private val profiles: ProfileRegistry,
    private val deviceStorage: DeviceStorage,
) {
    /** A session's bound device folder: null root when its workspace row is gone. */
    data class Binding(val root: File?, val name: String, val valid: Boolean)

    // 未知 agent id 直接拒绝，不回落到 main。目录绑定只对带 fs 工具的 profile 生效。
    suspend fun createSession(text: String, now: Long, workspacePath: String?, agentId: String?): Long {
        val title = text.take(40).ifEmpty { tr("新会话", "New chat") }
        val profile = profiles.get(agentId)
        var workspaceId: Long? = null
        if (profile.usesFiles() && !workspacePath.isNullOrBlank()) {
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
                agentKind = profile.id,
                profileSnapshot = profile.toJson(),
                createdAt = now,
                updatedAt = now,
            ),
        )
    }

    suspend fun session(id: Long): SessionEntity? = dao.getSession(id)

    // 会话绑定解析：null 表示未绑定（用应用私有 workspace）；否则给出根目录、显示名与是否仍有效。
    suspend fun binding(session: SessionEntity?): Binding? {
        val workspaceId = session?.workspaceId ?: return null
        val workspace = dao.getWorkspace(workspaceId) ?: return Binding(null, "", false)
        val valid = deviceStorage.entries().any { it.path == workspace.folderPath }
        return Binding(File(workspace.folderPath), workspace.folderName, valid)
    }

    suspend fun startTurn(sessionId: Long, at: Long): Long =
        dao.insertTurn(TurnEntity(sessionId = sessionId, status = "running", startedAt = at))

    suspend fun startStep(turnId: Long, seq: Int, at: Long): Long =
        dao.insertStep(StepEntity(turnId = turnId, seq = seq, startedAt = at))

    suspend fun linkRoute(routeId: Long, stepId: Long) = dao.setRouteStep(routeId, stepId)

    /** The session's system prompt, stored with its first turn so replays show it. */
    suspend fun systemPrompt(sessionId: Long): String? = dao.getSystemPrompt(sessionId)

    suspend fun addMessage(stepId: Long, role: String, content: String, at: Long, toolCallId: String? = null) {
        dao.insertMessage(MessageEntity(stepId = stepId, role = role, content = content, toolCallId = toolCallId, createdAt = at))
    }

    /**
     * A model reply, with the tool calls it asked for. The turn's last reply is
     * stored without them ([withCalls] false): when the step limit ends a turn,
     * calls that never ran must not enter the history unanswered.
     */
    suspend fun addReply(stepId: Long, reply: AssistantReply, at: Long, withCalls: Boolean = true) {
        val messageId = dao.insertMessage(replyEntity(stepId, reply, at))
        if (withCalls) reply.toolCalls.forEachIndexed { seq, call ->
            dao.insertCall(CallEntity(replyId = messageId, seq = seq, callId = call.id, name = call.name, arguments = call.arguments))
        }
    }

    suspend fun finishTurn(turnId: Long, sessionId: Long, status: String, at: Long) {
        dao.finishSteps(turnId, status, at)
        dao.finishTurn(turnId, status, at)
        dao.getSession(sessionId)?.copy(updatedAt = at)?.let { dao.updateSession(it) }
    }

    /**
     * A stopped turn keeps what was said; tool calls the model asked for get a
     * stand-in result, since every call needs one before the next turn.
     */
    suspend fun saveStopped(stepId: Long, turnId: Long, sessionId: Long, text: String, thought: String, owedCalls: List<String>) {
        val at = System.currentTimeMillis()
        if (owedCalls.isNotEmpty()) {
            owedCalls.forEach { id -> addMessage(stepId, "tool", STOPPED_TOOL_RESULT, at, toolCallId = id) }
        } else if (text.isNotBlank() || thought.isNotBlank()) {
            dao.insertMessage(MessageEntity(stepId = stepId, role = "assistant", content = text, thought = thought, createdAt = at))
        }
        finishTurn(turnId, sessionId, "stopped", at)
    }

    // 本地 surface：按 step / message 自增 id 顺序回放，assistant 调用从 calls 表还原。
    suspend fun surface(sessionId: Long): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        for (stepId in dao.listStepIdsBySession(sessionId)) {
            for (message in dao.listMessagesByStep(stepId)) {
                val calls = if (message.role == "assistant") dao.listCallsByReply(message.id) else emptyList()
                result.add(buildJsonObject {
                    put("role", message.role)
                    put("content", message.content)
                    if (calls.isNotEmpty()) put("tool_calls", ModelMessages.storedToolCalls(calls))
                    if (message.toolCallId != null) put("tool_call_id", message.toolCallId)
                })
            }
        }
        // A prompt added to an older conversation is stored at its current step;
        // providers expect system messages first, so they lead the replay.
        val (system, rest) = result.partition { it.string("role") == "system" }
        return system + rest
    }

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
                    val agentId = ProfileRegistry.canonicalId(session.agentKind)
                    put("agentId", agentId)
                    put("agentKind", ProfileRegistry.legacyKind(agentId))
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
        val name = title.trim().ifEmpty { tr("未命名会话", "Untitled chat") }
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
                    stats(message.thinkMs, message.inputTokens, message.outputTokens, message.reasoningTokens, message.cachedTokens)
                        .forEach { (k, v) -> put(k, v) }
                    // assistant 消息带上它触发的工具调用，供 UI 回放工具调用过程。
                    if (calls.isNotEmpty()) put("tool_calls", ModelMessages.storedToolCalls(calls))
                })
            }
        }
        return buildJsonObject {
            put("stepId", stepId)
            put("messages", items)
        }
    }

    private fun replyEntity(stepId: Long, reply: AssistantReply, at: Long) = MessageEntity(
        stepId = stepId,
        role = "assistant",
        content = reply.text,
        thought = reply.reasoning,
        createdAt = at,
        thinkMs = reply.thinkMs,
        inputTokens = reply.usage?.input,
        outputTokens = reply.usage?.output,
        reasoningTokens = reply.usage?.reasoning,
        cachedTokens = reply.usage?.cached,
    )

    companion object {
        /** The result a tool call gets when the turn is stopped before it runs. */
        val STOPPED_TOOL_RESULT get() = tr("（用户已停止，未执行）", "(stopped by the user; not run)")

        /** One model call's thinking time and token usage, as the UI reads it. */
        fun stats(thinkMs: Long?, input: Int?, output: Int?, reasoning: Int?, cached: Int?) = buildJsonObject {
            thinkMs?.let { put("thinkMs", it) }
            if (input != null) put("usage", buildJsonObject {
                put("input", input)
                put("output", output ?: 0)
                reasoning?.let { put("reasoning", it) }
                cached?.let { put("cached", it) }
            })
        }
    }
}
