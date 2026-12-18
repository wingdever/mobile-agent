package com.wing.mobileagent.tools

import com.wing.mobileagent.agents.AgentStudio
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.config.AppSettings
import com.wing.mobileagent.config.JsonCodec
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
    /** The user guide (assets/docs/app-guide.md), for app.guide. */
    private val guide: () -> String,
) {
    companion object {
        /** Agents that run or manage the app: not editable by an agent. */
        val PROTECTED_AGENTS = setOf("manager", "operator")
        /** Tool groups only the user may grant. */
        private val PRIVILEGED_PREFIXES = listOf("app.", "ui.")
        private const val LIST_DEFAULT = 50
        private const val LIST_MAX = 200
        private const val PREVIEW_TITLES = 20

        /** What each setting means, for the model and the approval text. */
        private val SETTING_LABELS = mapOf(
            "chat.newAgent" to "新对话的第一条消息交给谁：auto=自动选择（先路由），main=直接用「对话」",
            "uiAssistant.fab" to "是否显示界面助手悬浮按钮：true/false",
            "uiAssistant.tap" to "轻点悬浮按钮：sheet=打开指令面板，listen=直接开始听",
            "uiAssistant.side" to "悬浮按钮停靠：left/right",
            "uiAssistant.y" to "悬浮按钮纵向位置 0–1（0 为顶部）；null 恢复默认",
        )
    }

    private val json = JsonCodec.json

    fun specs(): List<JsonObject> = listOf(
        spec("app.guide", "本应用的使用指南：有哪些页面与功能、怎么用、设置在哪，附当前全部智能体及其用途。用户问本应用怎么用、有什么功能时先读它"),
        spec("app.settings.get", "读取本应用全部设置：当前值、含义与可选值"),
        spec("app.settings.set", "修改一项应用设置（需用户确认）",
            "group" to str("设置组，如 chat、uiAssistant"),
            "key" to str("设置项，如 newAgent"),
            "value" to str("新值：true/false、数字、可选值之一；null 恢复默认"),
            required = listOf("group", "key", "value")),
        spec("app.agents.list", "列出全部智能体：id、名称、用途、工具，及是否内置/已被用户修改"),
        spec("app.agents.get", "读取一个智能体的完整配置（含指令）",
            "id" to str("智能体 id"), required = listOf("id")),
        spec("app.agents.save", "新建或修改一个智能体（需用户确认）。不传 id 为新建；传 id 为修改，未给出的字段保持不变",
            "id" to str("要修改的智能体 id；新建时省略"),
            "name" to str("名称，24 字以内"),
            "description" to str("用途，一句话；自动选择据此分配消息"),
            "instructions" to str("系统指令"),
            "tools" to strArray("工具名列表，取自 app.agents.list 中已有工具"),
            required = emptyList()),
        spec("app.agents.delete", "删除用户创建的智能体，或把被修改过的内置智能体恢复默认（需用户确认）",
            "id" to str("智能体 id"), required = listOf("id")),
        spec("app.sessions.list", "列出对话（不含回收站）：id、标题、智能体、最近更新时间。可按标题关键词、智能体、多少天未更新筛选",
            "query" to str("标题包含的关键词"),
            "agent" to str("智能体 id，如 translator；main 为通用对话"),
            "older_than_days" to num("只列出超过这么多天未更新的对话"),
            "limit" to num("最多返回条数，缺省 $LIST_DEFAULT"),
            required = emptyList()),
        spec("app.sessions.rename", "重命名一个对话（需用户确认）",
            "id" to num("对话 id"), "title" to str("新标题"), required = listOf("id", "title")),
        spec("app.sessions.trash", "把对话移到回收站（需用户确认）；${SessionTrash.TRASH_DAYS} 天内可在 设置 › 回收站 恢复",
            "ids" to numArray("对话 id 列表，取自 app.sessions.list"), required = listOf("ids")),
        spec("app.sessions.restore", "把回收站里的对话恢复",
            "ids" to numArray("对话 id 列表，取自 app.trash.list"), required = listOf("ids")),
        spec("app.trash.list", "列出回收站里的对话及其自动清除时间"),
        spec("app.storage", "本应用的存储占用与数据条数：对话、笔记、记录、语音、智能体、数据库与各目录大小"),
    )

    suspend fun execute(call: ToolCall, emit: (RpcEvent) -> Unit): String {
        val args = runCatching { json.parseToJsonElement(call.arguments.ifBlank { "{}" }) }
            .getOrNull() as? JsonObject ?: return "invalid arguments"
        return runCatching {
            val (display, warning) = approvalText(call.name, args)
            if (!permissions.authorize(call.name, args.toString(), emit, display, warning)) return "permission denied"
            when (call.name) {
                "app.guide" -> guideText()
                "app.settings.get" -> settingsText()
                "app.settings.set" -> setSetting(args)
                "app.agents.list" -> agentsText()
                "app.agents.get" -> studio().get(requireId(args)).toString()
                "app.agents.save" -> saveAgent(args)
                "app.agents.delete" -> {
                    val id = guardAgent(requireId(args))
                    val result = studio().delete(id)
                    if (result["restoredBuiltin"]?.jsonPrimitive?.content == "true") "ok, 已恢复内置版本：$id" else "ok, 已删除：$id"
                }
                "app.sessions.list" -> sessionsText(args)
                "app.sessions.rename" -> {
                    val session = liveSession(args.long("id") ?: throw IllegalArgumentException("id 不能为空"))
                    val title = args.string("title")?.trim()?.takeIf { it.isNotEmpty() }
                        ?: throw IllegalArgumentException("title 不能为空")
                    dao.updateSession(session.copy(title = title.take(80)))
                    "ok"
                }
                "app.sessions.trash" -> {
                    val current = coroutineContext[CurrentSession]?.id
                    require(current == null || current !in idList(args)) {
                        "不能把正在进行的这个对话移到回收站；请先结束本对话，再在其他对话里处理"
                    }
                    val sessions = idList(args).map { liveSession(it) }
                    "ok, 已移到回收站 ${trash.trash(sessions.map { it.id })} 个对话；${SessionTrash.TRASH_DAYS} 天内可恢复"
                }
                "app.sessions.restore" -> "ok, 已恢复 ${trash.restore(idList(args))} 个对话"
                "app.trash.list" -> trashText()
                "app.storage" -> storageText()
                else -> "unknown tool: ${call.name}"
            }
        }.getOrElse { "error: ${it.message}" }
    }

    // ---- approval text: what the user is asked to allow ----

    private suspend fun approvalText(name: String, args: JsonObject): Pair<String?, String?> = when (name) {
        "app.settings.set" -> {
            val key = "${args.string("group")}.${args.string("key")}"
            "将修改设置 $key 为 ${args.string("value")}" + (SETTING_LABELS[key]?.let { "\n（$it）" } ?: "") to null
        }
        "app.agents.save" -> {
            val id = args.string("id")?.takeIf { it.isNotBlank() }
            val name = args.string("name") ?: id?.let { runCatching { profiles.get(it).name }.getOrNull() } ?: "?"
            val tools = (args["tools"] as? JsonArray)?.joinToString("、") { it.jsonPrimitive.content }
            (if (id == null) "将新建智能体「$name」" else "将修改智能体「$name」($id)") +
                (tools?.let { "\n工具：${it.ifEmpty { "无" }}" } ?: "") to null
        }
        "app.agents.delete" -> {
            val id = args.string("id").orEmpty()
            val name = runCatching { profiles.get(id).name }.getOrDefault(id)
            "将删除智能体「$name」($id)；若为内置智能体，则恢复为默认版本" to "用户创建的智能体删除后不可恢复；已有对话不受影响。"
        }
        "app.sessions.rename" -> {
            val id = args.long("id")
            val old = id?.let { dao.getSession(it)?.title } ?: "?"
            "将把对话「$old」重命名为「${args.string("title")}」" to null
        }
        "app.sessions.trash" -> {
            val sessions = runCatching { idList(args) }.getOrDefault(emptyList()).mapNotNull { dao.getSession(it) }
            val shown = sessions.take(PREVIEW_TITLES).joinToString("\n") { "· ${it.title}" }
            val more = if (sessions.size > PREVIEW_TITLES) "\n…等共 ${sessions.size} 个" else ""
            "将把 ${sessions.size} 个对话移到回收站：\n$shown$more" to
                "${SessionTrash.TRASH_DAYS} 天内可在 设置 › 回收站 恢复，之后自动清除。"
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
        append("（主题、字号等界面外观由页面自身保存，不在此处；API Key、设备连接与对外服务只能由用户在设置里操作。）")
    }

    private fun setSetting(args: JsonObject): String {
        val group = args.string("group")?.trim().orEmpty()
        val key = args.string("key")?.trim().orEmpty()
        val raw = args["value"] ?: throw IllegalArgumentException("value 不能为空")
        val value: JsonElement = when {
            raw is JsonPrimitive && !raw.isString -> raw
            raw is JsonPrimitive -> parseValue(raw.content)
            raw is JsonNull -> JsonNull
            else -> throw IllegalArgumentException("value 须为单个值")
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
        append("\n\n## 当前全部智能体（id：名称 — 用途）\n")
        profiles.list().forEach { p ->
            append("- ").append(p.id).append("：").append(p.name)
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
        append("可用工具：")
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
        require(added.isEmpty()) { "不能通过管家授予 ${added.joinToString()}：请用户在智能体编辑页自行添加" }
        val params = buildJsonObject {
            id?.let { put("id", it) }
            put("name", args.string("name") ?: existing?.string("name") ?: throw IllegalArgumentException("新建时 name 不能为空"))
            put("description", args.string("description") ?: existing?.string("description").orEmpty())
            put("instructions", args.string("instructions") ?: existing?.string("instructions").orEmpty())
            put("tools", buildJsonArray { tools.forEach { add(it) } })
        }
        val saved = studio().save(params)["id"]!!.jsonPrimitive.content
        return "ok, 已保存智能体 $saved（对新对话生效）"
    }

    private fun guardAgent(id: String): String {
        require(id !in PROTECTED_AGENTS) { "智能体 $id 负责管理本应用，只能由用户在编辑页修改" }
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
        if (matches.isEmpty()) return "没有符合条件的对话"
        return buildString {
            append("共 ${matches.size} 个对话")
            if (matches.size > limit) append("，显示最近 $limit 个")
            append("\nid\ttitle\tagent\tupdatedAt\n")
            matches.take(limit).forEach { append("${it.id}\t${it.title}\t${agentName(it)}\t${time(it.updatedAt)}\n") }
        }.trimEnd()
    }

    private suspend fun trashText(): String = trash.list().let { items ->
        if (items.isEmpty()) "回收站是空的" else buildString {
            append("id\ttitle\tagent\t移入时间\t自动清除时间\n")
            items.forEach { s ->
                val at = s.deletedAt ?: 0
                append("${s.id}\t${s.title}\t${agentName(s)}\t${time(at)}\t${time(trash.expiresAt(at))}\n")
            }
        }.trimEnd()
    }

    private suspend fun liveSession(id: Long): SessionEntity {
        val session = dao.getSession(id) ?: throw IllegalArgumentException("对话不存在: $id")
        require(session.deletedAt == null) { "对话 $id 已在回收站中" }
        return session
    }

    private fun idList(args: JsonObject): List<Long> {
        val ids = (args["ids"] as? JsonArray)?.map {
            it.jsonPrimitive.longOrNull ?: it.jsonPrimitive.content.trim().toLongOrNull()
                ?: throw IllegalArgumentException("非法 id: $it")
        } ?: throw IllegalArgumentException("ids 须为 id 列表")
        require(ids.isNotEmpty()) { "ids 不能为空" }
        require(ids.size <= LIST_MAX) { "一次最多 $LIST_MAX 个" }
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
        val dirs = listOf("voices" to "语音录音", "agents" to "自定义智能体", "workspaces" to "应用工作区", "providers" to "模型配置")
        return buildString {
            append("对话：${sessions.size} 个（回收站另有 ${trashed.size} 个）\n")
            append("灵感记忆：${dao.listNotes().size} 条；日常记录：${dao.listRecords().size} 条；语音记录：${dao.listVoiceRecords().size} 条\n")
            append("数据库：${size(dbBytes)}\n")
            dirs.forEach { (dir, label) -> append("$label（$dir/）：${size(folderSize(File(filesDir, dir)))}\n") }
            append("应用私有目录合计：${size(folderSize(filesDir) + dbBytes)}")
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
        ?: throw IllegalArgumentException("id 不能为空")

    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let {
        it.longOrNull ?: it.content.trim().toDoubleOrNull()?.toLong()
    }

    private fun str(description: String) = buildJsonObject { put("type", "string"); put("description", description) }
    private fun num(description: String) = buildJsonObject { put("type", "number"); put("description", description) }
    private fun strArray(description: String) = buildJsonObject {
        put("type", "array"); put("description", description)
        put("items", buildJsonObject { put("type", "string") })
    }
    private fun numArray(description: String) = buildJsonObject {
        put("type", "array"); put("description", description)
        put("items", buildJsonObject { put("type", "number") })
    }

    private fun spec(
        name: String,
        description: String,
        vararg props: Pair<String, JsonObject>,
        required: List<String> = emptyList(),
    ): JsonObject = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", name)
            put("description", description)
            put("parameters", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject { props.forEach { (k, v) -> put(k, v) } })
                put("required", buildJsonArray { required.forEach { add(it) } })
            })
        })
    }
}
