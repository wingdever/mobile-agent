package com.wing.mobileagent.tools

import android.content.res.AssetManager
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.Lang
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File

/**
 * One tool as declared in assets/tools/<group>/<name>.json. The fields are
 * agent's registry.json fields that apply here: [mode] is read, write or
 * both; a tool with [requires] exists only when every listed grant is held
 * (fs.folder: the session is bound to a device folder).
 *
 * Descriptions are English; a `description_zh` beside any of them (the tool's
 * or a parameter's) is used instead when the app is in Chinese ([Lang]).
 * [description] and [parameters] are in the current language, without the
 * `_zh` keys.
 */
class ToolDefinition(
    val name: String,
    private val descriptionEn: String,
    private val descriptionZh: String?,
    private val schema: JsonObject,
    val mode: String,
    val group: String,
    val requires: List<String> = emptyList(),
) {
    val description: String get() = if (Lang.english) descriptionEn else descriptionZh ?: descriptionEn

    val parameters: JsonObject get() = localize(schema) as JsonObject

    /** The OpenAI-style function spec sent to the model. */
    fun spec(): JsonObject = buildJsonObject {
        put("type", "function")
        put("function", buildJsonObject {
            put("name", name)
            put("description", description)
            put("parameters", parameters)
        })
    }

    companion object {
        private const val ZH = "description_zh"

        private fun localize(e: JsonElement): JsonElement = when (e) {
            is JsonObject -> JsonObject(buildMap {
                e.forEach { (k, v) ->
                    when {
                        k == ZH -> {}
                        k == "description" && !Lang.english && e[ZH] != null -> put(k, e[ZH]!!)
                        else -> put(k, localize(v))
                    }
                }
            })
            is JsonArray -> JsonArray(e.map { localize(it) })
            else -> e
        }

        fun parse(text: String): ToolDefinition {
            val o = JsonCodec.json.parseToJsonElement(text).jsonObject
            fun str(key: String) = o[key]?.jsonPrimitive?.content ?: throw IllegalArgumentException("missing $key")
            return ToolDefinition(
                name = str("name"),
                descriptionEn = str("description"),
                descriptionZh = o[ZH]?.jsonPrimitive?.content,
                schema = o["parameters"]?.jsonObject ?: throw IllegalArgumentException("missing parameters"),
                mode = str("mode"),
                group = str("group"),
                requires = (o["requires"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(),
            )
        }
    }
}

/** Every tool the app declares, in file order (group, then name). */
class ToolDefinitions(val all: List<ToolDefinition>) {
    private val byName = all.associateBy { it.name }

    operator fun get(name: String): ToolDefinition? = byName[name]

    fun names(): Set<String> = byName.keys

    fun inGroup(group: String): List<ToolDefinition> = all.filter { it.group == group }

    companion object {
        const val ROOT = "tools"

        fun fromAssets(assets: AssetManager, root: String = ROOT): ToolDefinitions = ToolDefinitions(
            assets.list(root).orEmpty().sorted().flatMap { group ->
                assets.list("$root/$group").orEmpty().filter { it.endsWith(".json") }.sorted().map { file ->
                    assets.open("$root/$group/$file").use { ToolDefinition.parse(it.readBytes().toString(Charsets.UTF_8)) }
                }
            },
        )

        /** The same files from a directory (unit tests read src/main/assets/tools). */
        fun fromDir(dir: File): ToolDefinitions = ToolDefinitions(
            dir.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }.flatMap { group ->
                group.listFiles().orEmpty().filter { it.name.endsWith(".json") }.sortedBy { it.name }
                    .map { ToolDefinition.parse(it.readText()) }
            },
        )
    }
}
