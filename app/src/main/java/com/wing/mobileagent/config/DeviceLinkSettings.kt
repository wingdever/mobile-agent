package com.wing.mobileagent.config

import android.content.Context

// device-link 开关持久化。默认关闭：loopback 端口对本机任何 App 可达，
// 在协议具备配对鉴权前，只在用户显式打开时监听。
class DeviceLinkSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("device_link", Context.MODE_PRIVATE)

    val enabled: Boolean get() = prefs.getBoolean("enabled", false)

    fun setEnabled(value: Boolean) = prefs.edit().putBoolean("enabled", value).apply()
}
