package com.wing.mobileagent.config

import android.content.Context
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Optional features the user can turn off (Settings › Features), so the app
 * shows only what they use. Off means hidden and idle, never deleted: the
 * data and settings stay and come back when turned on. The agent chat itself
 * is not optional.
 *
 * Kept in SharedPreferences "features". A feature without a stored value
 * gets a default from what is already in use (a paired computer, an
 * identity, an SSH host…), stored the first time it is read so it does not
 * change by itself later.
 */
class Features(
    context: Context,
    /** Whether a feature is in use already: its default when never set. */
    private val inUse: (String) -> Boolean,
) {
    private val prefs = context.applicationContext.getSharedPreferences("features", Context.MODE_PRIVATE)

    fun on(name: String): Boolean {
        require(name in ALL) { "unknown feature: $name" }
        if (!prefs.contains(name)) prefs.edit().putBoolean(name, inUse(name)).apply()
        return prefs.getBoolean(name, false)
    }

    fun set(name: String, value: Boolean) {
        require(name in ALL) { "unknown feature: $name" }
        prefs.edit().putBoolean(name, value).apply()
    }

    fun json(): JsonObject = buildJsonObject { ALL.forEach { put(it, on(it)) } }

    /** Takes the switches in [o]; others stay. Returns the names that changed. */
    fun update(o: JsonObject): List<String> = ALL.filter { name ->
        val v = (o[name] as? JsonPrimitive)?.booleanOrNull ?: return@filter false
        (on(name) != v).also { if (it) set(name, v) }
    }

    companion object {
        /** Paired computers as the runtime (the composer strip's device chip and runtime sheet). */
        const val REMOTE = "remote"
        /** People: identity, contacts, groups, relay, Talk, notifications. */
        const val PEOPLE = "people"
        const val SSH = "ssh"
        /** ADB: device-link, a desktop reading and driving this app over adb. */
        const val ADB = "adb"
        /** Serving: the HTTP runtime for other apps on this phone. */
        const val SERVING = "serving"
        const val FILES = "files"
        val ALL = listOf(REMOTE, PEOPLE, SSH, ADB, SERVING, FILES)
    }
}
