package com.wing.mobileagent.rpc.commands

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.long
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

// Helpers shared by the command areas.

internal val json = JsonCodec.json

internal const val MAX_READ = 200000

internal val PROVIDER_TYPES = setOf("llm", "asr", "t9n", "web")

internal fun ok(): JsonObject = buildJsonObject { put("ok", true) }

/** Agent's write commands wrap their fields in `payload`. */
internal fun payload(params: JsonObject): JsonObject =
    params["payload"] as? JsonObject ?: throw IllegalArgumentException(tr("payload 须为对象", "payload must be an object"))

internal fun requireParam(params: JsonObject, key: String) =
    require(params[key] != null) { tr("$key 不能为空", "$key is required") }

internal fun idOf(params: JsonObject): Long =
    params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
