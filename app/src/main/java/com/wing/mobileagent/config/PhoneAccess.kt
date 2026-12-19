package com.wing.mobileagent.config

import android.content.Context

/**
 * Which phone capabilities a desktop agent may use over device-link (Settings ›
 * ADB › Phone access). Each is off until the user turns it on.
 */
class PhoneAccess(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("phone_access", Context.MODE_PRIVATE)

    fun isOn(capability: String): Boolean = prefs.getBoolean(capability, false)

    fun set(capability: String, on: Boolean) = prefs.edit().putBoolean(capability, on).apply()
}
