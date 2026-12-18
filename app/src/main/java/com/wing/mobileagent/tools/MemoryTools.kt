package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.memory.MemoryStore
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject

/** memory.*: what every agent may remember about the user across conversations. */
class MemoryTools(
    private val store: MemoryStore,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json

    fun specs(): List<JsonObject> = listOf(
        toolSpec("memory.save", "记下一条关于用户、值得跨对话长期记住的简短事实或偏好",
            "text" to "一句话事实，第三人称，如「用户喜欢简短的回答」"),
        toolSpec("memory.update", "改正一条已有的记忆", "id" to "记忆编号", "text" to "改正后的内容"),
        toolSpec("memory.forget", "删除一条记忆（用户要求忘记或它已过时）", "id" to "记忆编号"),
    )

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments.ifBlank { "{}" }) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        if (!permissions.authorize(call.name, args.toString(), emit)) return "permission denied"
        return runCatching {
            when (call.name) {
                "memory.save" -> store.add(args.string("text").orEmpty()).let { "已记住 [${it.id}] ${it.text}" }
                "memory.update" -> store.update(id(args), args.string("text").orEmpty()).let { "已更新 [${it.id}] ${it.text}" }
                "memory.forget" -> id(args).let { if (store.delete(it)) "已忘记 [$it]" else "没有这条记忆：$it" }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "error: ${it.message ?: it::class.java.simpleName}" }
    }

    private fun id(args: JsonObject): Long =
        args.long("id") ?: args.string("id")?.trim('[', ']', ' ')?.toLongOrNull()
            ?: throw IllegalArgumentException("id 必须是记忆编号")
}
