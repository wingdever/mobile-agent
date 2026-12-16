package com.wing.mobileagent.policy

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import java.io.File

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
                tools = template().tools + loaded.tools,
            )
            save()
        } else {
            save()
        }
    }

    private fun template(): PermissionsConfig = PermissionsConfig(
        default = "allow",
        tools = mapOf(
            "fs.delete" to "ask",
            "note.list" to "allow",
            "note.read" to "allow",
            "note.create" to "allow",
            "note.update" to "allow",
            "note.delete" to "ask",
            "record.list" to "allow",
            "record.read" to "allow",
            "record.add" to "allow",
            "record.update" to "allow",
            "record.delete" to "ask",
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
        return when (levelFor(tool)) {
            "allow" -> true
            "deny" -> false
            else -> approvals.request(tool, arguments, emit, display, warning).await()
        }
    }
}
