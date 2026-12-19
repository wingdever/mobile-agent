package com.wing.mobileagent.rpc

import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * RPC error codes, after agent's `core/rpc/errors.js` (agent-specs
 * `docs/v1/rpc/events.md`, "error"): a client branches on `code`, people
 * read `error`, which here is translated.
 */
object RpcErrorCode {
    const val UNKNOWN_COMMAND = "unknown_command"
    const val INVALID_PARAMS = "invalid_params"
    const val PERMISSION_DENIED = "permission_denied"
    const val NOT_FOUND = "not_found"
    const val CANCELLED = "cancelled"
    const val INTERNAL = "internal"
}

class RpcException(val code: String, message: String) : IllegalArgumentException(message)

fun notFound(message: String) = RpcException(RpcErrorCode.NOT_FOUND, message)

/** A failed `require` is a bad parameter; anything unexpected is internal. */
fun errorCode(e: Throwable): String = when (e) {
    is RpcException -> e.code
    is CancellationException -> RpcErrorCode.CANCELLED
    is IllegalArgumentException -> RpcErrorCode.INVALID_PARAMS
    is SecurityException -> RpcErrorCode.PERMISSION_DENIED
    else -> RpcErrorCode.INTERNAL
}

/** The `error` event's payload: `{error, code}`. */
fun errorPayload(e: Throwable, fallback: String = "internal error"): JsonObject = buildJsonObject {
    put("error", e.message ?: fallback)
    put("code", errorCode(e))
}
