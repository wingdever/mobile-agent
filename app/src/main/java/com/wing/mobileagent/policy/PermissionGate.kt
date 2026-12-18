package com.wing.mobileagent.policy

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.tools.ToolNames
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import java.io.File
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext

/**
 * The active Agent Profile's per-tool levels for the running turn. Carried in
 * the coroutine context so tools keep calling [PermissionGate.authorize]
 * unchanged; like agent's applyProfilePermissions, a profile entry overrides
 * permissions.json and unnamed tools fall back to it.
 */
class ProfilePermissions(val tools: Map<String, String>) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<ProfilePermissions>
}

/** The conversation a turn runs in, for tools that must not act on it. */
class CurrentSession(val id: Long) : AbstractCoroutineContextElement(Key) {
    companion object Key : CoroutineContext.Key<CurrentSession>
}

@Serializable
data class PermissionsConfig(
    val default: String = "ask",
    val tools: Map<String, String> = emptyMap(),
)

class PermissionGate(private val file: File, private val approvals: ApprovalBus) {
    private val json = JsonCodec.json
    private var config: PermissionsConfig = template()

    init {
        if (file.exists()) {
            val loaded = runCatching {
                json.decodeFromString<PermissionsConfig>(file.readText())
            }.getOrDefault(template())
            // 用当前模板合并旧配置：default 取模板（避免旧文件把未知工具卡成 ask），
            // 用户在文件里显式设置的工具项优先保留。合并后写回完成迁移。
            config = PermissionsConfig(
                default = template().default,
                // Keys saved before the snake_case rename (fs.delete) carry over.
                tools = template().tools + loaded.tools.mapKeys { ToolNames.canonical(it.key) },
            )
            save()
        } else {
            save()
        }
    }

    private fun template(): PermissionsConfig = PermissionsConfig(
        default = "allow",
        tools = mapOf(
            // note.* / record.* levels live in their Agent Profiles (assets/agents).
            "fs_delete" to "ask",
            // Tools that change the app itself ask unless a profile decides
            // otherwise (the UI assistant allows ui_act; the manager asks).
            "ui_act" to "ask",
            "app_settings_set" to "ask",
            "app_agents_save" to "ask",
            "app_agents_delete" to "ask",
            "app_sessions_rename" to "ask",
            "app_sessions_trash" to "ask",
        ),
    )

    fun save() {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(PermissionsConfig.serializer(), config))
    }

    fun levelFor(tool: String): String = config.tools[tool] ?: config.default

    suspend fun authorize(
        tool: String,
        arguments: String,
        emit: (RpcEvent) -> Unit,
        display: String? = null,
        warning: String? = null,
    ): Boolean {
        val level = coroutineContext[ProfilePermissions]?.tools?.get(tool) ?: levelFor(tool)
        return when (level) {
            "allow" -> true
            "deny" -> false
            else -> approvals.request(tool, arguments, emit, display, warning).await()
        }
    }
}
