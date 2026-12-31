package com.wing.mobileagent.core

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.ChatDao
import com.wing.mobileagent.data.SessionEntity
import com.wing.mobileagent.data.RouteEntity
import com.wing.mobileagent.config.JsonCodec
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.policy.ProfilePermissions
import com.wing.mobileagent.policy.CurrentSession
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.tools.ToolCatalog
import com.wing.mobileagent.memory.MemoryStore
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Where a message enters: picks the agent (routing a new conversation when
 * asked), opens or creates the session, and hands the turn to [TurnRunner].
 * Conversations are stored by [ConversationStore]; prompts come from
 * [PromptBuilder].
 */
class AgentCore(
    private val dao: ChatDao,
    private val providers: ProviderRegistry,
    llm: LlmClient,
    tools: ToolCatalog,
    private val profiles: ProfileRegistry,
    deviceStorage: DeviceStorage,
    private val router: AgentRouter,
    memory: MemoryStore? = null,
    memoryOn: () -> Boolean = { false },
) {
    private val store = ConversationStore(dao, profiles, deviceStorage)
    private val turns = TurnRunner(store, PromptBuilder(memory, memoryOn), providers, llm, tools, deviceStorage)

    // The profile's per-tool permission levels apply for the whole turn.
    suspend fun chat(params: JsonObject, emit: (RpcEvent) -> Unit): JsonObject {
        val now = System.currentTimeMillis()
        val text = openingText(params)
        val sessionId = params.long("sessionId")
        require(text != null || sessionId != null) {
            tr("messages 与 sessionId 不能同时为空", "messages and sessionId cannot both be empty")
        }
        var agentId = params.string("agentId")
        // "auto" (only when the user picks 自动选择): the router picks the agent for
        // a new conversation from its first message; the session then belongs to
        // that agent like any other. The decision is kept in the routes table.
        // A chat bound to a device folder is created by session.create first,
        // so a send without sessionId never carries a folder.
        // uiCommands: the app's own composer, which can run a UI command instead.
        val uiCommands = params.string("uiCommands") == "true"
        val pageContext = params.string("pageContext")?.trim()?.take(2000)
        val route = if (text != null && sessionId == null && agentId == AUTO) {
            router.route(text, withOperator = uiCommands, pageContext = pageContext)
        } else null
        if (route?.profile?.id == OPERATOR) {
            // Not a conversation: no session, no stored route. The app runs the
            // text as a UI command (ui.command) once it sees this decision.
            emit(RpcEvent("routed", routeJson(OPERATOR, route.profile.name, route.reason, true, null)))
            return buildJsonObject {
                put("uiCommand", true)
                put("text", text)
            }
        }
        agentId = route?.profile?.id ?: if (agentId == AUTO) ProfileRegistry.MAIN else agentId
        val activeSessionId = sessionId ?: newSession(text.orEmpty(), agentId, null, now)
        val routeId = route?.let { r ->
            val id = dao.insertRoute(RouteEntity(
                sessionId = activeSessionId,
                text = r.text,
                agentId = r.profile.id,
                reason = r.reason,
                routed = r.routed,
                candidates = JsonCodec.json.encodeToString(ListSerializer(String.serializer()), r.candidates),
                model = r.model,
                latencyMs = r.latencyMs,
                createdAt = now,
            ))
            // The new conversation's id comes with the decision, so the UI can go there now.
            emit(RpcEvent("routed", buildJsonObject {
                routeJson(r.profile.id, r.profile.name, r.reason, r.routed, null).forEach { (k, v) -> put(k, v) }
                put("sessionId", activeSessionId)
            }))
            id
        }
        val session = dao.getSession(activeSessionId)
        require(session != null && session.deletedAt == null && session.discardedAt == null) {
            tr("该对话已在回收站中或已废弃，请先在 设置 › 回收站 恢复", "This chat is in the trash or discarded; restore it first under Settings › Trash")
        }
        val profile = profileOf(session)
        val result = withContext(ProfilePermissions(profile.permissions) + CurrentSession(activeSessionId)) {
            turns.run(params, activeSessionId, session, profile, text.orEmpty(), now, emit, routeId, resumeTail = text == null)
        }
        val (tailMessageId, lastUserMessageId) = store.tailInfo(activeSessionId)
        return buildJsonObject {
            result.forEach { (k, v) -> put(k, v) }
            tailMessageId?.let { put("tail_message_id", it) }
            lastUserMessageId?.let { put("last_user_message_id", it) }
        }
    }

    /** Routing decisions of one conversation, for the notes shown above routed messages. */
    suspend fun listRoutes(sessionId: Long): JsonObject = buildJsonObject {
        put("routes", buildJsonArray {
            dao.listRoutes(sessionId).forEach { r ->
                val name = runCatching { profiles.get(r.agentId).name }.getOrDefault(r.agentId)
                add(routeJson(r.agentId, name, r.reason, r.routed, r.stepId))
            }
        })
    }

    /** The latest routing decisions across conversations, for the router page's history. */
    suspend fun recentRoutes(limit: Int): JsonObject = buildJsonObject {
        put("routes", buildJsonArray {
            dao.listRecentRoutes(limit.coerceIn(1, 100)).forEach { r ->
                val session = dao.getSession(r.sessionId)?.takeIf { it.deletedAt == null } ?: return@forEach
                val name = runCatching { profiles.get(r.agentId).name }.getOrDefault(r.agentId)
                add(buildJsonObject {
                    routeJson(r.agentId, name, r.reason, r.routed, r.stepId).forEach { (k, v) -> put(k, v) }
                    put("id", r.id)
                    put("sessionId", r.sessionId)
                    put("title", session.title)
                    put("text", r.text.take(120))
                    put("createdAt", r.createdAt)
                })
            }
        })
    }

    private fun routeJson(agentId: String, name: String, reason: String, routed: Boolean, stepId: Long?) =
        buildJsonObject {
            put("agentId", agentId)
            put("name", name)
            put("reason", reason)
            put("routed", routed)
            stepId?.let { put("stepId", it) }
        }

    /**
     * A page agent forwards a request outside its own job: run the target
     * agent ephemerally (like a UI command, no extra session stored) under
     * that profile's tool permissions and return its final text. Targets:
     * `ui_assistant` (operator), `app_manager`, or `auto` (let the router pick
     * another agent; a page agent is never picked again).
     */
    suspend fun forward(target: String, request: String, emit: (RpcEvent) -> Unit): String {
        val text = request.trim()
        if (text.isEmpty()) return "request is required"
        val profile = when (target.trim().lowercase()) {
            "ui_assistant", "operator", "ui" -> profiles.get(OPERATOR)
            "app_manager", "manager", "app" -> profiles.get("manager")
            "auto" -> {
                val route = router.route(text, withOperator = true)
                when {
                    route.profile.id == OPERATOR -> profiles.get(OPERATOR)
                    route.profile.id.startsWith("page-") -> profiles.get(ProfileRegistry.MAIN)
                    else -> route.profile
                }
            }
            else -> return "unknown target: $target (use ui_assistant, app_manager or auto)"
        }
        val result = withContext(ProfilePermissions(profile.permissions)) {
            turns.command(profile, text, emit)
        }
        return result.string("content") ?: result.toString()
    }

    /**
     * One UI command (voice control): the hidden operator agent drives this
     * app's own screen through the ui.* tools. Ephemeral: nothing is stored and
     * no session is created. Each action is reported as a `ui-step` event.
     */
    suspend fun command(text: String, emit: (RpcEvent) -> Unit): JsonObject {
        require(text.isNotBlank()) { tr("指令不能为空", "The command cannot be empty") }
        val profile = profiles.get(OPERATOR)
        return withContext(ProfilePermissions(profile.permissions)) {
            turns.command(profile, text, emit)
        }
    }

    /** Null means a resumed tail: the user's message is already the tail node. */
    private fun openingText(params: JsonObject): String? {
        val incoming = params["messages"] as? JsonArray ?: return null
        val opening = incoming.lastOrNull()?.takeIf { it is JsonObject && it.string("role") == "user" }
            ?: throw IllegalArgumentException(tr("最后一条消息必须是 user", "the last message must be from the user"))
        return (opening as JsonObject).string("content").orEmpty()
    }

    // Snapshot first, as agent does; sessions from before profiles resolve
    // their stored kind ("chat"/"ideas"/"record"/"todo") against current profiles.
    // A legacy folder chat (main used to own fs.*) resolves to the file agent.
    private fun profileOf(session: SessionEntity?): AgentProfile =
        session?.profileSnapshot?.let { AgentProfile.fromJson(it) }
            ?: if (session?.workspaceId != null && ProfileRegistry.canonicalId(session.agentKind) == ProfileRegistry.MAIN) {
                profiles.get(WORKSPACE)
            } else profiles.get(session?.agentKind)

    /**
     * A new conversation for [agentId]. A bound device folder only works with
     * file tools, so a folder chat for any other agent goes to the file agent.
     */
    private suspend fun newSession(name: String, agentId: String?, workspacePath: String?, now: Long): Long {
        val folderBound = !workspacePath.isNullOrBlank()
        val id = if (folderBound && runCatching { profiles.get(agentId).usesFiles() }.getOrDefault(false).not()) WORKSPACE else agentId
        return store.createSession(name, now, workspacePath, id)
    }

    /** session.create: agent's command; the client then sends with the new id. Returns the row. */
    suspend fun createSession(name: String, agentId: String?, workspacePath: String?): JsonObject {
        require(agentId != AUTO) { tr("auto 由 chat.send 路由，不能直接建会话", "auto is routed by chat.send; it cannot create a session") }
        val id = newSession(name, agentId, workspacePath, System.currentTimeMillis())
        return store.sessionRow(dao.getSession(id)!!)
    }

    /** session.branch: derive a new tail from an existing message. */
    suspend fun branchSession(sessionId: Long, fromMessageId: Long): JsonObject =
        store.branchSession(sessionId, fromMessageId)

    /** session.discard: mark a tail as superseded. */
    suspend fun discardSession(sessionId: Long): JsonObject =
        store.discardSession(sessionId)

    suspend fun listSessions(workspacePath: String? = null, includeDeleted: Boolean = false): JsonArray =
        store.listSessions(workspacePath, includeDeleted)

    suspend fun trajectory(sessionId: Long): JsonArray = store.trajectory(sessionId)

    suspend fun deleteSession(sessionId: Long): JsonObject = store.deleteSession(sessionId)

    suspend fun renameSession(sessionId: Long, title: String): JsonObject = store.renameSession(sessionId, title)

    suspend fun listMessages(stepId: Long, sessionId: Long? = null): JsonArray = store.listMessages(stepId, sessionId)

    fun modelCapabilities(providerName: String?, modelName: String): JsonObject {
        val candidates = providers.listLlm()
        val providerConfig = if (!providerName.isNullOrBlank()) {
            candidates.firstOrNull { it.name == providerName }
        } else {
            candidates.firstOrNull { p -> p.models.any { m -> m.name == modelName } }
        } ?: throw IllegalArgumentException(tr("未知 provider 或模型: $modelName", "Unknown provider or model: $modelName"))
        val model = providerConfig.models.firstOrNull { it.name == modelName }
            ?: throw IllegalArgumentException(tr("未知模型: $modelName", "Unknown model: $modelName"))
        return buildJsonObject {
            put("model", model.name)
            put("contextWindow", model.context_window)
            put("fee", model.fee)
        }
    }

    companion object {
        /** The hidden profile that runs UI commands. */
        const val OPERATOR = "operator"
        /** The file agent: owns fs.* and every folder-bound chat. */
        const val WORKSPACE = "workspace"
        /** Pseudo agent id: let [AgentRouter] choose. */
        const val AUTO = "auto"
    }
}
