package com.wing.mobileagent.rpc.commands

import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.AgentCore
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.data.SessionTrash
import com.wing.mobileagent.rpc.RpcRegistry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Everything chat.send's params may hold (the H5 sends a subset). */
// agent's names (messages, sessionId, model, effort, agentId) plus this side's
// search, uiCommands and pageContext (the management page a side conversation
// came from); a new chat's folder is bound by session.create.
val CHAT_SEND_PARAMS = setOf("messages", "sessionId", "model", "effort", "agentId", "search", "uiCommands", "pageContext")

/** Conversations: chat.*, session.*, message.*, routes, the trash view and UI commands. */
fun RpcRegistry.defineChatCommands(core: AgentCore, trash: SessionTrash) {
    define("chat.send", CHAT_SEND_PARAMS, check = {
        require(it["messages"] == null || it["messages"] is JsonArray) { tr("messages 必须是数组", "messages must be an array") }
        require(it["messages"] != null || it.long("sessionId") != null) {
            tr("messages 与 sessionId 不能同时为空", "messages and sessionId cannot both be empty")
        }
    }) { params, emit -> core.chat(params, emit) }

    define("ui.command", setOf("text")) { params, emit -> core.command(params.string("text").orEmpty(), emit) }

    // Agent's read path for a client: rows, the whole tree, and explicit creation.
    define("session.list", setOf("workspace_id", "workspacePath", "includeDeleted")) { params, _ ->
        core.listSessions(params.string("workspacePath"), params.string("includeDeleted") == "true")
    }
    define("session.trajectory", setOf("session_id"), check = { requireParam(it, "session_id") }) { params, _ ->
        core.trajectory(params.long("session_id")!!)
    }
    // {payload: {name, profile_id?, workspace_path?}}: profile_id is the agent (main when absent).
    define("session.create", setOf("payload")) { params, _ ->
        val p = payload(params)
        core.createSession(
            p.string("name").orEmpty(),
            p.string("profile_id") ?: ProfileRegistry.MAIN,
            p.string("workspace_path"),
        )
    }
    define("session.branch", setOf("session_id", "from_message_id")) { params, _ ->
        val id = params.long("session_id") ?: throw IllegalArgumentException(tr("session_id 不能为空", "session_id is required"))
        val from = params.long("from_message_id") ?: throw IllegalArgumentException(tr("from_message_id 不能为空", "from_message_id is required"))
        core.branchSession(id, from)
    }
    define("session.discard", setOf("session_id")) { params, _ ->
        val id = params.long("session_id") ?: throw IllegalArgumentException(tr("session_id 不能为空", "session_id is required"))
        core.discardSession(id)
    }
    // Agent's session.delete: to the trash by default, for good with hard.
    define("session.delete", setOf("payload")) { params, _ ->
        val p = payload(params)
        val id = idOf(p)
        if (p["hard"]?.jsonPrimitive?.booleanOrNull == true) core.deleteSession(id)
        else buildJsonObject { put("trashed", trash.trash(listOf(id))) }
    }
    define("session.update", setOf("payload")) { params, _ ->
        val p = payload(params)
        core.renameSession(idOf(p), p.string("name").orEmpty())
    }
    define("session.restore", setOf("payload")) { params, _ ->
        buildJsonObject { put("restored", trash.restore(listOf(idOf(payload(params))))) }
    }

    define("message.list", setOf("step_id", "session_id"), check = { requireParam(it, "step_id") }) { params, _ ->
        core.listMessages(
            params.long("step_id") ?: throw IllegalArgumentException(tr("step_id 不能为空", "step_id is required")),
            params.long("session_id"),
        )
    }

    define("route.recent", setOf("limit")) { params, _ -> core.recentRoutes(params.long("limit")?.toInt() ?: 30) }
    define("route.list", setOf("sessionId")) { params, _ ->
        core.listRoutes(params.long("sessionId") ?: throw IllegalArgumentException(tr("sessionId 不能为空", "sessionId is required")))
    }

    define("trash.list") { _, _ ->
        buildJsonObject {
            put("days", SessionTrash.TRASH_DAYS)
            put("sessions", buildJsonArray {
                trash.list().forEach { s ->
                    add(buildJsonObject {
                        put("sessionId", s.id)
                        put("title", s.title)
                        put("agentId", ProfileRegistry.canonicalId(s.agentKind))
                        put("deletedAt", s.deletedAt ?: 0L)
                        put("expiresAt", trash.expiresAt(s.deletedAt ?: 0L))
                    })
                }
            })
        }
    }
}
