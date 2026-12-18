package com.wing.mobileagent.tools

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.core.obj
import com.wing.mobileagent.core.string
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * Every tool the runtime has, narrowed per turn to what the Agent Profile
 * lists. `root` is the session's bound device folder (null = app workspace);
 * the file tool group decides which fs.* tools exist for it.
 */
class ToolCatalog(
    private val files: ToolRegistry,
    private val notes: NoteTools,
    private val records: RecordTools,
    private val ui: UiTools,
    private val app: AppTools,
    private val web: WebTools,
    private val memory: MemoryTools? = null,
) {
    /**
     * [withWeb]: 智能搜索 is on for this turn, so web.* joins whatever the profile lists.
     * [withMemory]: memory across chats is on, so every agent gets memory.*; those
     * tools are not listed in the agent editor since no profile chooses them.
     */
    fun specs(profile: AgentProfile, root: File?, withWeb: Boolean = false, withMemory: Boolean = false): List<JsonObject> {
        val allowed = profile.tools.toSet() + if (withWeb) WEB_TOOLS else emptySet()
        val chosen = all(root).filter { it.toolName() in allowed }
        return if (withMemory && memory != null) chosen + memory.specs() else chosen
    }

    /**
     * Every tool a profile may list, with its group, for the agent editor.
     * Folder-only fs.* tools exist only with a bound root, so list as if bound.
     */
    fun describe(): List<ToolInfo> = all(LISTING_ROOT).mapNotNull { spec ->
        val name = spec.toolName() ?: return@mapNotNull null
        ToolInfo(name, spec.obj("function")?.string("description").orEmpty(), groupOf(name))
    }

    fun names(): Set<String> = all(LISTING_ROOT).mapNotNull { it.toolName() }.toSet()

    private fun all(root: File?): List<JsonObject> =
        files.specs(root) + notes.specs() + records.specs() + ui.specs() + app.specs() + web.specs()

    /** Only tools offered this turn run; anything else the model names is refused. */
    suspend fun execute(call: ToolCall, offered: Set<String>, root: File?, emit: (RpcEvent) -> Unit): String {
        if (call.name !in offered) return "unknown tool: ${call.name}"
        return when {
            call.name.startsWith("note.") -> notes.execute(call, emit)
            call.name.startsWith("record.") -> records.execute(call, emit)
            call.name.startsWith("ui.") -> ui.execute(call, emit)
            call.name.startsWith("app.") -> app.execute(call, emit)
            call.name in WebTools.TOOLS -> web.execute(call, emit)
            call.name.startsWith("memory.") && memory != null -> memory.execute(call, emit)
            else -> files.execute(call, root, emit)
        }
    }

    data class ToolInfo(val name: String, val description: String, val group: String)

    companion object {
        /** Stand-in root for listing only; never used to run a tool. */
        private val LISTING_ROOT = File("/")

        val WEB_TOOLS = WebTools.TOOLS

        fun JsonObject.toolName(): String? = obj("function")?.string("name")

        fun groupOf(name: String): String = when (if (name in WebTools.TOOLS) "web" else name.substringBefore('.')) {
            "fs" -> "文件"
            "note" -> "灵感记忆"
            "record" -> "日常记录"
            "ui" -> "界面操作"
            "app" -> "应用管理"
            "web" -> "联网搜索"
            "memory" -> "记忆"
            else -> "其他"
        }
    }
}
