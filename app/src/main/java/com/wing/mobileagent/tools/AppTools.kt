package com.wing.mobileagent.tools

import com.wing.mobileagent.agents.AgentStudio
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.AppSettings
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.string
import com.wing.mobileagent.data.AgentDao
import com.wing.mobileagent.data.SessionEntity
import com.wing.mobileagent.data.SessionTrash
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.CurrentSession
import com.wing.mobileagent.policy.PermissionGate
import kotlin.coroutines.coroutineContext
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The app manager's tools (app.*): settings, agents, conversations and a
 * storage overview, called directly instead of through the screen.
 *
 * Safety: reads are plain; every change goes through the permission gate with
 * a readable summary (bulk actions list the titles they touch). Conversations
 * go to the 回收站, never away for good. The manager cannot edit itself or the
 * UI assistant, nor hand app.* / ui.* tools to any agent: only the user can,
 * in the agent editor. API keys and security switches are not reachable here.
 */
class AppTools(
    private val dao: AgentDao,
    private val trash: SessionTrash,
    private val settings: AppSettings,
    private val profiles: ProfileRegistry,
    private val studio: () -> AgentStudio,
    private val filesDir: File,
    private val databaseFile: File,
    private val permissions: PermissionGate,
    /** The user guide (assets/docs/app-guide.md), for app_guide. */
    private val guide: () -> String,
) {
    companion object {
        /** Agents that run or manage the app: not editable by an agent. */
        val PROTECTED_AGENTS = setOf("manager", "operator")
        /** Tool groups only the user may grant. */
        private val PRIVILEGED_PREFIXES = listOf("app_", "ui_")
        private const val LIST_DEFAULT = 50
        private const val LIST_MAX = 200
        private const val PREVIEW_TITLES = 20

        /** What each setting means, for the model and the approval text. */
        private val SETTING_LABELS get() = mapOf(
            "chat.newAgent" to tr("新对话的第一条消息交给谁：auto=自动选择（先路由），main=直接用「对话」", "Who gets the first message of a new chat: auto = choose automatically (route first), main = always \"Chat\""),
            "uiAssistant.fab" to tr("是否显示界面助手悬浮按钮：true/false", "Show the UI Assistant floating button: true/false"),
            "uiAssistant.tap" to tr("轻点悬浮按钮：sheet=打开指令面板，listen=直接开始听", "Tapping the floating button: sheet = open the command panel, listen = start listening right away"),
            "uiAssistant.side" to tr("悬浮按钮停靠：left/right", "Floating button side: left/right"),
            "uiAssistant.y" to tr("悬浮按钮纵向位置 0–1（0 为顶部）；null 恢复默认", "Floating button height 0–1 (0 is the top); null resets it"),
        )
    }

    private val json = JsonCodec.json

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments.ifBlank { "{}" }) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        return runCatching {
            val (display, warning) = approvalText(call.name, args)
            if (!permissions.authorize(call.name, args.toString(), emit, display, warning)) return "permission denied"
            when (call.name) {
                "app_guide" -> guideText()
                "app_settings_get" -> settingsText()
                "app_settings_set" -> setSetting(args)
                "app_agents_list" -> agentsText()
                "app_agents_get" -> studio().get(requireId(args)).toString()
                "app_agents_save" -> saveAgent(args)
                "app_agents_delete" -> {
                    val id = guardAgent(requireId(args))
                    val result = studio().delete(id)
                    if (result["restoredBuiltin"]?.jsonPrimitive?.content == "true") tr("ok, 已恢复内置版本：$id", "ok, restored the built-in version: $id") else tr("ok, 已删除：$id", "ok, deleted: $id")
                }
                "app_sessions_list" -> sessionsText(args)
                "app_sessions_rename" -> {
                    val session = liveSession(args.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required")))
                    val title = args.string("title")?.trim()?.takeIf { it.isNotEmpty() }
                        ?: throw IllegalArgumentException(tr("title 不能为空", "title is required"))
                    dao.updateSession(session.copy(title = title.take(80)))
                    "ok"
                }
                "app_sessions_trash" -> {
                    val current = coroutineContext[CurrentSession]?.id
                    require(current == null || current !in idList(args)) {
                        tr("不能把正在进行的这个对话移到回收站；请先结束本对话，再在其他对话里处理", "Cannot move the chat in progress to the trash; finish this chat, then do it from another one")
                    }
                    val sessions = idList(args).map { liveSession(it) }
                    tr("ok, 已移到回收站 ${trash.trash(sessions.map { it.id })} 个对话；${SessionTrash.TRASH_DAYS} 天内可恢复", "ok, moved ${trash.trash(sessions.map { it.id })} chats to the trash; they can be restored within ${SessionTrash.TRASH_DAYS} days")
                }
                "app_sessions_restore" -> tr("ok, 已恢复 ${trash.restore(idList(args))} 个对话", "ok, restored ${trash.restore(idList(args))} chats")
                "app_trash_list" -> trashText()
                "app_storage" -> storageText()
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "error: ${it.message}" }
    }

    // ---- approval text: what the user is asked to allow ----

    private suspend fun approvalText(name: String, args: JsonObject): Pair<String?, String?> = when (name) {
        "app_settings_set" -> {
            val key = "${args.string("group")}.${args.string("key")}"
            val value = args.string("value")
            tr("将修改设置 $key 为 $value", "Will set $key to $value") +
                (SETTING_LABELS[key]?.let { tr("\n（$it）", "\n($it)") } ?: "") to null
        }
        "app_agents_save" -> {
            val id = args.string("id")?.takeIf { it.isNotBlank() }
            val name = args.string("name") ?: id?.let { runCatching { profiles.get(it).name }.getOrNull() } ?: "?"
            val tools = (args["tools"] as? JsonArray)?.joinToString(tr("、", ", ")) { it.jsonPrimitive.content }
            (if (id == null) tr("将新建智能体「$name」", "Will create agent \"$name\"") else tr("将修改智能体「$name」($id)", "Will change agent \"$name\" ($id)")) +
                (tools?.let { t -> tr("\n工具：${t.ifEmpty { "无" }}", "\nTools: ${t.ifEmpty { "none" }}") } ?: "") to null
        }
        "app_agents_delete" -> {
            val id = args.string("id").orEmpty()
            val name = runCatching { profiles.get(id).name }.getOrDefault(id)
            tr("将删除智能体「$name」($id)；若为内置智能体，则恢复为默认版本", "Will delete agent \"$name\" ($id); a built-in agent goes back to its default version") to tr("用户创建的智能体删除后不可恢复；已有对话不受影响。", "An agent you created cannot be recovered once deleted; existing chats are not affected.")
        }
        "app_sessions_rename" -> {
            val id = args.long("id")
            val old = id?.let { dao.getSession(it)?.title } ?: "?"
            val title = args.string("title")
            tr("将把对话「$old」重命名为「$title」", "Will rename chat \"$old\" to \"$title\"") to null
        }
        "app_sessions_trash" -> {
            val sessions = runCatching { idList(args) }.getOrDefault(emptyList()).mapNotNull { dao.getSession(it) }
            val shown = sessions.take(PREVIEW_TITLES).joinToString("\n") { "· ${it.title}" }
            val more = if (sessions.size > PREVIEW_TITLES) tr("\n…等共 ${sessions.size} 个", "\n… ${sessions.size} in all") else ""
            tr("将把 ${sessions.size} 个对话移到回收站：\n$shown$more", "Will move ${sessions.size} chats to the trash:\n$shown$more") to
                tr("${SessionTrash.TRASH_DAYS} 天内可在 设置 › 回收站 恢复，之后自动清除。", "They can be restored under Settings › Trash for ${SessionTrash.TRASH_DAYS} days, then are deleted.")
        }
        else -> null to null
    }

    // ---- settings ----

    private fun settingsText(): String = buildString {
        val current = settings.get()
        AppSettings.SPECS.forEach { (group, keys) ->
            val values = current[group] as? JsonObject
            keys.keys.forEach { key ->
                append("$group.$key = ${values?.get(key) ?: "null"}")
                SETTING_LABELS["$group.$key"]?.let { append("  # ").append(it) }
                append('\n')
            }
        }
        append(tr("（主题、字号等界面外观由页面自身保存，不在此处；API Key、设备连接与对外服务只能由用户在设置里操作。）", "(Theme, text size and other looks are kept by the page itself, not here; API keys, device connections and serving can only be changed by the user in Settings.)"))
    }

    private fun setSetting(args: JsonObject): String {
        val group = args.string("group")?.trim().orEmpty()
        val key = args.string("key")?.trim().orEmpty()
        val raw = args["value"] ?: throw IllegalArgumentException(tr("value 不能为空", "value is required"))
        val value: JsonElement = when {
            raw is JsonPrimitive && !raw.isString -> raw
            raw is JsonPrimitive -> parseValue(raw.content)
            raw is JsonNull -> JsonNull
            else -> throw IllegalArgumentException(tr("value 须为单个值", "value must be a single value"))
        }
        settings.set(buildJsonObject { put(group, buildJsonObject { put(key, value) }) })
        return "ok, $group.$key = $value"
    }

    private fun parseValue(text: String): JsonElement = when (val t = text.trim()) {
        "null", "default" -> JsonNull
        "true" -> JsonPrimitive(true)
        "false" -> JsonPrimitive(false)
        else -> t.toDoubleOrNull()?.let { JsonPrimitive(it) } ?: JsonPrimitive(t)
    }

    // ---- agents ----

    // The static guide plus the live agent roster (internal ones included:
    // users meet the UI assistant and the manager too).
    private fun guideText(): String = buildString {
        append(guide().trim())
        append(tr("\n\n## 当前全部智能体（id：名称 — 用途）\n", "\n\n## All current agents (id: name — purpose)\n"))
        profiles.list().forEach { p ->
            append("- ").append(p.id).append(tr("：", ": ")).append(p.name)
            if (p.description.isNotBlank()) append(" — ").append(p.description)
            append('\n')
        }
    }.trimEnd()

    private fun agentsText(): String = buildString {
        append("id\tname\tdescription\ttools\tbuiltin\tcustomized\n")
        profiles.list().filterNot { it.hidden }.forEach { p ->
            val info = studio().get(p.id)
            append("${p.id}\t${p.name}\t${p.description}\t${p.tools.joinToString(",")}\t")
            append("${info["builtin"]}\t${info["custom"]}\n")
        }
        append(tr("可用工具：", "Available tools: "))
        append(studio().toolList()["tools"].let { it as JsonArray }.joinToString(", ") {
            (it as JsonObject)["name"]!!.jsonPrimitive.content
        })
    }.trimEnd()

    private fun saveAgent(args: JsonObject): String {
        val id = args.string("id")?.trim()?.takeIf { it.isNotEmpty() }?.let { guardAgent(it) }
        val existing = id?.let { runCatching { studio().get(it) }.getOrNull() }
        val tools = (args["tools"] as? JsonArray)?.map { it.jsonPrimitive.content.trim() }
            ?: (existing?.get("tools") as? JsonArray)?.map { it.jsonPrimitive.content }
            ?: emptyList()
        val privileged = tools.filter { tool -> PRIVILEGED_PREFIXES.any { tool.startsWith(it) } }
        val previous = (existing?.get("tools") as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty()
        val added = privileged.filterNot { it in previous }
        require(added.isEmpty()) { tr("不能通过管家授予 ${added.joinToString()}：请用户在智能体编辑页自行添加", "The App Manager cannot grant ${added.joinToString()}; ask the user to add them in the agent editor") }
        val params = buildJsonObject {
            id?.let { put("id", it) }
            put("name", args.string("name") ?: existing?.string("name") ?: throw IllegalArgumentException(tr("新建时 name 不能为空", "name is required for a new agent")))
            put("description", args.string("description") ?: existing?.string("description").orEmpty())
            put("instructions", args.string("instructions") ?: existing?.string("instructions").orEmpty())
            put("tools", buildJsonArray { tools.forEach { add(it) } })
        }
        val saved = studio().save(params)["id"]!!.jsonPrimitive.content
        return tr("ok, 已保存智能体 $saved（对新对话生效）", "ok, saved agent $saved (applies to new chats)")
    }

    private fun guardAgent(id: String): String {
        require(id !in PROTECTED_AGENTS) { tr("智能体 $id 负责管理本应用，只能由用户在编辑页修改", "Agent $id manages this app; only the user can change it, in the agent editor") }
        return id
    }

    // ---- conversations ----

    private suspend fun sessionsText(args: JsonObject): String {
        val query = args.string("query")?.trim().orEmpty()
        val agent = args.string("agent")?.trim()?.takeIf { it.isNotEmpty() }?.let { ProfileRegistry.canonicalId(it) }
        val olderThan = args.long("older_than_days")
        val limit = (args.long("limit") ?: LIST_DEFAULT.toLong()).toInt().coerceIn(1, LIST_MAX)
        val now = System.currentTimeMillis()
        val matches = dao.listSessions().filter { s ->
            (query.isEmpty() || s.title.contains(query, ignoreCase = true)) &&
                (agent == null || ProfileRegistry.canonicalId(s.agentKind) == agent) &&
                (olderThan == null || now - s.updatedAt > olderThan * 24 * 60 * 60 * 1000)
        }
        if (matches.isEmpty()) return tr("没有符合条件的对话", "No chats match")
        return buildString {
            append(tr("共 ${matches.size} 个对话", "${matches.size} chats"))
            if (matches.size > limit) append(tr("，显示最近 $limit 个", ", showing the latest $limit"))
            append("\nid\ttitle\tagent\tupdatedAt\n")
            matches.take(limit).forEach { append("${it.id}\t${it.title}\t${agentName(it)}\t${time(it.updatedAt)}\n") }
        }.trimEnd()
    }

    private suspend fun trashText(): String = trash.list().let { items ->
        if (items.isEmpty()) tr("回收站是空的", "The trash is empty") else buildString {
            append(tr("id\ttitle\tagent\t移入时间\t自动清除时间\n", "id\ttitle\tagent\ttrashed at\tdeleted at\n"))
            items.forEach { s ->
                val at = s.deletedAt ?: 0
                append("${s.id}\t${s.title}\t${agentName(s)}\t${time(at)}\t${time(trash.expiresAt(at))}\n")
            }
        }.trimEnd()
    }

    private suspend fun liveSession(id: Long): SessionEntity {
        val session = dao.getSession(id) ?: throw IllegalArgumentException(tr("对话不存在: $id", "No such chat: $id"))
        require(session.deletedAt == null) { tr("对话 $id 已在回收站中", "Chat $id is already in the trash") }
        return session
    }

    private fun idList(args: JsonObject): List<Long> {
        val ids = (args["ids"] as? JsonArray)?.map {
            it.jsonPrimitive.longOrNull ?: it.jsonPrimitive.content.trim().toLongOrNull()
                ?: throw IllegalArgumentException(tr("非法 id: $it", "invalid id: $it"))
        } ?: throw IllegalArgumentException(tr("ids 须为 id 列表", "ids must be a list of ids"))
        require(ids.isNotEmpty()) { tr("ids 不能为空", "ids cannot be empty") }
        require(ids.size <= LIST_MAX) { tr("一次最多 $LIST_MAX 个", "At most $LIST_MAX at a time") }
        return ids.distinct()
    }

    private fun agentName(s: SessionEntity): String {
        val id = ProfileRegistry.canonicalId(s.agentKind)
        return runCatching { profiles.get(id).name }.getOrDefault(id)
    }

    // ---- storage ----

    private suspend fun storageText(): String {
        val sessions = dao.listSessions()
        val trashed = trash.list()
        val dbBytes = listOf("", "-wal", "-shm").sumOf { File(databaseFile.path + it).let { f -> if (f.isFile) f.length() else 0L } }
        val dirs = listOf("voices" to tr("语音录音", "voice recordings"), "agents" to tr("自定义智能体", "custom agents"), "workspaces" to tr("应用工作区", "app workspace"), "providers" to tr("模型配置", "model settings"))
        return buildString {
            append(tr("对话：${sessions.size} 个（回收站另有 ${trashed.size} 个）\n", "Chats: ${sessions.size} (plus ${trashed.size} in the trash)\n"))
            append(tr("灵感记忆：${dao.listNotes().size} 条；日常记录：${dao.listRecords().size} 条；语音记录：${dao.listVoiceRecords().size} 条\n", "Ideas: ${dao.listNotes().size}; journal entries: ${dao.listRecords().size}; voice notes: ${dao.listVoiceRecords().size}\n"))
            append(tr("数据库：${size(dbBytes)}\n", "Database: ${size(dbBytes)}\n"))
            dirs.forEach { (dir, label) -> append("$label（$dir/）：${size(folderSize(File(filesDir, dir)))}\n") }
            append(tr("应用私有目录合计：${size(folderSize(filesDir) + dbBytes)}", "App private storage in all: ${size(folderSize(filesDir) + dbBytes)}"))
        }
    }

    private fun folderSize(dir: File): Long =
        if (!dir.exists()) 0L else dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun size(bytes: Long): String = when {
        bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
        bytes >= 1L shl 20 -> "%.1f MB".format(bytes / (1L shl 20).toDouble())
        bytes >= 1L shl 10 -> "%.1f KB".format(bytes / (1L shl 10).toDouble())
        else -> "$bytes B"
    }

    private fun time(ms: Long): String = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ms))

    // ---- spec helpers ----

    private fun requireId(args: JsonObject) = args.string("id")?.trim()?.takeIf { it.isNotEmpty() }
        ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let {
        it.longOrNull ?: it.content.trim().toDoubleOrNull()?.toLong()
    }
}
