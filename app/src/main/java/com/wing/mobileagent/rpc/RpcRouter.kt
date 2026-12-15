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
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.storage.StorageAccess
import com.wing.mobileagent.workspace.Workspace
import java.io.File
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
    private val externalStorage: StorageAccess,
    private val deviceStorage: DeviceStorage,
    private val filesDir: File,
    private val approvals: ApprovalBus,
    private val permissions: PermissionGate,
) {
    private val json = JsonCodec.json

    companion object {
        private const val MAX_READ = 200000

        private val ALLOWED_PARAMS = mapOf(
            "chat.send" to setOf("messages", "sessionId", "model", "effort", "search", "workspacePath"),
            "session.list" to setOf("workspace_id", "workspacePath", "includeDeleted"),
            "session.delete" to setOf("sessionId"),
            "message.list" to setOf("step_id"),
            "models.capabilities" to setOf("provider", "model"),
            "fs.read" to setOf("path"),
            "storage.access" to setOf("op", "path", "scope", "id"),
            "app.storage" to setOf("op", "path"),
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
            AppConfig.CMD_SESSION_LIST -> core.listSessions(params.string("workspacePath"))
            AppConfig.CMD_SESSION_DELETE ->
                core.deleteSession(params.long("sessionId") ?: throw IllegalArgumentException("sessionId 不能为空"))
            AppConfig.CMD_MESSAGE_LIST ->
                core.listMessages(params.long("step_id") ?: throw IllegalArgumentException("step_id 不能为空"))
            AppConfig.CMD_MODELS_CAPABILITIES ->
                core.modelCapabilities(params.string("provider"), params.string("model")!!)
            AppConfig.CMD_FS_READ -> fsRead(params, emit)
            AppConfig.CMD_STORAGE_ACCESS -> storageAccess(params)
            AppConfig.CMD_APP_STORAGE -> appStorage(params)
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
            "session.delete" -> require(params["sessionId"] != null) { "sessionId 不能为空" }
            "models.capabilities" -> require(params["model"] != null) { "model 不能为空" }
            "fs.read" -> require(params["path"] != null) { "path 不能为空" }
            "storage.access" -> {
                require(params["op"] != null) { "op 不能为空" }
                val op = params.string("op").orEmpty()
                when (op) {
                    "managed.activate", "managed.remove" ->
                        require(params["id"] != null) { "id 不能为空" }
                    "managed.add" -> require(params["path"] != null) { "path 不能为空" }
                }
            }
            "app.storage" -> require(params["op"] != null) { "op 不能为空" }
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
                val entries = workspace.list(path).map { entry ->
                    buildJsonObject {
                        put("name", entry.name)
                        put("isDirectory", entry.isDir)
                        put("size", entry.size)
                    }
                }
                put("entries", json.encodeToJsonElement(entries))
            } else {
                val size = target.length()
                val text = target.readText()
                put("truncated", size > MAX_READ)
                put("content", if (text.length > MAX_READ) text.substring(0, MAX_READ) else text)
            }
        }
    }

    private fun storageAccess(params: JsonObject): JsonObject {
        val op = params.string("op").orEmpty()
        val scope = params.string("scope").orEmpty().ifEmpty { "dedicated" }
        val path = params.string("path").orEmpty()
        val id = params.string("id").orEmpty()
        require(scope == "dedicated" || scope == "managed") { "未知 scope: $scope" }
        return when (op) {
            "status" -> when (scope) {
                "managed" -> buildJsonObject {
                    put("authorized", deviceStorage.isAuthorized())
                    put("entries", json.encodeToJsonElement(deviceStorage.entries().map { entry ->
                        buildJsonObject {
                            put("id", entry.id)
                            put("path", entry.path)
                            put("name", entry.name)
                        }
                    }))
                    put("activeId", deviceStorage.activeId())
                }
                else -> buildJsonObject {
                    put("authorized", externalStorage.isAuthorized())
                    put("rootName", externalStorage.rootName())
                }
            }
            "list" -> buildJsonObject {
                val items = when (scope) {
                    "managed" -> deviceStorage.list(path)
                    else -> externalStorage.list(path)
                }
                val entries = items.map { entry ->
                    buildJsonObject {
                        put("name", entry.name)
                        put("isDirectory", entry.isDir)
                        put("size", entry.size)
                    }
                }
                put("entries", json.encodeToJsonElement(entries))
            }
            "read" -> buildJsonObject {
                val (content, truncated) = when (scope) {
                    "managed" -> deviceStorage.readText(path) to deviceStorage.truncated
                    else -> externalStorage.readText(path) to externalStorage.truncated
                }
                put("content", content)
                put("truncated", truncated)
            }
            "import" -> {
                val name = path.substringAfterLast('/').substringAfterLast('\\')
                require(name.isNotBlank()) { "文件名不能为空" }
                val bytes = when (scope) {
                    "managed" -> deviceStorage.readBytes(path)
                    else -> externalStorage.readBytes(path)
                }
                workspace.import(name, bytes)
                ok()
            }
            "managed.browse" -> {
                val result = deviceStorage.browse(path)
                buildJsonObject {
                    put("root", result.root)
                    put("entries", json.encodeToJsonElement(result.entries.map { entry ->
                        buildJsonObject {
                            put("name", entry.name)
                            put("path", entry.path)
                            put("isDirectory", entry.isDirectory)
                        }
                    }))
                }
            }
            "managed.add" -> buildJsonObject {
                val entry = deviceStorage.add(path)
                put("id", entry.id)
                put("path", entry.path)
                put("name", entry.name)
            }
            "managed.activate" -> { deviceStorage.activate(id); ok() }
            "managed.remove" -> { deviceStorage.remove(id); ok() }
            "dedicated.reset" -> { externalStorage.revoke(); ok() }
            else -> throw IllegalArgumentException("未知 op: $op")
        }
    }

    private fun appStorage(params: JsonObject): JsonObject {
        val op = params.string("op").orEmpty()
        val relative = params.string("path").orEmpty()
        val root = filesDir.canonicalFile
        fun resolve(): File {
            val clean = relative.trim().trimStart('/').replace('\\', '/')
            val target = if (clean.isEmpty()) root else File(root, clean).canonicalFile
            if (target.path != root.path && !target.path.startsWith(root.path + File.separator)) {
                throw SecurityException("路径越界: $relative")
            }
            return target
        }
        return when (op) {
            "list" -> buildJsonObject {
                val target = resolve()
                val entries = (target.listFiles() ?: emptyArray())
                    .sortedWith(compareBy({ !it.isDirectory }, { it.name }))
                    .map { entry ->
                        buildJsonObject {
                            put("name", entry.name)
                            put("isDirectory", entry.isDirectory)
                            put("size", if (entry.isFile) entry.length() else 0L)
                        }
                    }
                put("entries", json.encodeToJsonElement(entries))
            }
            "read" -> buildJsonObject {
                val target = resolve()
                if (!target.isFile) throw IllegalArgumentException("不是文件: $relative")
                val size = target.length()
                val text = target.readText()
                put("content", if (text.length > MAX_READ) text.substring(0, MAX_READ) else text)
                put("truncated", size > MAX_READ)
            }
            else -> throw IllegalArgumentException("未知 op: $op")
        }
    }

    private fun ok(): JsonObject = buildJsonObject { put("ok", true) }
}
