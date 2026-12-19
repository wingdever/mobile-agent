package com.wing.mobileagent.config

import android.content.Context
import java.io.File

object AppConfig {
    const val HOST = "127.0.0.1"
    const val PORT = 18766
    const val BASE_URL = "http://$HOST:$PORT"
}

class AppPaths(context: Context) {
    val files: File = context.filesDir
    val providersDir: File = File(files, "providers")
    val llmProvidersFile: File = File(providersDir, "llm.json")
    val asrProvidersFile: File = File(providersDir, "asr.json")
    val t9nProvidersFile: File = File(providersDir, "t9n.json")
    val webProvidersFile: File = File(providersDir, "web.json")
    val memoryFile: File = File(files, "memory.json")
    val permissionsFile: File = File(files, "permissions.json")
    val workspacesRoot: File = File(files, "workspaces/default")
    val voicesDir: File = File(files, "voices")
}
