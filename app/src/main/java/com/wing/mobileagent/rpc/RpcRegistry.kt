package com.wing.mobileagent.rpc

import com.wing.mobileagent.config.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One command: its allowed parameter names, extra checks, and handler. */
class RpcCommand(
    val name: String,
    val params: Set<String>,
    val check: (JsonObject) -> Unit,
    val handler: suspend (JsonObject, (RpcEvent) -> Unit) -> JsonElement,
)

/**
 * The command registry, after agent's `core/rpc/registry.js`: each area
 * defines its commands with [define] (see `rpc/commands/`), and [handle]
 * validates and dispatches. Unknown commands and unknown parameters are
 * refused. The names registered here are the RPC list in agent-specs
 * `fixtures/v1/impl/mobile-agent.json`.
 */
class RpcRegistry {
    private val commands = LinkedHashMap<String, RpcCommand>()

    fun define(
        name: String,
        params: Set<String> = emptySet(),
        check: (JsonObject) -> Unit = {},
        handler: suspend (params: JsonObject, emit: (RpcEvent) -> Unit) -> JsonElement,
    ) {
        require(name !in commands) { "duplicate rpc command \"$name\"" }
        commands[name] = RpcCommand(name, params, check, handler)
    }

    val names: Set<String> get() = commands.keys

    fun params(name: String): Set<String>? = commands[name]?.params

    /**
     * One command as agent's `control.catalog` lists it: name and domain, and
     * with [withParams] a JSON Schema of the parameters (names only here: any
     * value, nothing else allowed).
     */
    fun descriptor(name: String, withParams: Boolean): JsonObject? {
        val command = commands[name] ?: return null
        return buildJsonObject {
            put("name", command.name)
            put("domain", command.name.substringBefore('.'))
            if (withParams) put("params", buildJsonObject {
                put("type", "object")
                put("properties", buildJsonObject { command.params.sorted().forEach { put(it, buildJsonObject {}) } })
                put("additionalProperties", false)
            })
        }
    }

    /** control.catalog: every command, sorted by name, optionally one domain. */
    fun catalog(domain: String?, withParams: Boolean): JsonArray = buildJsonArray {
        commands.keys.sorted()
            .filter { domain == null || it.substringBefore('.') == domain }
            .forEach { add(descriptor(it, withParams)!!) }
    }

    /** The result: an object, or an array for list reads (as agent). */
    suspend fun handle(request: RpcRequest, emit: (RpcEvent) -> Unit): JsonElement {
        val command = commands[request.fn]
            ?: throw RpcException(RpcErrorCode.UNKNOWN_COMMAND, tr("未知命令: ${request.fn}", "Unknown command: ${request.fn}"))
        val unknown = request.params.keys - command.params
        require(unknown.isEmpty()) { tr("未知参数: ${unknown.joinToString()}", "Unknown parameters: ${unknown.joinToString()}") }
        command.check(request.params)
        return command.handler(request.params, emit)
    }
}
