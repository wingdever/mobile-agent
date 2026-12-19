package com.wing.mobileagent.core

import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.ChatDao
import com.wing.mobileagent.data.CallEntity
import com.wing.mobileagent.data.MessageEntity
import com.wing.mobileagent.data.SessionEntity
import com.wing.mobileagent.data.StepEntity
import com.wing.mobileagent.data.TurnEntity
import com.wing.mobileagent.data.WorkspaceEntity
import com.wing.mobileagent.model.AssistantReply
import com.wing.mobileagent.storage.DeviceStorage
import kotlinx.serialization.json.JsonArray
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
    private val dao: ChatDao,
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

    // ---- the read path a client uses, in agent's shapes (agent-specs docs/v1/rpc/commands.md) ----

    /** session.list: session rows, newest first; the trash only with [includeDeleted]. */
    suspend fun listSessions(workspacePath: String? = null, includeDeleted: Boolean = false): JsonArray {
        val sessions = if (workspacePath == null) {
            dao.listSessions() + (if (includeDeleted) dao.listTrashedSessions() else emptyList())
        } else {
            val ws = dao.getWorkspaceByPath(workspacePath)
            if (ws != null) dao.listSessionsByWorkspace(ws.id) else emptyList()
        }
        return buildJsonArray { sessions.forEach { add(sessionRow(it)) } }
    }

    /** One session in agent's row shape; `model` and `workspace_path` are this side's extras. */
    suspend fun sessionRow(session: SessionEntity): JsonObject {
        val workspace = session.workspaceId?.let { dao.getWorkspace(it) }
        return buildJsonObject {
            put("id", session.id)
            put("name", session.title)
            put("kind", "normal")
            put("profile_id", ProfileRegistry.canonicalId(session.agentKind))
            put("workspace_id", session.workspaceId)
            put("deleted_at", session.deletedAt?.let { utcTimestamp(it) })
            put("created_at", utcTimestamp(session.createdAt))
            put("updated_at", utcTimestamp(session.updatedAt))
            put("model", session.model.orEmpty())
            put("workspace_path", workspace?.folderPath.orEmpty())
        }
    }

    /**
     * session.trajectory: the whole conversation as agent returns it, turns →
     * steps → messages and calls. Tool results ride on their call (`result`),
     * as agent stores them, so tool-role rows are left out of `messages`.
     */
    suspend fun trajectory(sessionId: Long): JsonArray = buildJsonArray {
        dao.listTurns(sessionId).forEachIndexed { turnSeq, turn ->
            add(buildJsonObject {
                put("id", turn.id)
                put("seq", turnSeq)
                put("status", projectedStatus(turn.status))
                put("steps", buildJsonArray {
                    dao.listSteps(turn.id).forEach { step ->
                        val stored = dao.listMessagesByStep(step.id)
                        val results = stored.filter { it.role == "tool" && it.toolCallId != null }
                            .associate { it.toolCallId!! to it.content }
                        add(buildJsonObject {
                            put("id", step.id)
                            put("seq", step.seq)
                            put("status", projectedStatus(step.status))
                            put("messages", buildJsonArray {
                                stored.filter { it.role != "tool" }.forEachIndexed { seq, m -> add(messageRow(m, seq)) }
                            })
                            put("calls", buildJsonArray {
                                stored.filter { it.role == "assistant" }.forEach { m ->
                                    dao.listCallsByReply(m.id).forEach { c ->
                                        add(buildJsonObject {
                                            put("id", c.id)
                                            put("reply_id", c.replyId)
                                            put("call_id", c.callId)
                                            put("name", c.name)
                                            put("arguments", c.arguments)
                                            put("result", c.callId?.let { results[it] })
                                        })
                                    }
                                }
                            })
                        })
                    }
                })
            })
        }
    }

    /** message.list: one step's messages as rows; tool results keep `tool_call_id`. */
    suspend fun listMessages(stepId: Long): JsonArray = buildJsonArray {
        dao.listMessagesByStep(stepId).forEachIndexed { seq, m -> add(messageRow(m, seq)) }
    }

    // A message in agent's row shape; `think_ms` / `usage` are this side's extras.
    private fun messageRow(m: MessageEntity, seq: Int) = buildJsonObject {
        put("id", m.id)
        put("step_id", m.stepId)
        put("seq", seq)
        put("role", m.role)
        put("content", m.content)
        put("thought", m.thought)
        m.toolCallId?.let { put("tool_call_id", it) }
        put("created_at", utcTimestamp(m.createdAt))
        stats(m.thinkMs, m.inputTokens, m.outputTokens, m.reasoningTokens, m.cachedTokens)
            .forEach { (k, v) -> put(if (k == "thinkMs") "think_ms" else k, v) }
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
        private val UTC_FORMAT = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }

        /** Agent's timestamp form: UTC `YYYY-MM-DD HH:mm:ss.fff`, no zone suffix. */
        fun utcTimestamp(ms: Long): String = synchronized(UTC_FORMAT) { UTC_FORMAT.format(java.util.Date(ms)) }

        // Stored as running/done/stopped; shown as agent's running/succeeded/failed.
        // A stopped turn is a succeeded one, as in agent.
        fun projectedStatus(status: String): String = when (status) {
            "done", "stopped" -> "succeeded"
            else -> status
        }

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
