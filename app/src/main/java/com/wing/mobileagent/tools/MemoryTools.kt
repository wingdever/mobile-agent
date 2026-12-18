package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.memory.MemoryStore
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject

/** memory_*: what every agent may remember about the user across conversations. */
class MemoryTools(
    private val store: MemoryStore,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments.ifBlank { "{}" }) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        if (!permissions.authorize(call.name, args.toString(), emit)) return "permission denied"
        return runCatching {
            when (call.name) {
                "memory_save" -> store.add(args.string("text").orEmpty()).let { tr("已记住 [${it.id}] ${it.text}", "Remembered [${it.id}] ${it.text}") }
                "memory_update" -> store.update(id(args), args.string("text").orEmpty()).let { tr("已更新 [${it.id}] ${it.text}", "Updated [${it.id}] ${it.text}") }
                "memory_forget" -> id(args).let { if (store.delete(it)) tr("已忘记 [$it]", "Forgot [$it]") else tr("没有这条记忆：$it", "No such memory: $it") }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "error: ${it.message ?: it::class.java.simpleName}" }
    }

    private fun id(args: JsonObject): Long =
        args.long("id") ?: args.string("id")?.trim('[', ']', ' ')?.toLongOrNull()
            ?: throw IllegalArgumentException(tr("id 必须是记忆编号", "id must be a memory number"))
}
