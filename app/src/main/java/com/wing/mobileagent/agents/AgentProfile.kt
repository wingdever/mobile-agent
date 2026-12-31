package com.wing.mobileagent.agents

import android.content.res.AssetManager
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.Lang
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.obj
import com.wing.mobileagent.core.string
import com.wing.mobileagent.core.stringOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.File

@Serializable
data class ProfileModel(
    val provider: String = "",
    val name: String = "",
    val effort: String = "",
)

/**
 * Agent Profile, the subset of agent's `agents/<id>/` format that mobile uses
 * (see agent docs/agents/agent-profile-isomorphism.md):
 *
 * - `config.json`: name, description, identity, persona, provider, model,
 *   effort, `permissions.tools` (object map or `[{name, permission}]` array);
 * - `instructions.md` (legacy name `prompt`, or `config.instructions`);
 * - `tools.json`: tool names. Absent means no tools (fail closed).
 * - `config.hidden`: true keeps an internal agent out of lists and routing.
 *
 * A session stores its profile as a snapshot at creation; later edits only
 * affect new sessions.
 */
@Serializable
data class AgentProfile(
    val id: String,
    val name: String,
    val description: String = "",
    val identity: String = "",
    val persona: String = "",
    val instructions: String = "",
    val model: ProfileModel = ProfileModel(),
    val tools: List<String> = emptyList(),
    val permissions: Map<String, String> = emptyMap(),
    /** Not listed in the agent grid and never a routing target (internal helpers). */
    val hidden: Boolean = false,
) {
    /** identity → persona → instructions, the same order agent assembles. */
    fun systemPrompt(): String =
        listOf(identity, persona, instructions)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")

    /** Folder binding is only meaningful for a profile that can touch files. */
    fun usesFiles(): Boolean = tools.any { it.startsWith("fs_") }

    fun toJson(): String = JsonCodec.json.encodeToString(serializer(), this)

    companion object {
        fun fromJson(text: String): AgentProfile? =
            runCatching { JsonCodec.json.decodeFromString(serializer(), text) }.getOrNull()
    }
}

/** Where profile folders live: each id is a folder of the files above. */
interface ProfileStore {
    fun ids(): List<String>
    /** File text, or null when the profile or file does not exist. */
    fun read(id: String, name: String): String?
}

class DirProfileStore(private val root: File) : ProfileStore {
    override fun ids(): List<String> = root.listFiles()?.filter { it.isDirectory }?.map { it.name }.orEmpty()
    override fun read(id: String, name: String): String? =
        File(File(root, id), name).takeIf { it.isFile }?.readText()
}

class AssetProfileStore(private val assets: AssetManager, private val root: String = "agents") : ProfileStore {
    override fun ids(): List<String> = assets.list(root)?.toList().orEmpty()
    override fun read(id: String, name: String): String? =
        if (assets.list("$root/$id")?.contains(name) == true) {
            assets.open("$root/$id/$name").use { it.readBytes().toString(Charsets.UTF_8) }
        } else null
}

/**
 * Stores are tried in order and the first holding `<id>/config.json` wins:
 * on device that is `filesDir/agents/` (editable, and writable from the
 * desktop over device-link's `app` root), then the built-in `assets/agents/`.
 * A user folder replaces the built-in one as a whole; files are not mixed.
 */
class ProfileRegistry(private val stores: List<ProfileStore>) {
    companion object {
        const val MAIN = "main"
        private val ID_PATTERN = Regex("^[a-z0-9][a-z0-9_-]{0,63}$")
        private val LEVELS = setOf("allow", "ask", "deny")

        /** Sessions created before profiles stored `chat` for the main agent. */
        fun canonicalId(id: String?): String =
            if (id.isNullOrBlank() || id == "chat") MAIN else id

        /** The legacy `agentKind` the H5 still keys on. */
        fun legacyKind(id: String): String = if (id == MAIN) "chat" else id
    }

    fun list(): List<AgentProfile> {
        val ids = sortedSetOf<String>()
        stores.forEach { ids.addAll(it.ids()) }
        return ids.filter { ID_PATTERN.matches(it) }
            .mapNotNull { runCatching { get(it) }.getOrNull() }
            .sortedWith(compareBy({ it.id != MAIN }, { it.id }))
    }

    /** Unknown or malformed ids fail closed instead of falling back to main. */
    fun get(id: String?): AgentProfile {
        val key = canonicalId(id)
        require(ID_PATTERN.matches(key)) { tr("非法 agent id: $key", "invalid agent id: $key") }
        val store = stores.firstOrNull { it.read(key, "config.json") != null }
        if (store != null) return parse(key) { name -> store.read(key, name) }
        PageAgents.profile(key)?.let { return it }
        throw IllegalArgumentException(tr("未知 agent: $key", "unknown agent: $key"))
    }

    private fun parse(id: String, read: (String) -> String?): AgentProfile {
        val config = read("config.json")
            ?.let { runCatching { JsonCodec.json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?: throw IllegalArgumentException(tr("agent $id 的 config.json 无法解析", "agent $id: config.json cannot be parsed"))
        val meta = config.obj("meta")

        // A built-in profile is English, with `name_zh`, `description_zh` and
        // instructions.zh.md for the Chinese UI ([Lang]).
        val zh = !Lang.english
        val instructions = config.string("instructions")
            ?: (if (zh) read("instructions.zh.md") else null)
            ?: read("instructions.md")
            ?: read("prompt")
            ?: ""

        val toolsFile = read("tools.json")
        val tools = (toolsFile?.let { runCatching { JsonCodec.json.parseToJsonElement(it) }.getOrNull() }
            ?: config["tools"])
            .let { it as? JsonArray }
            ?.mapNotNull { it.stringOrNull()?.trim()?.takeIf(String::isNotEmpty) }
            .orEmpty()

        return AgentProfile(
            id = id,
            name = meta?.string("name") ?: (if (zh) config.string("name_zh") else null) ?: config.string("name") ?: id,
            description = meta?.string("description") ?: (if (zh) config.string("description_zh") else null)
                ?: config.string("description").orEmpty(),
            identity = config.string("identity").orEmpty(),
            persona = config.string("persona").orEmpty(),
            instructions = instructions.trim(),
            model = ProfileModel(
                provider = config.string("provider").orEmpty().trim(),
                name = config.string("model").orEmpty().trim(),
                effort = config.string("effort").orEmpty().trim(),
            ),
            tools = tools,
            permissions = toolPermissions(config.obj("permissions")?.get("tools")),
            hidden = config.string("hidden") == "true",
        )
    }

    // Same rule as agent's normalizeToolPermissions: object map or entry array;
    // an invalid level becomes `ask`, so a malformed profile never widens access.
    private fun toolPermissions(value: kotlinx.serialization.json.JsonElement?): Map<String, String> {
        val out = linkedMapOf<String, String>()
        fun add(name: String?, level: String?) {
            val key = name?.trim().orEmpty()
            if (key.isNotEmpty()) out[key] = if (level in LEVELS) level!! else "ask"
        }
        when (value) {
            is JsonObject -> value.forEach { (name, level) -> add(name, level.stringOrNull()) }
            is JsonArray -> value.forEach { entry ->
                (entry as? JsonObject)?.let { add(it.string("name"), it.string("permission")) }
            }
            else -> {}
        }
        return out
    }
}
