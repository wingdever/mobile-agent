package com.wing.mobileagent.tools

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.devicelink.H5UiBridge
import com.wing.mobileagent.devicelink.UiTreeText
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject

/**
 * The app's own UI as tools for its own model: the same named tree and
 * semantic actions device-link offers the desktop. Protected nodes (tool
 * approval) and secret values stay out of reach exactly as they do there.
 */
class UiTools(private val permissions: PermissionGate) {
    private val json = JsonCodec.json

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments.ifBlank { "{}" }) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        if (!H5UiBridge.isReady()) return tr("界面未就绪", "The screen is not ready")
        if (!permissions.authorize(call.name, args.toString(), emit)) return "permission denied"
        return runCatching {
            when (call.name) {
                "ui_view" -> {
                    val nodeId = args.string("node_id")?.trim().orEmpty()
                    if (nodeId.isEmpty()) UiTreeText.render(H5UiBridge.tree(false))
                    else UiTreeText.renderText(H5UiBridge.text(nodeId, null))
                }
                "ui_act" -> {
                    val nodeId = args.string("node_id")?.trim().orEmpty()
                    val action = args.string("action")?.trim().orEmpty()
                    require(nodeId.isNotEmpty()) { tr("node_id 不能为空", "node_id is required") }
                    require(action.isNotEmpty()) { tr("action 不能为空", "action is required") }
                    val result = H5UiBridge.actAndSettle(
                        nodeId, action, args.string("value"),
                        args.long("wait_ms") ?: H5UiBridge.WAIT_DEFAULT_MS,
                    )
                    val done = "DONE: $action on $nodeId" +
                        if (result.settled) "" else tr(" — 界面仍在变化，稍后可再 ui_view", " — the screen was still changing; call ui_view again later")
                    UiTreeText.render(result.tree, listOf(done))
                }
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "error: ${it.message}" }
    }
}
