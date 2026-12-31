package com.wing.mobileagent.agents

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.askJson
import com.wing.mobileagent.core.string
import com.wing.mobileagent.core.stringOrNull
import com.wing.mobileagent.model.LlmClient
import com.wing.mobileagent.model.ProviderRegistry
import com.wing.mobileagent.tools.ToolCatalog
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/**
 * Create, edit and delete agents in the app. Profiles are written to the user
 * folder (`filesDir/agents/<id>/`), which overrides a built-in of the same id;
 * deleting that folder restores the built-in. Fields the form does not show
 * (provider, model, persona, permissions…) are kept on edit. Running sessions
 * keep their snapshot; edits apply to new conversations.
 */
class AgentStudio(
    private val userRoot: File,
    private val builtins: ProfileStore,
    private val profiles: ProfileRegistry,
    /** Every tool a profile may list (the runtime's catalog). */
    private val toolInfo: () -> List<ToolCatalog.ToolInfo>,
    private val providers: ProviderRegistry,
    private val llm: LlmClient,
) {
    companion object {
        private val ID_PATTERN = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
        /** Ids with a meaning of their own: the router pseudo-agent. */
        private val RESERVED = setOf("auto")
        private val APP_READS = setOf(
            "app_guide", "app_settings_get", "app_agents_list", "app_agents_get", "app_sessions_list",
            "app_sessions_restore", "app_trash_list", "app_storage",
        )
        private const val NAME_MAX = 24
        private const val DESCRIPTION_MAX = 120
        private const val INSTRUCTIONS_MAX = 20000
    }

    fun get(id: String): JsonObject {
        val profile = profiles.get(id)
        return buildJsonObject {
            put("id", profile.id)
            put("name", profile.name)
            put("description", profile.description)
            put("instructions", profile.instructions)
            put("tools", buildJsonArray { profile.tools.forEach { add(it) } })
            put("builtin", builtins.read(profile.id, "config.json") != null)
            put("custom", File(File(userRoot, profile.id), "config.json").isFile)
            put("hidden", profile.hidden)
        }
    }

    fun toolList(): JsonObject = buildJsonObject {
        put("tools", buildJsonArray {
            toolInfo().forEach { info ->
                add(buildJsonObject {
                    put("name", info.name)
                    put("description", info.description)
                    put("group", info.group)
                })
            }
        })
    }

    fun save(params: JsonObject): JsonObject {
        val name = params.string("name")?.trim().orEmpty()
        require(name.isNotEmpty()) { tr("名称不能为空", "Name cannot be empty") }
        require(name.length <= NAME_MAX) { tr("名称最多 $NAME_MAX 个字", "Name can be at most $NAME_MAX characters") }
        val description = params.string("description")?.trim().orEmpty()
        require(description.length <= DESCRIPTION_MAX) { tr("描述最多 $DESCRIPTION_MAX 个字", "Description can be at most $DESCRIPTION_MAX characters") }
        val instructions = params.string("instructions")?.trim().orEmpty()
        require(instructions.length <= INSTRUCTIONS_MAX) { tr("指令过长", "Instructions are too long") }
        val known = toolInfo().map { it.name }.toSet()
        val chosen = (params["tools"] as? JsonArray)?.mapNotNull { it.stringOrNull()?.trim() }.orEmpty().distinct()
        val unknown = chosen.filterNot { it in known }
        require(unknown.isEmpty()) { tr("未知工具: ${unknown.joinToString()}", "Unknown tools: ${unknown.joinToString()}") }

        val id = params.string("id")?.trim()?.takeIf { it.isNotEmpty() } ?: newId(name)
        require(ID_PATTERN.matches(id)) { tr("id 只能用小写字母、数字、- 和 _: $id", "id may only use lowercase letters, digits, - and _: $id") }
        require(id !in RESERVED && !id.startsWith(PageAgents.PREFIX)) { tr("id 已保留: $id", "id is reserved: $id") }
        // "chat" is the legacy alias of main: a profile saved under it could never be reached.
        require(ProfileRegistry.canonicalId(id) == id) { tr("id 已保留: $id", "id is reserved: $id") }

        // Start from what exists (user copy, else built-in) so unshown fields survive.
        val base = (File(File(userRoot, id), "config.json").takeIf { it.isFile }?.readText()
            ?: builtins.read(id, "config.json"))
            ?.let { runCatching { JsonCodec.json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?: JsonObject(emptyMap())
        val config = buildJsonObject {
            base.forEach { (key, value) ->
                // The `_zh` texts of a built-in would hide the name and description written here.
                if (key !in setOf("name", "name_zh", "description", "description_zh", "instructions", "tools", "meta", "permissions")) put(key, value)
            }
            put("name", name)
            put("description", description)
            put("permissions", permissionsFor(base, chosen))
        }
        writeAtomically(id, mapOf(
            "config.json" to JsonCodec.json.encodeToString(JsonElement.serializer(), config),
            "instructions.md" to instructions + "\n",
            "tools.json" to JsonCodec.json.encodeToString(JsonElement.serializer(), buildJsonArray { chosen.forEach { add(it) } }),
        ))
        return buildJsonObject { put("id", id) }
    }

    fun delete(id: String): JsonObject {
        require(ID_PATTERN.matches(id)) { tr("非法 id: $id", "invalid id: $id") }
        require(!id.startsWith(PageAgents.PREFIX)) { tr("id 已保留: $id", "id is reserved: $id") }
        val dir = File(userRoot, id)
        val builtin = builtins.read(id, "config.json") != null
        require(dir.isDirectory) { if (builtin) tr("内置智能体不能删除", "Built-in agents cannot be deleted") else tr("未知智能体: $id", "Unknown agent: $id") }
        require(dir.deleteRecursively()) { tr("删除失败", "Delete failed") }
        return buildJsonObject {
            put("deleted", true)
            put("restoredBuiltin", builtin)
        }
    }

    /** Draft a profile from one sentence; the user reviews it before saving. */
    suspend fun draft(request: String): JsonObject {
        require(request.isNotBlank()) { tr("请描述想要的智能体", "Describe the agent you want") }
        // Drafts never propose the app-control groups; the user adds those by hand.
        val offerable = toolInfo().filterNot {
            it.name.startsWith("ui_") || it.name.startsWith("app_") || it.name == PageAgents.FORWARD_TOOL
        }
        val system = buildString {
            append(tr("你帮用户设计一个手机端智能体（Agent Profile）。可用工具：\n", "You help the user design an agent (Agent Profile) for a phone app. Available tools:\n"))
            offerable.forEach { append("- ").append(it.name).append(tr("：", ": ")).append(it.description).append('\n') }
            append(tr("输出一个 JSON 对象，不要其他文字：\n", "Output one JSON object and nothing else:\n"))
            append(tr(
                "{\"name\":\"名称，8 字以内\",\"description\":\"用途，80 字以内，格式：一句话职责。用于：…；不用于：…（写清用户什么时候该找它、什么时候别找它，自动选择据此分配消息）\"," +
                    "\"instructions\":\"系统提示词，第二人称，具体说明职责、做法和边界\",\"tools\":[\"只从可用工具里选，不需要就留空\"]}",
                "{\"name\":\"name, at most 3 words\",\"description\":\"purpose, under 40 words, as: one sentence on its job. For: …; not for: … (say when the user should come to it and when not; automatic routing uses this)\"," +
                    "\"instructions\":\"system prompt in the second person: its job, how to do it, and its limits\",\"tools\":[\"only from the available tools; leave empty if none are needed\"]}",
            ))
        }
        val answer = llm.askJson(providers.resolve(null, null), system, request.take(2000))
            ?: throw IllegalStateException(tr("模型没有给出可用的草稿，请换个说法再试", "The model gave no usable draft; try describing it differently"))
        val names = offerable.map { it.name }.toSet()
        return buildJsonObject {
            put("name", answer.string("name").orEmpty().trim().take(NAME_MAX))
            put("description", answer.string("description").orEmpty().trim().take(DESCRIPTION_MAX))
            put("instructions", answer.string("instructions").orEmpty().trim())
            put("tools", buildJsonArray {
                (answer["tools"] as? JsonArray)?.mapNotNull { it.stringOrNull() }
                    ?.filter { it in names }?.distinct()?.forEach { add(it) }
            })
        }
    }

    // Keep explicit levels for listed tools; destructive tools and anything that
    // changes the app (app.* writes, ui_act) default to ask.
    private fun permissionsFor(base: JsonObject, chosen: List<String>): JsonObject {
        val existing = ((base["permissions"] as? JsonObject)?.get("tools") as? JsonObject) ?: JsonObject(emptyMap())
        return buildJsonObject {
            put("tools", buildJsonObject {
                chosen.forEach { tool ->
                    val level = (existing[tool] as? JsonPrimitive)?.content
                        ?: if (asksByDefault(tool)) "ask" else null
                    if (level != null) put(tool, level)
                }
            })
        }
    }

    private fun asksByDefault(tool: String): Boolean =
        tool.endsWith("_delete") || tool == "ui_act" ||
            (tool.startsWith("app_") && tool !in APP_READS)

    private fun newId(name: String): String {
        val slug = name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(32)
        var id = if (slug.isNotEmpty() && slug[0].isLetterOrDigit()) slug else "agent-" + java.lang.Long.toString(System.currentTimeMillis(), 36)
        var n = 2
        while (File(userRoot, id).exists() || builtins.read(id, "config.json") != null || id in RESERVED ||
            ProfileRegistry.canonicalId(id) != id) {
            id = "${slug.ifEmpty { "agent" }}-$n"; n += 1
        }
        return id
    }

    // The files of one profile change together: write a sibling temp folder,
    // then swap it in, so a crash cannot leave config and tools disagreeing.
    private fun writeAtomically(id: String, files: Map<String, String>) {
        userRoot.mkdirs()
        val target = File(userRoot, id)
        val temp = File(userRoot, ".$id.tmp")
        val old = File(userRoot, ".$id.old")
        temp.deleteRecursively(); old.deleteRecursively()
        require(temp.mkdirs()) { tr("无法写入 ${temp.path}", "Cannot write ${temp.path}") }
        files.forEach { (name, text) -> File(temp, name).writeText(text) }
        if (target.exists()) require(target.renameTo(old)) { tr("无法替换 $id", "Cannot replace $id") }
        require(temp.renameTo(target)) { tr("无法写入 $id", "Cannot write $id") }
        old.deleteRecursively()
    }
}
