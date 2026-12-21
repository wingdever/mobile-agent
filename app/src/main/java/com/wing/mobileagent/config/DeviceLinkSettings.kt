package com.wing.mobileagent.config

import android.content.Context

// device-link 开关持久化。默认关闭：loopback 端口对本机任何 App 可达，
// 在协议具备配对鉴权前，只在用户显式打开时监听。
class DeviceLinkSettings(context: Context) {
    private val prefs = context.applicationContext
        .getSharedPreferences("device_link", Context.MODE_PRIVATE)

    val enabled: Boolean get() = prefs.getBoolean("enabled", false)

    fun setEnabled(value: Boolean) = prefs.edit().putBoolean("enabled", value).apply()

    /**
     * Whether a desktop on device-link may press protected controls (post,
     * sign, save settings), e.g. a developer's coding agent driving the app.
     * On by default: device-link listens only on the phone's loopback, only
     * after the user starts it, and is reached only over adb, which can tap
     * the screen anyway. Only the user changes it (the switch is protected).
     * The in-app UI assistant never may; secrets stay unreadable either way.
     */
    val pressProtected: Boolean get() = prefs.getBoolean("pressProtected", true)

    fun setPressProtected(value: Boolean) = prefs.edit().putBoolean("pressProtected", value).apply()
}
