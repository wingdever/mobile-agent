package com.wing.mobileagent.core

import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.ChatDao
import com.wing.mobileagent.data.CallEntity
import com.wing.mobileagent.data.MessageEntity
import com.wing.mobileagent.data.SessionEntity
import com.wing.mobileagent.data.SessionTrash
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
 * Conversations as a chain of messages. A session is a tail pointing at one
 * message; following prevMessageId yields its history, and several tails can
 * share the same prefix. Turn and step ids are grouping markers stored on the
 * first message of each group, so the model's view is replayed from here.
 */
class ConversationStore(
    private val dao: ChatDao,
    private val profiles: ProfileRegistry,
    private val deviceStorage: DeviceStorage,
) {
    /** A session's bound device folder: null root when its workspace row is gone. */
    data class Binding(val root: File?, val name: String, val valid: Boolean)

    /** Grouping context for the messages of one step inside a turn. */
    class Group(var turnId: Long? = null, var stepId: Long? = null, val turnSeq: Int, var stepSeq: Int)

    suspend fun session(id: Long): SessionEntity? = dao.getSession(id)

    suspend fun createSession(text: String, now: Long, workspacePath: String?, agentId: String?): Long {
        val title = text.take(40).ifEmpty { tr("新会话", "New chat") }
        val profile = profiles.get(agentId)
        var workspaceId: Long? = null
        if (profile.usesFiles() && !workspacePath.isNullOrBlank()) {
            val canonical = File(workspacePath).canonicalFile.path
            if (deviceStorage.entries().any { it.path == canonical }) {
                workspaceId = dao.getWorkspaceByPath(canonical)?.id ?: dao.insertWorkspace(
                    com.wing.mobileagent.data.WorkspaceEntity(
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

    /** Resolve a session's bound device folder. */
    suspend fun binding(session: SessionEntity?): Binding? {
        val workspaceId = session?.workspaceId ?: return null
        val workspace = dao.getWorkspace(workspaceId) ?: return Binding(null, "", false)
        val valid = deviceStorage.entries().any { it.path == workspace.folderPath }
        return Binding(File(workspace.folderPath), workspace.folderName, valid)
    }

    /** Chain of a session from its tail back to the first message, oldest first. */
    private suspend fun chain(sessionId: Long): List<MessageEntity> {
        val tail = dao.getSession(sessionId)?.tailMessageId ?: return emptyList()
        val out = mutableListOf<MessageEntity>()
        var cursor: Long? = tail
        val seen = HashSet<Long>()
        while (cursor != null && seen.add(cursor)) {
            val message = dao.getMessage(cursor) ?: break
            out.add(message)
            cursor = message.prevMessageId
        }
        return out.asReversed()
    }

    /** Link a routing decision to the step that holds its user message. */
    suspend fun linkRoute(routeId: Long, stepId: Long) = dao.setRouteStep(routeId, stepId)

    /** Start a group for the next step; a resumed tail inherits its user's turn. */
    suspend fun startGroup(sessionId: Long): Group {
        val history = chain(sessionId)
        val last = history.lastOrNull()
        val resume = last?.role == "user"
        return Group(
            turnId = if (resume) last.turnId else null,
            stepId = if (resume) last.stepId else null,
            turnSeq = if (resume) last.turnSeq else (history.maxOfOrNull { it.turnSeq } ?: 0) + 1,
            stepSeq = if (resume) last.stepSeq else 0,
        )
    }

    /** Move to the next step inside the same turn. */
    fun nextGroup(group: Group): Group {
        group.stepSeq += 1
        group.stepId = null
        return group
    }

    /** Append one message to the tail and advance the session's tail pointer. */
    suspend fun append(
        sessionId: Long,
        group: Group,
        role: String,
        content: String,
        at: Long,
        thought: String? = null,
        toolCallId: String? = null,
        reply: AssistantReply? = null,
        withCalls: Boolean = true,
    ): MessageEntity {
        val session = dao.getSession(sessionId)
            ?: throw IllegalArgumentException(tr("会话不存在", "Session not found"))
        require(session.discardedAt == null && session.deletedAt == null) {
            tr("该会话已废弃或已删除", "This session is discarded or deleted")
        }
        var message = MessageEntity(
            prevMessageId = session.tailMessageId,
            turnId = group.turnId,
            stepId = group.stepId,
            turnSeq = group.turnSeq,
            stepSeq = group.stepSeq,
            role = role,
            content = content,
            toolCallId = toolCallId,
            thought = thought,
            createdAt = at,
            thinkMs = reply?.thinkMs,
            inputTokens = reply?.usage?.input,
            outputTokens = reply?.usage?.output,
            reasoningTokens = reply?.usage?.reasoning,
            cachedTokens = reply?.usage?.cached,
        )
        var id = dao.insertMessage(message)
        if (group.turnId == null || group.stepId == null) {
            message = message.copy(id = id, turnId = group.turnId ?: id, stepId = group.stepId ?: id)
            dao.updateMessage(message)
            group.turnId = message.turnId
            group.stepId = message.stepId
        } else {
            message = message.copy(id = id)
        }
        if (reply != null && withCalls) {
            reply.toolCalls.forEachIndexed { seq, call ->
                dao.insertCall(CallEntity(replyId = id, seq = seq, callId = call.id, name = call.name, arguments = call.arguments))
            }
        }
        dao.updateSession(session.copy(tailMessageId = id, updatedAt = at))
        return message
    }

    /** A stopped turn keeps what was said; owed tool calls get a stand-in result. */
    suspend fun saveStopped(
        sessionId: Long,
        group: Group,
        text: String,
        thought: String,
        owedCalls: List<String>,
    ) {
        val at = System.currentTimeMillis()
        if (owedCalls.isNotEmpty()) {
            owedCalls.forEach { id ->
                append(sessionId, group, "tool", STOPPED_TOOL_RESULT, at, toolCallId = id)
            }
        } else if (text.isNotBlank() || thought.isNotBlank()) {
            append(sessionId, group, "assistant", text, at, thought = thought)
        }
    }

    /** Derive a new tail from an existing message; shared prefixes stay read-only. */
    suspend fun branchSession(sessionId: Long, fromMessageId: Long): JsonObject {
        val parent = dao.getSession(sessionId)
            ?: throw IllegalArgumentException(tr("会话不存在", "Session not found"))
        require(parent.deletedAt == null) {
            tr("该会话在回收站中", "This session is in the trash")
        }
        require(chain(sessionId).any { it.id == fromMessageId }) {
            tr("分叉点不在该会话的链路中", "The branch point is not in this conversation")
        }
        val now = System.currentTimeMillis()
        val childId = dao.insertSession(
            parent.copy(
                id = 0,
                tailMessageId = fromMessageId,
                discardedAt = null,
                deletedAt = null,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return sessionRow(dao.getSession(childId)!!)
    }

    /** Mark a tail as superseded so it no longer accepts messages or appears in lists. */
    suspend fun discardSession(sessionId: Long): JsonObject {
        val session = dao.getSession(sessionId)
            ?: throw IllegalArgumentException(tr("会话不存在", "Session not found"))
        require(session.discardedAt == null) { tr("该会话已废弃", "This session is already discarded") }
        dao.updateSession(session.copy(discardedAt = System.currentTimeMillis()))
        return buildJsonObject { put("ok", true) }
    }

    /** The system prompt, stored with the first turn so replays show it. */
    suspend fun systemPrompt(sessionId: Long): String? =
        chain(sessionId).firstOrNull { it.role == "system" }?.content

    /** The tail message id and the last user message id, for clients that branch. */
    suspend fun tailInfo(sessionId: Long): Pair<Long?, Long?> {
        val history = chain(sessionId)
        return history.lastOrNull()?.id to history.lastOrNull { it.role == "user" }?.id
    }

    /** The model's view of a conversation, replayed from the tail. */
    suspend fun surface(sessionId: Long): List<JsonObject> {
        val history = chain(sessionId)
        if (history.isEmpty()) return emptyList()
        val anchor = nearestAnchor(history)
        val visible = if (anchor == null) history else {
            val at = history.indexOfFirst { it.id == anchor.coversUntilMessageId }
            if (at < 0) history else history.drop(at + 1)
        }
        val out = mutableListOf<Pair<String, JsonObject>>()
        if (anchor != null) out.add("system" to ModelMessages.system(anchor.summary))
        visible.forEach { message ->
            val calls = if (message.role == "assistant") dao.listCallsByReply(message.id) else emptyList()
            out.add(message.role to buildJsonObject {
                put("role", message.role)
                put("content", message.content)
                if (calls.isNotEmpty()) put("tool_calls", ModelMessages.storedToolCalls(calls))
                if (message.toolCallId != null) put("tool_call_id", message.toolCallId)
            })
        }
        val (system, rest) = out.partition { it.first == "system" }
        return system.map { it.second } + rest.map { it.second }
    }

    private suspend fun nearestAnchor(history: List<MessageEntity>) =
        dao.listCompactionAnchors().firstOrNull { anchor ->
            history.any { it.id == anchor.coversUntilMessageId }
        }

    /** session.list: tail rows, newest first; the trash only with [includeDeleted]. */
    suspend fun listSessions(workspacePath: String? = null, includeDeleted: Boolean = false): JsonArray {
        val sessions = if (workspacePath == null) {
            dao.listSessions() + (if (includeDeleted) dao.listTrashedSessions() else emptyList())
        } else {
            val ws = dao.getWorkspaceByPath(workspacePath)
            if (ws != null) dao.listSessionsByWorkspace(ws.id) else emptyList()
        }
        return buildJsonArray { sessions.forEach { add(sessionRow(it)) } }
    }

    /** One session in agent's row shape, with the tail and this side's extras. */
    suspend fun sessionRow(session: SessionEntity): JsonObject {
        val workspace = session.workspaceId?.let { dao.getWorkspace(it) }
        return buildJsonObject {
            put("id", session.id)
            put("name", session.title)
            put("kind", "normal")
            put("profile_id", ProfileRegistry.canonicalId(session.agentKind))
            put("workspace_id", session.workspaceId)
            put("tail_message_id", session.tailMessageId)
            put("discarded_at", session.discardedAt?.let { utcTimestamp(it) })
            put("deleted_at", session.deletedAt?.let { utcTimestamp(it) })
            put("created_at", utcTimestamp(session.createdAt))
            put("updated_at", utcTimestamp(session.updatedAt))
            put("model", session.model.orEmpty())
            put("workspace_path", workspace?.folderPath.orEmpty())
        }
    }

    /**
     * session.trajectory: the visible tail projected as turns → steps →
     * messages and calls, in agent's shape. Tool results ride on their call.
     */
    suspend fun trajectory(sessionId: Long): JsonArray = buildJsonArray {
        val history = chain(sessionId)
        val anchor = nearestAnchor(history)
        val visible = if (anchor == null) history else {
            val at = history.indexOfFirst { it.id == anchor.coversUntilMessageId }
            if (at < 0) history else history.drop(at + 1)
        }
        val results = visible.filter { it.role == "tool" && it.toolCallId != null }
            .associate { it.toolCallId!! to it.content }
        val turns = LinkedHashMap<Long?, MutableList<MessageEntity>>()
        val steps = LinkedHashMap<Long?, LinkedHashMap<Long?, MutableList<MessageEntity>>>()
        visible.forEach { m ->
            turns.getOrPut(m.turnId) { mutableListOf() }.add(m)
            steps.getOrPut(m.turnId) { LinkedHashMap() }
                .getOrPut(m.stepId) { mutableListOf() }.add(m)
        }
        turns.forEach { (turnId, turnMessages) ->
            val turnSeq = turnMessages.first().turnSeq
            add(buildJsonObject {
                put("id", turnId)
                put("seq", turnSeq)
                put("status", "succeeded")
                put("steps", buildJsonArray {
                    steps[turnId]?.forEach { (stepId, stepMessages) ->
                        add(buildJsonObject {
                            put("id", stepId)
                            put("seq", stepMessages.first().stepSeq)
                            put("status", "succeeded")
                            put("messages", buildJsonArray {
                                stepMessages.filter { it.role != "tool" }
                                    .forEachIndexed { seq, m -> add(messageRow(m, seq)) }
                            })
                            put("calls", buildJsonArray {
                                stepMessages.filter { it.role == "assistant" }.forEach { m ->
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

    /** message.list: one step's messages on a tail's chain; tool results keep tool_call_id. */
    suspend fun listMessages(stepId: Long, sessionId: Long? = null): JsonArray = buildJsonArray {
        val rows = if (sessionId == null) dao.listMessagesByStep(stepId)
        else chain(sessionId).filter { it.stepId == stepId }
        rows.forEachIndexed { seq, m -> add(messageRow(m, seq)) }
    }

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
        SessionTrash(dao).deleteTree(sessionId)
        return buildJsonObject { put("ok", true) }
    }

    suspend fun renameSession(sessionId: Long, title: String): JsonObject {
        val name = title.trim().ifEmpty { tr("未命名会话", "Untitled chat") }
        dao.getSession(sessionId)?.copy(title = name)?.let { dao.updateSession(it) }
        return buildJsonObject { put("ok", true) }
    }

    companion object {
        /** The result a tool call gets when the turn is stopped before it runs. */
        val STOPPED_TOOL_RESULT get() = tr("（用户已停止，未执行）", "(stopped by the user; not run)")

        private val UTC_FORMAT = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", java.util.Locale.ROOT)
            .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }

        /** Agent's timestamp form: UTC `yyyy-MM-dd HH:mm:ss.fff`, no zone suffix. */
        fun utcTimestamp(ms: Long): String = synchronized(UTC_FORMAT) { UTC_FORMAT.format(java.util.Date(ms)) }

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
