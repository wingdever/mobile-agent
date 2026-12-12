package com.wing.mobileagent.rpc

import com.wing.mobileagent.config.AppConfig
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.AgentCore
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.model.ProviderConfig
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.workspace.Workspace
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

class RpcRouter(
    private val core: AgentCore,
    private val providers: ProviderRegistry,
    private val workspace: Workspace,
    private val approvals: ApprovalBus,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json

    companion object {
        private const val MAX_READ = 200000

        private val ALLOWED_PARAMS = mapOf(
            "chat.send" to setOf("messages", "sessionId", "model"),
            "session.list" to setOf("workspace_id", "includeDeleted"),
            "message.list" to setOf("step_id"),
            "models.capabilities" to setOf("provider", "model"),
            "fs.read" to setOf("path"),
            "config.get" to emptySet(),
            "config.set" to setOf("payload"),
            "config.providers.get" to emptySet(),
            "config.providers.upsert" to setOf("payload"),
            "control.confirm" to setOf("confirmationId", "approved"),
        )
    }

    suspend fun handle(request: RpcRequest, emit: (RpcEvent) -> Unit): JsonObject {
        val params = request.params
        validate(request.fn, params)
        return when (request.fn) {
            AppConfig.CMD_CHAT_SEND -> core.chat(params, emit)
            AppConfig.CMD_SESSION_LIST -> core.listSessions()
            AppConfig.CMD_MESSAGE_LIST ->
                core.listMessages(params.long("step_id") ?: throw IllegalArgumentException("step_id 不能为空"))
            AppConfig.CMD_MODELS_CAPABILITIES ->
                core.modelCapabilities(params.string("provider"), params.string("model")!!)
            AppConfig.CMD_FS_READ -> fsRead(params, emit)
            AppConfig.CMD_CONFIG_GET -> buildJsonObject {}
            AppConfig.CMD_CONFIG_SET -> ok()
            AppConfig.CMD_CONFIG_PROVIDERS_GET -> buildJsonObject {
                put("providers", json.encodeToJsonElement(providers.list()))
            }
            AppConfig.CMD_CONFIG_PROVIDERS_UPSERT -> {
                val next = runCatching {
                    json.decodeFromJsonElement<List<ProviderConfig>>(params["payload"]!!)
                }.getOrElse { throw IllegalArgumentException("payload 必须是 provider 数组") }
                providers.save(next)
                ok()
            }
            AppConfig.CMD_CONTROL_CONFIRM -> {
                val id = params.string("confirmationId").orEmpty()
                val approved = params.string("approved")?.toBooleanStrictOrNull() ?: true
                buildJsonObject { put("ok", approvals.confirm(id, approved)) }
            }
            else -> throw IllegalArgumentException("未知命令: ${request.fn}")
        }
    }

    private fun validate(fn: String, params: JsonObject) {
        val allowed = ALLOWED_PARAMS[fn] ?: throw IllegalArgumentException("未知命令: $fn")
        val unknown = params.keys - allowed
        require(unknown.isEmpty()) { "未知参数: ${unknown.joinToString()}" }
        when (fn) {
            "chat.send" -> require(params["messages"] is JsonArray) { "messages 必须是数组" }
            "message.list" -> require(params["step_id"] != null) { "step_id 不能为空" }
            "models.capabilities" -> require(params["model"] != null) { "model 不能为空" }
            "fs.read" -> require(params["path"] != null) { "path 不能为空" }
            "config.providers.upsert" -> require(params["payload"] is JsonArray) { "payload 必须是 provider 数组" }
            "control.confirm" -> require(params["confirmationId"] != null) { "confirmationId 不能为空" }
        }
    }

    private suspend fun fsRead(params: JsonObject, emit: (RpcEvent) -> Unit): JsonObject {
        val path = params.string("path").orEmpty()
        val arguments = buildJsonObject { put("path", path) }.toString()
        if (!permissions.authorize("fs.read", arguments, emit)) throw SecurityException("permission denied: fs.read")
        val target = workspace.resolve(path)
        return buildJsonObject {
            put("path", path)
            put("isDirectory", target.isDirectory)
            if (target.isDirectory) {
                put("truncated", false)
                put("content", "")
            } else {
                val size = target.length()
                val text = target.readText()
                put("truncated", size > MAX_READ)
                put("content", if (text.length > MAX_READ) text.substring(0, MAX_READ) else text)
            }
        }
    }

    private fun ok(): JsonObject = buildJsonObject { put("ok", true) }
}
