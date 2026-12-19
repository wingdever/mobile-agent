package com.wing.mobileagent.devicelink

import com.wing.mobileagent.core.stringOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The phone itself, behind the device-link phone commands (Android: [AndroidPhoneDevice]). */
interface PhoneDevice {
    /** Whether Android has granted what [capability] needs. */
    fun permitted(capability: String): Boolean
    fun notify(title: String, text: String)
    fun setClipboard(text: String)
    /** `{lat, lon, accuracyM, time, provider}`, or null when no fix is available. */
    suspend fun location(): JsonObject?
    /** Events overlapping [from, to), earliest first. */
    fun calendar(from: Long, to: Long, limit: Int): JsonArray
}

/**
 * device-link's phone commands (agent-specs docs/v1/device-link/commands.md
 * «手机能力»). Each capability has its own switch on the phone, off by default;
 * a command whose switch is off is refused, and is not listed in device.info.
 */
class PhoneCommands(
    private val device: PhoneDevice,
    private val isOn: (String) -> Boolean,
) {
    companion object {
        const val NOTIFY = "notify"
        const val CLIPBOARD = "clipboard"
        const val LOCATION = "location"
        const val CALENDAR = "calendar"
        val CAPABILITIES = listOf(NOTIFY, CLIPBOARD, LOCATION, CALENDAR)

        /** Command → the capability whose switch guards it. */
        val COMMANDS = mapOf(
            "device.phone.notify" to NOTIFY,
            "device.phone.clipboard.set" to CLIPBOARD,
            "device.phone.location" to LOCATION,
            "device.phone.calendar" to CALENDAR,
        )
        const val TEXT_MAX = 4000
        const val DAY_MS = 24 * 60 * 60 * 1000L
        const val CALENDAR_SPAN_MAX = 92 * DAY_MS
        const val CALENDAR_LIMIT = 50
        const val CALENDAR_LIMIT_MAX = 200
    }

    fun handles(fn: String): Boolean = fn in COMMANDS

    /** The phone commands whose switch is on. */
    fun enabledCommands(): List<String> = COMMANDS.filterValues(isOn).keys.toList()

    /** Each capability's switch and Android permission, for the settings page. */
    fun status(): JsonObject = buildJsonObject {
        CAPABILITIES.forEach { cap ->
            put(cap, buildJsonObject {
                put("on", isOn(cap))
                put("permitted", device.permitted(cap))
            })
        }
    }

    suspend fun handle(fn: String, params: JsonObject): JsonObject {
        val cap = COMMANDS[fn] ?: throw IllegalArgumentException("unknown phone command: $fn")
        require(isOn(cap)) { "phone access \"$cap\" is off; the user can turn it on in the app under Settings › ADB › Phone access" }
        check(device.permitted(cap)) { "Android has not granted the app what \"$cap\" needs; the user can allow it in the app under Settings › ADB › Phone access" }
        return when (cap) {
            NOTIFY -> {
                val title = text(params, "title", required = false).ifEmpty { "Mobile Agent" }
                device.notify(title.take(200), text(params, "text"))
                ok()
            }
            CLIPBOARD -> {
                device.setClipboard(text(params, "text"))
                ok()
            }
            LOCATION -> device.location() ?: throw IllegalStateException("no location fix available")
            CALENDAR -> {
                val now = System.currentTimeMillis()
                val from = params["from"]?.jsonPrimitive?.longOrNull ?: now
                val to = params["to"]?.jsonPrimitive?.longOrNull ?: (from + 7 * DAY_MS)
                require(to > from) { "to must be after from" }
                require(to - from <= CALENDAR_SPAN_MAX) { "the range may span at most 92 days" }
                val limit = (params["limit"]?.jsonPrimitive?.intOrNull ?: CALENDAR_LIMIT).coerceIn(1, CALENDAR_LIMIT_MAX)
                buildJsonObject {
                    put("from", from)
                    put("to", to)
                    put("events", device.calendar(from, to, limit))
                }
            }
            else -> throw IllegalArgumentException("unknown phone command: $fn")
        }
    }

    private fun text(params: JsonObject, key: String, required: Boolean = true): String {
        val value = params[key]?.stringOrNull()?.trim().orEmpty()
        require(!required || value.isNotEmpty()) { "$key required" }
        require(value.length <= TEXT_MAX) { "$key exceeds $TEXT_MAX characters" }
        return value
    }

    private fun ok() = buildJsonObject { put("ok", true) }
}
