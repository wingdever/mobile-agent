package com.wing.mobileagent.rpc

import com.wing.mobileagent.agents.AgentStudio
import com.wing.mobileagent.config.AppSettings
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.SessionTrash
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.AppConfig
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.AgentCore
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.data.NoteStore
import com.wing.mobileagent.data.RecordStore
import com.wing.mobileagent.data.VoiceStore
import com.wing.mobileagent.model.AsrClient
import com.wing.mobileagent.model.AsrProviderConfig
import com.wing.mobileagent.model.ProviderConfig
import com.wing.mobileagent.model.ProviderPresets
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.model.T9nProviderConfig
import com.wing.mobileagent.model.WebProviderConfig
import com.wing.mobileagent.memory.MemoryItem
import com.wing.mobileagent.memory.MemoryStore
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.storage.DeviceStorage
import com.wing.mobileagent.storage.StorageAccess
import com.wing.mobileagent.workspace.Workspace
import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.add
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

class RpcRouter(
    private val core: AgentCore,
    private val providers: ProviderRegistry,
    private val workspace: Workspace,
    private val externalStorage: StorageAccess,
    private val deviceStorage: DeviceStorage,
    private val noteStore: NoteStore,
    private val recordStore: RecordStore,
    private val voiceStore: VoiceStore,
    private val asrClient: AsrClient,
    private val filesDir: File,
    private val approvals: ApprovalBus,
    private val permissions: PermissionGate,
    private val profiles: ProfileRegistry,
    private val studio: AgentStudio,
    private val settings: AppSettings,
    private val trash: SessionTrash,
    private val memory: MemoryStore,
) {
    private val json = JsonCodec.json

    companion object {
        private const val MAX_READ = 200000

        internal val ALLOWED_PARAMS = mapOf(
            "chat.send" to setOf("messages", "sessionId", "model", "effort", "search", "workspacePath", "agent", "agentId", "uiCommands"),
            "agent.list" to emptySet(),
            "agent.get" to setOf("id"),
            "agent.save" to setOf("id", "name", "description", "instructions", "tools"),
            "agent.delete" to setOf("id"),
            "agent.tools" to emptySet(),
            "agent.draft" to setOf("request"),
            "ui.command" to setOf("text"),
            "asr.once" to setOf("audioPath"),
            "route.list" to setOf("sessionId"),
            "route.recent" to setOf("limit"),
            "trash.list" to emptySet(),
            "trash.restore" to setOf("sessionId"),
            "trash.purge" to setOf("sessionId"),
            "session.list" to setOf("workspace_id", "workspacePath", "includeDeleted"),
            "session.delete" to setOf("sessionId"),
            "session.rename" to setOf("sessionId", "title"),
            "message.list" to setOf("step_id"),
            "models.capabilities" to setOf("provider", "model"),
            "fs.read" to setOf("path"),
            "storage.access" to setOf("op", "path", "scope", "id"),
            "app.storage" to setOf("op", "path"),
            "config.get" to emptySet(),
            "config.set" to setOf("payload"),
            "config.providers.get" to setOf("type"),
            "config.providers.upsert" to setOf("type", "payload"),
            "config.providers.presets" to setOf("type"),
            "control.confirm" to setOf("confirmationId", "approved"),
            "memory.list" to emptySet(),
            "memory.add" to setOf("text"),
            "memory.update" to setOf("id", "text"),
            "memory.delete" to setOf("id"),
            "memory.clear" to emptySet(),
            "note.list" to emptySet(),
            "note.get" to setOf("id"),
            "note.delete" to setOf("id"),
            "note.create" to setOf("title", "description"),
            "note.update" to setOf("id", "title", "description"),
            "record.list" to emptySet(),
            "record.get" to setOf("id"),
            "record.add" to setOf("event"),
            "record.update" to setOf("id", "event"),
            "record.delete" to setOf("id"),
            "voice.create" to setOf("audioPath", "audioMime", "durationMs"),
            "voice.list" to emptySet(),
            "voice.get" to setOf("id"),
            "voice.transcribe" to setOf("id"),
            "voice.update" to setOf("id", "correctedText"),
            "voice.delete" to setOf("id"),
        )
    }

    suspend fun handle(request: RpcRequest, emit: (RpcEvent) -> Unit): JsonObject {
        val params = request.params
        validate(request.fn, params)
        return when (request.fn) {
            AppConfig.CMD_CHAT_SEND -> core.chat(params, emit)
            AppConfig.CMD_AGENT_LIST -> agentList()
            AppConfig.CMD_AGENT_GET -> studio.get(params.string("id").orEmpty())
            AppConfig.CMD_AGENT_SAVE -> studio.save(params)
            AppConfig.CMD_AGENT_DELETE -> studio.delete(params.string("id").orEmpty())
            AppConfig.CMD_AGENT_TOOLS -> studio.toolList()
            AppConfig.CMD_AGENT_DRAFT -> studio.draft(params.string("request").orEmpty())
            AppConfig.CMD_UI_COMMAND -> core.command(params.string("text").orEmpty(), emit)
            AppConfig.CMD_ASR_ONCE -> asrOnce(params)
            AppConfig.CMD_TRASH_LIST -> buildJsonObject {
                put("days", SessionTrash.TRASH_DAYS)
                put("sessions", buildJsonArray {
                    trash.list().forEach { s ->
                        add(buildJsonObject {
                            put("sessionId", s.id)
                            put("title", s.title)
                            put("agentId", ProfileRegistry.canonicalId(s.agentKind))
                            put("deletedAt", s.deletedAt ?: 0L)
                            put("expiresAt", trash.expiresAt(s.deletedAt ?: 0L))
                        })
                    }
                })
            }
            AppConfig.CMD_TRASH_RESTORE -> buildJsonObject {
                put("restored", trash.restore(listOf(params.long("sessionId") ?: throw IllegalArgumentException(tr("sessionId 不能为空", "sessionId is required")))))
            }
            AppConfig.CMD_TRASH_PURGE -> buildJsonObject {
                put("deleted", trash.purge(params.long("sessionId") ?: throw IllegalArgumentException(tr("sessionId 不能为空", "sessionId is required"))))
            }
            AppConfig.CMD_ROUTE_RECENT -> core.recentRoutes(params.long("limit")?.toInt() ?: 30)
            AppConfig.CMD_ROUTE_LIST -> core.listRoutes(
                params.long("sessionId") ?: throw IllegalArgumentException(tr("sessionId 不能为空", "sessionId is required"))
            )
            AppConfig.CMD_SESSION_LIST -> core.listSessions(params.string("workspacePath"))
            AppConfig.CMD_SESSION_DELETE ->
                core.deleteSession(params.long("sessionId") ?: throw IllegalArgumentException(tr("sessionId 不能为空", "sessionId is required")))
            AppConfig.CMD_SESSION_RENAME -> core.renameSession(
                params.long("sessionId") ?: throw IllegalArgumentException(tr("sessionId 不能为空", "sessionId is required")),
                params.string("title").orEmpty(),
            )
            AppConfig.CMD_MESSAGE_LIST ->
                core.listMessages(params.long("step_id") ?: throw IllegalArgumentException(tr("step_id 不能为空", "step_id is required")))
            AppConfig.CMD_MODELS_CAPABILITIES ->
                core.modelCapabilities(params.string("provider"), params.string("model")!!)
            AppConfig.CMD_FS_READ -> fsRead(params, emit)
            AppConfig.CMD_STORAGE_ACCESS -> storageAccess(params)
            AppConfig.CMD_APP_STORAGE -> appStorage(params)
            AppConfig.CMD_CONFIG_GET -> settings.get()
            AppConfig.CMD_CONFIG_SET -> settings.set(
                params["payload"] as? JsonObject ?: throw IllegalArgumentException(tr("payload 须为对象", "payload must be an object"))
            )
            AppConfig.CMD_CONFIG_PROVIDERS_GET -> {
                val type = params.string("type") ?: "llm"
                buildJsonObject {
                    put("type", type)
                    val list = when (type) {
                        "llm" -> json.encodeToJsonElement(providers.listLlm())
                        "asr" -> json.encodeToJsonElement(providers.listAsr())
                        "t9n" -> json.encodeToJsonElement(providers.listT9n())
                        "web" -> json.encodeToJsonElement(providers.listWeb())
                        else -> throw IllegalArgumentException(tr("未知 provider 类型: $type", "Unknown provider type: $type"))
                    }
                    put("providers", list)
                }
            }
            AppConfig.CMD_CONFIG_PROVIDERS_UPSERT -> {
                val type = params.string("type") ?: "llm"
                val payload = params["payload"] ?: JsonArray(emptyList())
                when (type) {
                    "llm" -> providers.saveLlm(
                        runCatching { json.decodeFromJsonElement<List<ProviderConfig>>(payload) }
                            .getOrElse { throw IllegalArgumentException(tr("payload 必须是 provider 数组", "payload must be an array of providers")) },
                    )
                    "asr" -> providers.saveAsr(
                        runCatching { json.decodeFromJsonElement<List<AsrProviderConfig>>(payload) }
                            .getOrElse { throw IllegalArgumentException(tr("payload 必须是 ASR provider 数组", "payload must be an array of ASR providers")) },
                    )
                    "t9n" -> providers.saveT9n(
                        runCatching { json.decodeFromJsonElement<List<T9nProviderConfig>>(payload) }
                            .getOrElse { throw IllegalArgumentException(tr("payload 必须是 T9N provider 数组", "payload must be an array of T9N providers")) },
                    )
                    "web" -> providers.saveWeb(
                        runCatching { json.decodeFromJsonElement<List<WebProviderConfig>>(payload) }
                            .getOrElse { throw IllegalArgumentException(tr("payload 必须是 WEB provider 数组", "payload must be an array of WEB providers")) },
                    )
                    else -> throw IllegalArgumentException(tr("未知 provider 类型: $type", "Unknown provider type: $type"))
                }
                ok()
            }
            AppConfig.CMD_CONFIG_PROVIDERS_PRESETS -> {
                val type = params.string("type") ?: throw IllegalArgumentException(tr("type 不能为空", "type is required"))
                require(type in setOf("llm", "asr", "t9n", "web")) { tr("未知 provider 类型: $type", "Unknown provider type: $type") }
                val list = ProviderPresets.forType(type).map { preset ->
                    buildJsonObject {
                        put("type", preset.type)
                        put("name", preset.name)
                        put("displayName", preset.displayName)
                        put("base_url", preset.base_url)
                        put("model", preset.model)
                        preset.language?.let { put("language", it) }
                    }
                }
                buildJsonObject { put("presets", json.encodeToJsonElement(list)) }
            }
            AppConfig.CMD_CONTROL_CONFIRM -> {
                val id = params.string("confirmationId").orEmpty()
                val approved = params.string("approved")?.toBooleanStrictOrNull() ?: true
                buildJsonObject { put("ok", approvals.confirm(id, approved)) }
            }
            "memory.list" -> memoryList()
            "memory.add" -> memoryItem(memory.add(params.string("text").orEmpty()))
            "memory.update" -> memoryItem(memory.update(memoryId(params), params.string("text").orEmpty()))
            "memory.delete" -> buildJsonObject { put("deleted", memory.delete(memoryId(params))) }
            "memory.clear" -> { memory.clear(); ok() }
            AppConfig.CMD_NOTE_LIST -> noteList()
            AppConfig.CMD_NOTE_GET -> noteGet(params)
            AppConfig.CMD_NOTE_DELETE -> noteDelete(params)
            AppConfig.CMD_NOTE_CREATE -> noteCreate(params)
            AppConfig.CMD_NOTE_UPDATE -> noteUpdate(params)
            AppConfig.CMD_RECORD_LIST -> recordList()
            AppConfig.CMD_RECORD_GET -> recordGet(params)
            AppConfig.CMD_RECORD_ADD -> recordAdd(params)
            AppConfig.CMD_RECORD_UPDATE -> recordUpdate(params)
            AppConfig.CMD_RECORD_DELETE -> recordDelete(params)
            AppConfig.CMD_VOICE_CREATE -> voiceCreate(params)
            AppConfig.CMD_VOICE_LIST -> voiceList()
            AppConfig.CMD_VOICE_GET -> voiceGet(params)
            AppConfig.CMD_VOICE_TRANSCRIBE -> voiceTranscribe(params)
            AppConfig.CMD_VOICE_UPDATE -> voiceUpdate(params)
            AppConfig.CMD_VOICE_DELETE -> voiceDelete(params)
            else -> throw IllegalArgumentException(tr("未知命令: ${request.fn}", "Unknown command: ${request.fn}"))
        }
    }

    private fun memoryId(params: JsonObject): Long =
        params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))

    private fun memoryItem(item: MemoryItem) = buildJsonObject {
        put("id", item.id)
        put("text", item.text)
        put("createdAt", item.createdAt)
        put("updatedAt", item.updatedAt)
    }

    private fun memoryList() = buildJsonObject {
        put("items", JsonArray(memory.list().map { memoryItem(it) }))
    }

    private fun validate(fn: String, params: JsonObject) {
        val allowed = ALLOWED_PARAMS[fn] ?: throw IllegalArgumentException(tr("未知命令: $fn", "Unknown command: $fn"))
        val unknown = params.keys - allowed
        require(unknown.isEmpty()) { tr("未知参数: ${unknown.joinToString()}", "Unknown parameters: ${unknown.joinToString()}") }
        when (fn) {
            "chat.send" -> require(params["messages"] is JsonArray) { tr("messages 必须是数组", "messages must be an array") }
            "message.list" -> require(params["step_id"] != null) { tr("step_id 不能为空", "step_id is required") }
            "session.delete", "session.rename" -> require(params["sessionId"] != null) { tr("sessionId 不能为空", "sessionId is required") }
            "session.rename" -> require(params["title"] != null) { tr("title 不能为空", "title is required") }
            "models.capabilities" -> require(params["model"] != null) { tr("model 不能为空", "model is required") }
            "fs.read" -> require(params["path"] != null) { tr("path 不能为空", "path is required") }
            "storage.access" -> {
                require(params["op"] != null) { tr("op 不能为空", "op is required") }
                val op = params.string("op").orEmpty()
                when (op) {
                    "managed.activate", "managed.remove" ->
                        require(params["id"] != null) { tr("id 不能为空", "id is required") }
                    "managed.add" -> require(params["path"] != null) { tr("path 不能为空", "path is required") }
                }
            }
            "app.storage" -> require(params["op"] != null) { tr("op 不能为空", "op is required") }
            "config.providers.upsert" -> {
                val type = params.string("type") ?: "llm"
                require(type in setOf("llm", "asr", "t9n", "web")) { tr("未知 provider 类型: $type", "Unknown provider type: $type") }
                require(params["payload"] is JsonArray) { tr("payload 必须是数组", "payload must be an array") }
            }
            "config.providers.presets" -> {
                val type = params.string("type") ?: throw IllegalArgumentException(tr("type 不能为空", "type is required"))
                require(type in setOf("llm", "asr", "t9n", "web")) { tr("未知 provider 类型: $type", "Unknown provider type: $type") }
            }
            "control.confirm" -> require(params["confirmationId"] != null) { tr("confirmationId 不能为空", "confirmationId is required") }
            "note.get", "note.delete", "note.update" -> require(params["id"] != null) { tr("id 不能为空", "id is required") }
            "note.create", "note.update" ->
                require(params.string("description")?.isNotBlank() == true) { tr("description 不能为空", "description is required") }
            "record.get", "record.update", "record.delete" ->
                require(params["id"] != null) { tr("id 不能为空", "id is required") }
            "record.add", "record.update" ->
                require(params.string("event")?.isNotBlank() == true) { tr("event 不能为空", "event is required") }
            "voice.create" -> {
                require(params.string("audioPath") != null) { tr("audioPath 不能为空", "audioPath is required") }
                require(params.string("audioMime") != null) { tr("audioMime 不能为空", "audioMime is required") }
                require(params["durationMs"] != null) { tr("durationMs 不能为空", "durationMs is required") }
            }
            "voice.get", "voice.transcribe", "voice.delete", "voice.update" ->
                require(params["id"] != null) { tr("id 不能为空", "id is required") }
            "voice.update" -> require(params["correctedText"] != null) { tr("correctedText 不能为空", "correctedText is required") }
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
        require(scope == "dedicated" || scope == "managed") { tr("未知 scope: $scope", "Unknown scope: $scope") }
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
                require(name.isNotBlank()) { tr("文件名不能为空", "File name cannot be empty") }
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
            else -> throw IllegalArgumentException(tr("未知 op: $op", "Unknown op: $op"))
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
                throw SecurityException(tr("路径越界: $relative", "Path outside the allowed folder: $relative"))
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
                if (!target.isFile) throw IllegalArgumentException(tr("不是文件: $relative", "Not a file: $relative"))
                val size = target.length()
                val text = target.readText()
                put("content", if (text.length > MAX_READ) text.substring(0, MAX_READ) else text)
                put("truncated", size > MAX_READ)
            }
            else -> throw IllegalArgumentException(tr("未知 op: $op", "Unknown op: $op"))
        }
    }

    private suspend fun noteList(): JsonObject {
        val notes = noteStore.list().map { note ->
            buildJsonObject {
                put("id", note.id)
                put("title", note.title)
                put("description", note.description)
                put("createdAt", note.createdAt)
                put("updatedAt", note.updatedAt)
            }
        }
        return buildJsonObject { put("notes", json.encodeToJsonElement(notes)) }
    }

    private suspend fun noteGet(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
        val note = noteStore.get(id) ?: throw IllegalArgumentException(tr("笔记不存在: $id", "No such note: $id"))
        return buildJsonObject {
            put("note", buildJsonObject {
                put("id", note.id)
                put("title", note.title)
                put("description", note.description)
                put("createdAt", note.createdAt)
                put("updatedAt", note.updatedAt)
            })
        }
    }

    private suspend fun noteDelete(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
        if (!noteStore.delete(id)) throw IllegalArgumentException(tr("笔记不存在: $id", "No such note: $id"))
        return ok()
    }

    private suspend fun noteCreate(params: JsonObject): JsonObject {
        val title = params.string("title")?.takeIf { it.isNotBlank() } ?: tr("未命名记忆", "Untitled idea")
        val description = params.string("description")!!.trim()
        val id = noteStore.create(title, description)
        return buildJsonObject { put("id", id) }
    }

    private suspend fun noteUpdate(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
        val title = params.string("title")?.takeIf { it.isNotBlank() } ?: tr("未命名记忆", "Untitled idea")
        val description = params.string("description")!!.trim()
        if (!noteStore.update(id, title, description)) throw IllegalArgumentException(tr("笔记不存在: $id", "No such note: $id"))
        return ok()
    }

    private fun recordJson(record: com.wing.mobileagent.data.RecordEntity): JsonObject =
        buildJsonObject {
            put("id", record.id)
            put("time", record.time)
            put("event", record.event)
        }

    private suspend fun recordList(): JsonObject {
        val records = recordStore.list().map { recordJson(it) }
        return buildJsonObject { put("records", json.encodeToJsonElement(records)) }
    }

    private suspend fun recordGet(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
        val record = recordStore.get(id) ?: throw IllegalArgumentException(tr("记录不存在: $id", "No such journal entry: $id"))
        return buildJsonObject { put("record", recordJson(record)) }
    }

    private suspend fun recordDelete(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
        if (!recordStore.delete(id)) throw IllegalArgumentException(tr("记录不存在: $id", "No such journal entry: $id"))
        return ok()
    }

    private suspend fun recordAdd(params: JsonObject): JsonObject {
        val event = params.string("event")?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException(tr("event 不能为空", "event is required"))
        val id = recordStore.add(event.trim())
        return buildJsonObject { put("id", id) }
    }

    private suspend fun recordUpdate(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
        val event = params.string("event")?.takeIf { it.isNotBlank() }
            ?: throw IllegalArgumentException(tr("event 不能为空", "event is required"))
        if (!recordStore.update(id, event.trim())) throw IllegalArgumentException(tr("记录不存在: $id", "No such journal entry: $id"))
        return ok()
    }

    private fun voiceRecordJson(record: com.wing.mobileagent.data.VoiceRecordEntity): JsonObject =
        buildJsonObject {
            put("id", record.id)
            put("audioPath", record.audioPath)
            put("audioMime", record.audioMime)
            put("durationMs", record.durationMs)
            put("rawText", record.rawText)
            put("correctedText", record.correctedText)
            put("status", record.status)
            put("createdAt", record.createdAt)
            put("updatedAt", record.updatedAt)
            record.error?.let { put("error", it) }
        }

    private suspend fun voiceCreate(params: JsonObject): JsonObject {
        val audioPath = params.string("audioPath")!!
        val audioMime = params.string("audioMime")!!
        val durationMs = params.long("durationMs") ?: throw IllegalArgumentException(tr("durationMs 非法", "invalid durationMs"))
        val id = voiceStore.create(audioPath, audioMime, durationMs)
        return voiceRecordJson(voiceStore.get(id)!!)
    }

    private suspend fun voiceList(): JsonObject {
        val records = voiceStore.list().map { voiceRecordJson(it) }
        return buildJsonObject { put("records", json.encodeToJsonElement(records)) }
    }

    private suspend fun voiceGet(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 非法", "invalid id"))
        val record = voiceStore.get(id) ?: throw IllegalArgumentException(tr("录音不存在: $id", "No such recording: $id"))
        return buildJsonObject { put("record", voiceRecordJson(record)) }
    }

    /**
     * Transcribe a fresh recording without keeping it (voice commands). The
     * audio is deleted afterwards; a file a voice record refers to is refused,
     * so this can never remove a saved recording.
     */
    private suspend fun asrOnce(params: JsonObject): JsonObject {
        val path = params.string("audioPath")?.trim().orEmpty()
        require(path.isNotEmpty()) { tr("audioPath 不能为空", "audioPath is required") }
        val audio = voiceStore.resolveAudio(path)
        // Compare resolved files: "/x.m4a" or "a/../x.m4a" must not reach a saved recording.
        require(voiceStore.list().none { runCatching { voiceStore.resolveAudio(it.audioPath) }.getOrNull() == audio }) {
            tr("该录音已保存，不能用于一次性转写", "This recording is saved; it cannot be used for a one-off transcription")
        }
        require(audio.isFile) { tr("音频文件不存在: $path", "Audio file not found: $path") }
        try {
            return buildJsonObject { put("text", asrClient.transcribe(providers.resolveAsr(null), audio).trim()) }
        } finally {
            audio.delete()
        }
    }

    private suspend fun voiceTranscribe(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 非法", "invalid id"))
        val record = voiceStore.get(id) ?: throw IllegalArgumentException(tr("录音不存在: $id", "No such recording: $id"))
        val text = runCatching {
            val target = providers.resolveAsr(null)
            val audio = voiceStore.resolveAudio(record.audioPath)
            require(audio.exists()) { tr("音频文件不存在: ${record.audioPath}", "Audio file not found: ${record.audioPath}") }
            asrClient.transcribe(target, audio)
        }.getOrElse { e ->
            voiceStore.markError(id, e.message ?: e::class.java.simpleName)
            return voiceRecordJson(voiceStore.get(id)!!)
        }
        voiceStore.markTranscribed(id, text)
        return voiceRecordJson(voiceStore.get(id)!!)
    }

    private suspend fun voiceUpdate(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 非法", "invalid id"))
        val correctedText = params.string("correctedText")!!
        if (!voiceStore.updateCorrected(id, correctedText)) throw IllegalArgumentException(tr("录音不存在: $id", "No such recording: $id"))
        return voiceRecordJson(voiceStore.get(id)!!)
    }

    private suspend fun voiceDelete(params: JsonObject): JsonObject {
        val id = params.long("id") ?: throw IllegalArgumentException(tr("id 非法", "invalid id"))
        if (!voiceStore.delete(id)) throw IllegalArgumentException(tr("录音不存在: $id", "No such recording: $id"))
        return ok()
    }

    // 名称与 agent 的 agent.list 一致；main 排在首位。
    private fun agentList(): JsonObject = buildJsonObject {
        put("agents", json.encodeToJsonElement(profiles.list().filterNot { it.hidden }.map { profile ->
            buildJsonObject {
                put("id", profile.id)
                put("name", profile.name)
                put("description", profile.description)
                put("tools", json.encodeToJsonElement(profile.tools))
            }
        }))
    }

    private fun ok(): JsonObject = buildJsonObject { put("ok", true) }
}
