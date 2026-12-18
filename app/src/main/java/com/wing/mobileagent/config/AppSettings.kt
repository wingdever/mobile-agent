package com.wing.mobileagent.config

import android.content.Context
import android.content.SharedPreferences
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put

/**
 * App preferences behind `config.get` / `config.set`. Only the keys declared in
 * [SPECS] exist: unknown groups, keys and ill-typed values are refused, so the
 * H5 (or a desktop over device-link) cannot write arbitrary preferences.
 * Values travel grouped: `{"uiAssistant": {"fab": true, ...}}`.
 */
class AppSettings internal constructor(private val store: Store) {
    constructor(context: Context) : this(PrefsStore(
        context.applicationContext.getSharedPreferences("app_settings", Context.MODE_PRIVATE)
    ))

    /** One setting: its default (JsonNull = unset) and what it accepts. */
    class Spec(val default: JsonElement, val accepts: (JsonPrimitive) -> Boolean)

    interface Store {
        fun get(key: String): String?
        fun put(values: Map<String, String?>)
    }

    companion object {
        private fun bool(default: Boolean) = Spec(JsonPrimitive(default)) { it.booleanOrNull != null }
        private fun choice(default: String, vararg options: String) =
            Spec(JsonPrimitive(default)) { it.isString && it.content in options }
        private fun fraction() = Spec(JsonNull) { p -> p.doubleOrNull?.let { it in 0.0..1.0 } == true }

        val SPECS: Map<String, Map<String, Spec>> = mapOf(
            // New conversations: "auto" sends the first message through the router.
            "chat" to mapOf(
                "newAgent" to choice("auto", "auto", "main"),
            ),
            // Display language of the H5 UI: English by default.
            "ui" to mapOf(
                "language" to choice("en", "en", "zh"),
            ),
            // Memory across chats: agents see and keep facts about the user.
            "memory" to mapOf(
                "enabled" to bool(true),
            ),
            // The floating UI-assistant button.
            "uiAssistant" to mapOf(
                "fab" to bool(false),                        // show the floating button (the composer routes UI commands too)
                "tap" to choice("sheet", "sheet", "listen"), // tap opens the sheet, or starts listening
                "side" to choice("right", "left", "right"),  // edge the button snaps to
                "y" to fraction(),                           // vertical position, 0 = top; unset = default spot
            ),
        )
    }

    fun get(): JsonObject = buildJsonObject {
        SPECS.forEach { (group, keys) ->
            put(group, buildJsonObject {
                keys.forEach { (key, spec) -> put(key, read("$group.$key", spec)) }
            })
        }
    }

    /** Validates the whole payload first: either every value is stored or none is. */
    fun set(payload: JsonObject): JsonObject {
        val writes = linkedMapOf<String, String?>()
        payload.forEach { (group, value) ->
            val keys = SPECS[group] ?: throw IllegalArgumentException(tr("未知设置组: $group", "Unknown settings group: $group"))
            val values = value as? JsonObject ?: throw IllegalArgumentException(tr("设置组须为对象: $group", "Settings group must be an object: $group"))
            values.forEach { (key, raw) ->
                val spec = keys[key] ?: throw IllegalArgumentException(tr("未知设置: $group.$key", "Unknown setting: $group.$key"))
                writes["$group.$key"] = when {
                    raw is JsonNull -> null // back to the default
                    raw is JsonPrimitive && spec.accepts(raw) -> raw.toString()
                    else -> throw IllegalArgumentException(tr("设置值非法: $group.$key = $raw", "Invalid setting value: $group.$key = $raw"))
                }
            }
        }
        store.put(writes)
        syncLanguage()
        return get()
    }

    init { syncLanguage() }

    /** Backend text follows the UI language ([Lang], [tr]). */
    private fun syncLanguage() {
        Lang.code = ((get()["ui"] as? JsonObject)?.get("language") as? JsonPrimitive)?.content ?: Lang.EN
    }

    /** One boolean setting, e.g. flag("memory", "enabled"). */
    fun flag(group: String, key: String): Boolean {
        val spec = SPECS[group]?.get(key) ?: throw IllegalArgumentException(tr("未知设置: $group.$key", "Unknown setting: $group.$key"))
        return (read("$group.$key", spec) as? JsonPrimitive)?.booleanOrNull ?: false
    }

    private fun read(key: String, spec: Spec): JsonElement {
        val stored = store.get(key) ?: return spec.default
        val parsed = runCatching { JsonCodec.json.parseToJsonElement(stored) }.getOrNull()
        return if (parsed is JsonPrimitive && spec.accepts(parsed)) parsed else spec.default
    }

    private class PrefsStore(private val prefs: SharedPreferences) : Store {
        override fun get(key: String): String? = prefs.getString(key, null)
        override fun put(values: Map<String, String?>) {
            prefs.edit().apply {
                values.forEach { (key, value) -> if (value == null) remove(key) else putString(key, value) }
            }.apply()
        }
    }
}
