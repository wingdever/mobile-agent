package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.string
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.workspace.Workspace
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class ToolRegistry(
    private val workspace: Workspace,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json

    fun specs(): List<JsonObject> = listOf(
        toolSpec("fs.read", "读取 workspace 内文件", "path" to "相对路径"),
        toolSpec("fs.write", "读取并写入 workspace 内文件", "path" to "相对路径", "text" to "写入内容"),
        toolSpec("fs.list", "列出 workspace 内目录", "path" to "相对路径，空表示根目录"),
    )

    private fun toolSpec(name: String, description: String, vararg fields: Pair<String, String>): JsonObject {
        val properties = buildJsonObject {
            fields.forEach { (key, desc) ->
                put(key, buildJsonObject {
                    put("type", "string")
                    put("description", desc)
                })
            }
        }
        val required = buildJsonArray {
            fields.forEach { (key, _) -> add(JsonPrimitive(key)) }
        }
        return buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", name)
                put("description", description)
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", properties)
                    put("required", required)
                })
            })
        }
    }

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        if (!permissions.authorize(call.name, call.arguments, emit)) return "permission denied"
        val args = runCatching { json.parseToJsonElement(call.arguments) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        val path = args.string("path").orEmpty()
        return runCatching {
            when (call.name) {
                "fs.read" -> workspace.read(path)
                "fs.write" -> {
                    workspace.write(path, args.string("text").orEmpty())
                    "ok"
                }
                "fs.list" -> workspace.list(path).joinToString("\n") {
                    "${if (it.isDir) "d" else "f"} ${it.name} ${it.size}"
                }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "tool error: ${it.message}" }
    }
}
