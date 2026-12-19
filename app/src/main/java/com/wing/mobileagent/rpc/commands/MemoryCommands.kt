package com.wing.mobileagent.rpc.commands

import com.wing.mobileagent.core.string
import com.wing.mobileagent.memory.MemoryItem
import com.wing.mobileagent.memory.MemoryStore
import com.wing.mobileagent.rpc.RpcRegistry
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Memory across chats: memory.* (mobile-agent only). */
fun RpcRegistry.defineMemoryCommands(memory: MemoryStore) {
    define("memory.list") { _, _ -> buildJsonObject { put("items", JsonArray(memory.list().map { memoryItem(it) })) } }
    define("memory.add", setOf("text")) { params, _ -> memoryItem(memory.add(params.string("text").orEmpty())) }
    define("memory.update", setOf("id", "text")) { params, _ -> memoryItem(memory.update(idOf(params), params.string("text").orEmpty())) }
    define("memory.delete", setOf("id")) { params, _ -> buildJsonObject { put("deleted", memory.delete(idOf(params))) } }
    define("memory.clear") { _, _ -> memory.clear(); ok() }
}

private fun memoryItem(item: MemoryItem) = buildJsonObject {
    put("id", item.id)
    put("text", item.text)
    put("createdAt", item.createdAt)
    put("updatedAt", item.updatedAt)
}
