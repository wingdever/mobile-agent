package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.data.IdeasStore
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class IdeasTools(
    private val store: IdeasStore,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        val id = args.long("id")
        val display = if (call.name == "ideas_delete") {
            id?.let { store.get(it)?.title }?.let { tr("将永久删除灵感记忆：$it", "Will permanently delete the idea: $it") } ?: tr("将永久删除灵感记忆", "Will permanently delete an idea")
        } else null
        val warning = if (call.name == "ideas_delete") tr("此操作不可恢复。", "This cannot be undone.") else null
        if (!permissions.authorize(call.name, args.toString(), emit, display, warning)) return "permission denied"
        return runCatching {
            when (call.name) {
                "ideas_list" -> {
                    val ideas = store.list()
                    if (ideas.isEmpty()) tr("暂无灵感记忆", "No ideas yet") else buildString {
                        append("id\ttitle\tdescription\tupdatedAt\n")
                        ideas.forEach { append("${it.id}\t${it.title}\t${it.description}\t${it.updatedAt}\n") }
                    }.trimEnd()
                }
                "ideas_read" -> {
                    val ideaId = id ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
                    val idea = store.get(ideaId) ?: throw IllegalArgumentException(tr("灵感记忆不存在: $ideaId", "No such idea: $ideaId"))
                    buildJsonObject {
                        put("id", idea.id)
                        put("title", idea.title)
                        put("description", idea.description)
                        put("createdAt", idea.createdAt)
                        put("updatedAt", idea.updatedAt)
                    }.toString()
                }
                "ideas_create" -> {
                    val title = args.string("title")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException(tr("title 不能为空", "title is required"))
                    val description = args.string("description")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException(tr("description 不能为空", "description is required"))
                    "ok, idea id=${store.create(title, description)}"
                }
                "ideas_update" -> {
                    val ideaId = id ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
                    val title = args.string("title")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException(tr("title 不能为空", "title is required"))
                    val description = args.string("description")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException(tr("description 不能为空", "description is required"))
                    if (!store.update(ideaId, title, description)) {
                        throw IllegalArgumentException(tr("灵感记忆不存在: $ideaId", "No such idea: $ideaId"))
                    }
                    "ok"
                }
                "ideas_delete" -> {
                    val ideaId = id ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
                    if (!store.delete(ideaId)) throw IllegalArgumentException(tr("灵感记忆不存在: $ideaId", "No such idea: $ideaId"))
                    "ok"
                }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "tool error: ${it.message}" }
    }
}
