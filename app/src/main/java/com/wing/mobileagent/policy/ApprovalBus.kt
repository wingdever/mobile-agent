package com.wing.mobileagent.policy

import com.wing.mobileagent.rpc.RpcEvent
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class ApprovalBus {
    private val pending = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    fun request(
        tool: String,
        arguments: String,
        emit: (RpcEvent) -> Unit,
        display: String? = null,
        warning: String? = null,
    ): Deferred<Boolean> {
        val confirmationId = UUID.randomUUID().toString()
        val deferred = CompletableDeferred<Boolean>()
        pending[confirmationId] = deferred
        emit(
            RpcEvent(
                type = "approval-request",
                payload = buildJsonObject {
                    put("id", confirmationId)
                    put("name", tool)
                    put("arguments", arguments)
                    put("permission", "ask")
                    if (!display.isNullOrBlank()) put("display", display)
                    if (!warning.isNullOrBlank()) put("warning", warning)
                },
            ),
        )
        return deferred
    }

    fun confirm(confirmationId: String, approved: Boolean = true): Boolean =
        pending.remove(confirmationId)?.complete(approved) ?: false
}
