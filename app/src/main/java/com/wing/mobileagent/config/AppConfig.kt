package com.wing.mobileagent.config

import android.content.Context
import java.io.File

object AppConfig {
    const val HOST = "127.0.0.1"
    const val PORT = 18766
    const val BASE_URL = "http://$HOST:$PORT"

    const val CMD_CHAT_SEND = "chat.send"
    const val CMD_AGENT_LIST = "agent.list"
    const val CMD_AGENT_GET = "agent.get"
    const val CMD_AGENT_SAVE = "agent.save"
    const val CMD_AGENT_DELETE = "agent.delete"
    const val CMD_AGENT_TOOLS = "agent.tools"
    const val CMD_AGENT_DRAFT = "agent.draft"
    const val CMD_UI_COMMAND = "ui.command"
    const val CMD_ASR_ONCE = "asr.once"
    const val CMD_ROUTE_LIST = "route.list"
    const val CMD_ROUTE_RECENT = "route.recent"
    const val CMD_TRASH_LIST = "trash.list"
    const val CMD_TRASH_RESTORE = "trash.restore"
    const val CMD_TRASH_PURGE = "trash.purge"
    const val CMD_SESSION_LIST = "session.list"
    const val CMD_SESSION_DELETE = "session.delete"
    const val CMD_SESSION_RENAME = "session.rename"
    const val CMD_MESSAGE_LIST = "message.list"
    const val CMD_MODELS_CAPABILITIES = "models.capabilities"
    const val CMD_FS_READ = "fs.read"
    const val CMD_STORAGE_ACCESS = "storage.access"
    const val CMD_APP_STORAGE = "app.storage"
    const val CMD_CONFIG_GET = "config.get"
    const val CMD_CONFIG_SET = "config.set"
    const val CMD_CONFIG_PROVIDERS_GET = "config.providers.get"
    const val CMD_CONFIG_PROVIDERS_UPSERT = "config.providers.upsert"
    const val CMD_CONFIG_PROVIDERS_PRESETS = "config.providers.presets"
    const val CMD_CONTROL_CONFIRM = "control.confirm"
    const val CMD_NOTE_LIST = "note.list"
    const val CMD_NOTE_GET = "note.get"
    const val CMD_NOTE_DELETE = "note.delete"
    const val CMD_NOTE_CREATE = "note.create"
    const val CMD_NOTE_UPDATE = "note.update"
    const val CMD_RECORD_LIST = "record.list"
    const val CMD_RECORD_GET = "record.get"
    const val CMD_RECORD_ADD = "record.add"
    const val CMD_RECORD_UPDATE = "record.update"
    const val CMD_RECORD_DELETE = "record.delete"
    const val CMD_VOICE_CREATE = "voice.create"
    const val CMD_VOICE_LIST = "voice.list"
    const val CMD_VOICE_GET = "voice.get"
    const val CMD_VOICE_TRANSCRIBE = "voice.transcribe"
    const val CMD_VOICE_UPDATE = "voice.update"
    const val CMD_VOICE_DELETE = "voice.delete"
}

class AppPaths(context: Context) {
    val files: File = context.filesDir
    val providersDir: File = File(files, "providers")
    val llmProvidersFile: File = File(providersDir, "llm.json")
    val asrProvidersFile: File = File(providersDir, "asr.json")
    val t9nProvidersFile: File = File(providersDir, "t9n.json")
    val webProvidersFile: File = File(providersDir, "web.json").also { web ->
        // Briefly named "search" before agent-specs settled on "web": move it once.
        val old = File(providersDir, "search.json")
        if (old.exists() && !web.exists()) old.renameTo(web)
    }
    val memoryFile: File = File(files, "memory.json")
    val permissionsFile: File = File(files, "permissions.json")
    val workspacesRoot: File = File(files, "workspaces/default")
    val voicesDir: File = File(files, "voices")
}
