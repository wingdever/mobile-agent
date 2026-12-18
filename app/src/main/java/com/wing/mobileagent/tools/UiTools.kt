package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.devicelink.H5UiBridge
import com.wing.mobileagent.devicelink.UiTreeText
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * The app's own UI as tools for its own model: the same named tree and
 * semantic actions device-link offers the desktop. Protected nodes (tool
 * approval) and secret values stay out of reach exactly as they do there.
 */
class UiTools(private val permissions: PermissionGate) {
    private val json = JsonCodec.json

    fun specs(): List<JsonObject> = listOf(
        buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", "ui.view")
                put("description", "查看本应用当前界面：页面、可见层、具名部件，以及每个部件允许的动作。长文本会被截短并标 cut；传 node_id 则只返回该节点的完整文本（保留换行）。")
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("node_id", prop("string", "可选：要读全文的节点 id，从最近一次界面里原样复制"))
                    })
                })
            })
        },
        buildJsonObject {
            put("type", "function")
            put("function", buildJsonObject {
                put("name", "ui.act")
                put("description", "在本应用界面上执行一个动作，等界面稳定后返回新界面。只接受节点列出的动作；全局动作（back、nav:<tab>）的 node_id 用 \"screen\"。")
                put("parameters", buildJsonObject {
                    put("type", "object")
                    put("properties", buildJsonObject {
                        put("node_id", prop("string", "最近一次界面里方括号中的节点 id，原样复制；全局动作用 \"screen\""))
                        put("action", prop("string", "节点列出的动作之一，如 click、setText、toggle、scroll、longPress，或全局的 back、nav:agents"))
                        put("value", prop("string", "setText 的文本、select 的选项值、scroll 的 up/down"))
                        put("wait_ms", prop("number", "等待界面稳定的毫秒数，缺省 2000"))
                    })
                    put("required", buildJsonArray { add("node_id"); add("action") })
                })
            })
        },
    )

    private fun prop(type: String, description: String) = buildJsonObject {
        put("type", type)
        put("description", description)
    }

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments.ifBlank { "{}" }) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        if (!H5UiBridge.isReady()) return "界面未就绪"
        if (!permissions.authorize(call.name, args.toString(), emit)) return "permission denied"
        return runCatching {
            when (call.name) {
                "ui.view" -> {
                    val nodeId = args.string("node_id")?.trim().orEmpty()
                    if (nodeId.isEmpty()) UiTreeText.render(H5UiBridge.tree(false))
                    else UiTreeText.renderText(H5UiBridge.text(nodeId, null))
                }
                "ui.act" -> {
                    val nodeId = args.string("node_id")?.trim().orEmpty()
                    val action = args.string("action")?.trim().orEmpty()
                    require(nodeId.isNotEmpty()) { "node_id 不能为空" }
                    require(action.isNotEmpty()) { "action 不能为空" }
                    val result = H5UiBridge.actAndSettle(
                        nodeId, action, args.string("value"),
                        args.long("wait_ms") ?: H5UiBridge.WAIT_DEFAULT_MS,
                    )
                    val done = "DONE: $action on $nodeId" +
                        if (result.settled) "" else " — 界面仍在变化，稍后可再 ui.view"
                    UiTreeText.render(result.tree, listOf(done))
                }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "error: ${it.message}" }
    }
}
