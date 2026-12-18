package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.data.NoteStore
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class NoteTools(
    private val store: NoteStore,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        val id = args.long("id")
        val display = if (call.name == "note_delete") {
            id?.let { store.get(it)?.title }?.let { "将永久删除灵感记忆：$it" } ?: "将永久删除灵感记忆"
        } else null
        val warning = if (call.name == "note_delete") "此操作不可恢复。" else null
        if (!permissions.authorize(call.name, args.toString(), emit, display, warning)) return "permission denied"
        return runCatching {
            when (call.name) {
                "note_list" -> {
                    val notes = store.list()
                    if (notes.isEmpty()) "暂无灵感记忆" else buildString {
                        append("id\ttitle\tdescription\tupdatedAt\n")
                        notes.forEach { append("${it.id}\t${it.title}\t${it.description}\t${it.updatedAt}\n") }
                    }.trimEnd()
                }
                "note_read" -> {
                    val noteId = id ?: throw IllegalArgumentException("id 不能为空")
                    val note = store.get(noteId) ?: throw IllegalArgumentException("笔记不存在: $noteId")
                    buildJsonObject {
                        put("id", note.id)
                        put("title", note.title)
                        put("description", note.description)
                        put("createdAt", note.createdAt)
                        put("updatedAt", note.updatedAt)
                    }.toString()
                }
                "note_create" -> {
                    val title = args.string("title")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("title 不能为空")
                    val description = args.string("description")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("description 不能为空")
                    "ok, note id=${store.create(title, description)}"
                }
                "note_update" -> {
                    val noteId = id ?: throw IllegalArgumentException("id 不能为空")
                    val title = args.string("title")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("title 不能为空")
                    val description = args.string("description")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException("description 不能为空")
                    if (!store.update(noteId, title, description)) {
                        throw IllegalArgumentException("笔记不存在: $noteId")
                    }
                    "ok"
                }
                "note_delete" -> {
                    val noteId = id ?: throw IllegalArgumentException("id 不能为空")
                    if (!store.delete(noteId)) throw IllegalArgumentException("笔记不存在: $noteId")
                    "ok"
                }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "tool error: ${it.message}" }
    }
}
