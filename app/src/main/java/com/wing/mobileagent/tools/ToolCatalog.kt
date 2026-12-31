package com.wing.mobileagent.tools

import com.wing.mobileagent.agents.AgentProfile
import com.wing.mobileagent.agents.PageAgents
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.core.obj
import com.wing.mobileagent.core.string
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * Every tool the runtime has, narrowed per turn to what the Agent Profile
 * lists. The tools are declared as data in assets/tools ([definitions]); the
 * classes here only run them. `root` is the session's bound device folder
 * (null = app workspace): with one, the session holds the fs.folder grant.
 */
class ToolCatalog(
    private val definitions: ToolDefinitions,
    private val files: ToolRegistry,
    private val ideas: IdeasTools,
    private val records: RecordTools,
    private val ui: UiTools,
    private val app: AppTools,
    private val web: WebTools,
    private val memory: MemoryTools? = null,
    private val ssh: SshTools? = null,
    private val contacts: ContactTools? = null,
    private val todos: TodoTools? = null,
) {
    /** Set by the runtime host after AgentCore exists; runs a forwarded task for page agents. */
    var delegate: (suspend (target: String, request: String, emit: (RpcEvent) -> Unit) -> String)? = null
    /**
     * [withWeb]: 智能搜索 is on for this turn, so web.* joins whatever the profile lists.
     * [withMemory]: memory across chats is on, so every agent gets memory.*; those
     * tools are not listed in the agent editor since no profile chooses them.
     */
    fun specs(profile: AgentProfile, root: File?, withWeb: Boolean = false, withMemory: Boolean = false): List<JsonObject> {
        val allowed = profile.tools.toSet() + if (withWeb) WEB_TOOLS else emptySet()
        val chosen = available(root).filter { it.name in allowed }
        val remembered = if (withMemory && memory != null) definitions.inGroup("memory") else emptyList()
        return (chosen + remembered).map { it.spec() }
    }

    /**
     * Every tool a profile may list, with its group id (fs, note…), for the agent editor.
     * Folder-only fs.* tools exist only with a bound root, so list as if bound.
     */
    fun describe(): List<ToolInfo> = available(LISTING_ROOT).map { ToolInfo(it.name, it.description, it.group) }

    fun names(): Set<String> = available(LISTING_ROOT).map { it.name }.toSet()

    /** Tools a profile can choose (memory.* is not one), given the session's grants. */
    private fun available(root: File?): List<ToolDefinition> {
        val grants = if (root != null) setOf(GRANT_FOLDER) else emptySet()
        return definitions.all.filter { it.group != "memory" && grants.containsAll(it.requires) }
    }

    /** Only tools offered this turn run; anything else the model names is refused. */
    suspend fun execute(call: ToolCall, offered: Set<String>, root: File?, emit: (RpcEvent) -> Unit): String {
        if (call.name !in offered) return "unknown tool: ${call.name}"
        if (call.name == PageAgents.FORWARD_TOOL) {
            val args = runCatching { JsonCodec.json.parseToJsonElement(call.arguments) as? JsonObject }.getOrNull()
            val target = args?.string("target").orEmpty().trim()
            val request = args?.string("request").orEmpty().trim()
            if (target.isEmpty() || request.isEmpty()) return "target and request are required"
            return delegate?.invoke(target, request, emit) ?: "forwarding is unavailable"
        }
        return when {
            call.name.startsWith("ideas_") -> ideas.execute(call, emit)
            call.name.startsWith("record_") -> records.execute(call, emit)
            call.name.startsWith("todo_") -> todos?.execute(call, emit) ?: "unknown tool: ${call.name}"
            call.name.startsWith("ui_") -> ui.execute(call, emit)
            call.name.startsWith("app_") -> app.execute(call, emit)
            call.name in WebTools.TOOLS -> web.execute(call, emit)
            call.name.startsWith("memory_") && memory != null -> memory.execute(call, emit)
            call.name.startsWith("ssh_") -> ssh?.execute(call, emit) ?: "unknown tool: ${call.name}"
            call.name.startsWith("contact_") -> contacts?.execute(call, emit) ?: "unknown tool: ${call.name}"
            else -> files.execute(call, root, emit)
        }
    }

    data class ToolInfo(val name: String, val description: String, val group: String)

    companion object {
        /** Held when the session is bound to a device folder. */
        const val GRANT_FOLDER = "fs.folder"

        /** Stand-in root for listing only; never used to run a tool. */
        private val LISTING_ROOT = File("/")

        val WEB_TOOLS = WebTools.TOOLS

        fun JsonObject.toolName(): String? = obj("function")?.string("name")
    }
}
