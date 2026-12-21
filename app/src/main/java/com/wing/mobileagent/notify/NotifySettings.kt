package com.wing.mobileagent.notify

import android.content.Context
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What Talk notifies about while the app is closed (ledger/plans/relay.md
 * §7.3). Kept in SharedPreferences "notify", on this phone only.
 */
class NotifySettings(context: Context) {
    private val prefs = context.getSharedPreferences("notify", Context.MODE_PRIVATE)

    val enabled: Boolean get() = prefs.getBoolean("enabled", true)
    val direct: Boolean get() = prefs.getBoolean("direct", true)
    /** Groups I own or may post in. */
    val groups: Boolean get() = prefs.getBoolean("groups", true)
    /** Groups I only read (public, often busy): off unless asked for. */
    val readOnlyGroups: Boolean get() = prefs.getBoolean("readOnlyGroups", false)
    val requests: Boolean get() = prefs.getBoolean("requests", true)
    /** Show who, not what, on the lock screen. */
    val hideText: Boolean get() = prefs.getBoolean("hideText", false)
    val muted: Set<String> get() = prefs.getStringSet("muted", emptySet()).orEmpty()

    fun isMuted(slotId: String) = slotId in muted

    fun setMuted(slotId: String, mute: Boolean) {
        val set = muted.toMutableSet()
        if (mute) set += slotId else set -= slotId
        prefs.edit().putStringSet("muted", set).apply()
    }

    fun json(): JsonObject = buildJsonObject {
        put("enabled", enabled)
        put("direct", direct)
        put("groups", groups)
        put("readOnlyGroups", readOnlyGroups)
        put("requests", requests)
        put("hideText", hideText)
        put("muted", JsonArray(muted.map { JsonPrimitive(it) }))
    }

    /** Takes the switches given in [o]; others stay. */
    fun update(o: JsonObject) {
        val edit = prefs.edit()
        for (k in KEYS) (o[k] as? JsonPrimitive)?.booleanOrNull?.let { edit.putBoolean(k, it) }
        edit.apply()
    }

    /** The last message notified per conversation, so the same one is not notified twice. */
    fun lastNotified(key: String): String? = prefs.getString("seen:$key", null)

    fun setLastNotified(key: String, id: String) = prefs.edit().putString("seen:$key", id).apply()

    companion object {
        private val KEYS = listOf("enabled", "direct", "groups", "readOnlyGroups", "requests", "hideText")
    }
}
