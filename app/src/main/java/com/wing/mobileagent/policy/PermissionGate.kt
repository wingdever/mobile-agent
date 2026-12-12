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
            config = runCatching {
                json.decodeFromString<PermissionsConfig>(file.readText())
            }.getOrDefault(template())
        } else {
            save()
        }
    }

    private fun template(): PermissionsConfig = PermissionsConfig(
        default = "ask",
        tools = mapOf(
            "fs.read" to "allow",
            "fs.write" to "allow",
            "fs.list" to "allow",
        ),
    )

    fun save() {
        file.parentFile?.mkdirs()
        file.writeText(json.encodeToString(PermissionsConfig.serializer(), config))
    }

    fun levelFor(tool: String): String = config.tools[tool] ?: config.default

    suspend fun authorize(tool: String, arguments: String, emit: (RpcEvent) -> Unit): Boolean {
        return when (levelFor(tool)) {
            "allow" -> true
            "deny" -> false
            else -> approvals.request(tool, arguments, emit).await()
        }
    }
}
