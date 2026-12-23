package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.core.stringOrNull
import com.wing.mobileagent.data.TodoStore
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

class TodoTools(
    private val store: TodoStore,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json
    private val timeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).apply {
        timeZone = TimeZone.getDefault()
    }

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        val id = args.long("id")
        val display = if (call.name == "todo_delete") {
            id?.let { store.get(it)?.text }?.let { tr("将永久删除待办：$it", "Will permanently delete the todo: $it") } ?: tr("将永久删除待办", "Will permanently delete a todo")
        } else null
        val warning = if (call.name == "todo_delete") tr("此操作不可恢复。", "This cannot be undone.") else null
        if (!permissions.authorize(call.name, args.toString(), emit, display, warning)) return "permission denied"
        return runCatching {
            when (call.name) {
                "todo_list" -> {
                    val todos = store.list()
                    if (todos.isEmpty()) tr("暂无待办", "No todos yet") else buildString {
                        append("id\tdone\tcreatedAt\ttext\n")
                        todos.forEach { append("${it.id}\t${if (it.done) 1 else 0}\t${format(it.createdAt)}\t${it.text}\n") }
                    }.trimEnd()
                }
                "todo_read" -> {
                    val todoId = id ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
                    val todo = store.get(todoId) ?: throw IllegalArgumentException(tr("待办不存在: $todoId", "No such todo: $todoId"))
                    buildJsonObject {
                        put("id", todo.id)
                        put("text", todo.text)
                        put("done", todo.done)
                        put("createdAt", format(todo.createdAt))
                    }.toString()
                }
                "todo_add" -> {
                    val text = args.string("text")?.takeIf { it.isNotBlank() }
                        ?: throw IllegalArgumentException(tr("text 不能为空", "text is required"))
                    "ok, todo id=${store.add(text)}"
                }
                "todo_update" -> {
                    val todoId = id ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
                    val text = args.string("text")?.takeIf { it.isNotBlank() }
                    if (args["text"] != null && text == null) {
                        throw IllegalArgumentException(tr("text 不能为空", "text is required"))
                    }
                    val done = args["done"]?.stringOrNull()?.toBooleanStrictOrNull()
                    if (args["done"] != null && done == null) {
                        throw IllegalArgumentException(tr("done 必须为 true 或 false", "done must be true or false"))
                    }
                    if (text == null && done == null) {
                        throw IllegalArgumentException(tr("text 与 done 至少提供一项", "text or done is required"))
                    }
                    if (!store.update(todoId, text, done)) {
                        throw IllegalArgumentException(tr("待办不存在: $todoId", "No such todo: $todoId"))
                    }
                    "ok"
                }
                "todo_delete" -> {
                    val todoId = id ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
                    if (!store.delete(todoId)) throw IllegalArgumentException(tr("待办不存在: $todoId", "No such todo: $todoId"))
                    "ok"
                }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "tool error: ${it.message}" }
    }

    private fun format(time: Long): String = timeFormat.format(Date(time))
}
