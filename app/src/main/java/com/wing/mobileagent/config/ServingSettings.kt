package com.wing.mobileagent.config

import android.content.Context
import java.util.UUID

class ServingSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("serving", Context.MODE_PRIVATE)

    val enabled: Boolean get() = prefs.getBoolean("enabled", false)

    val token: String
        get() = prefs.getString("token", null) ?: UUID.randomUUID().toString().also {
            prefs.edit().putString("token", it).apply()
        }

    fun setEnabled(value: Boolean) = prefs.edit().putBoolean("enabled", value).apply()

    fun regenerateToken() = prefs.edit().putString("token", UUID.randomUUID().toString()).apply()
}
