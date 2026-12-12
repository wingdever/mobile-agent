package com.wing.mobileagent.rpc

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class RpcRequest(
    val fn: String,
    val params: JsonObject = JsonObject(emptyMap()),
    val callId: String? = null,
)

data class RpcEvent(val type: String, val payload: JsonObject) {
    fun toJsonObject(): JsonObject = buildJsonObject {
        put("type", type)
        payload.forEach { (key, value) -> put(key, value) }
    }
}
