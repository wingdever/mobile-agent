package com.wing.mobileagent.rpc.commands

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.data.NoteStore
import com.wing.mobileagent.data.RecordEntity
import com.wing.mobileagent.data.RecordStore
import com.wing.mobileagent.rpc.RpcRegistry
import com.wing.mobileagent.rpc.notFound
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** Ideas: note.* (mobile-agent only). */
fun RpcRegistry.defineNoteCommands(noteStore: NoteStore) {
    val needsDescription: (JsonObject) -> Unit = {
        require(it.string("description")?.isNotBlank() == true) { tr("description 不能为空", "description is required") }
    }
    define("note.list") { _, _ -> noteList(noteStore) }
    define("note.get", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> noteGet(noteStore, params) }
    define("note.create", setOf("title", "description"), check = needsDescription) { params, _ -> noteCreate(noteStore, params) }
    define("note.update", setOf("id", "title", "description"), check = { requireParam(it, "id"); needsDescription(it) }) { params, _ ->
        noteUpdate(noteStore, params)
    }
    define("note.delete", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> noteDelete(noteStore, params) }
}

/** Journal entries: record.* (mobile-agent only). */
fun RpcRegistry.defineRecordCommands(recordStore: RecordStore) {
    val needsEvent: (JsonObject) -> Unit = {
        require(it.string("event")?.isNotBlank() == true) { tr("event 不能为空", "event is required") }
    }
    define("record.list") { _, _ -> recordList(recordStore) }
    define("record.get", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> recordGet(recordStore, params) }
    define("record.add", setOf("event"), check = needsEvent) { params, _ -> recordAdd(recordStore, params) }
    define("record.update", setOf("id", "event"), check = { requireParam(it, "id"); needsEvent(it) }) { params, _ ->
        recordUpdate(recordStore, params)
    }
    define("record.delete", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> recordDelete(recordStore, params) }
}

private suspend fun noteList(noteStore: NoteStore): JsonObject {
    val notes = noteStore.list().map { note ->
        buildJsonObject {
            put("id", note.id)
            put("title", note.title)
            put("description", note.description)
            put("createdAt", note.createdAt)
            put("updatedAt", note.updatedAt)
        }
    }
    return buildJsonObject { put("notes", json.encodeToJsonElement(notes)) }
}

private suspend fun noteGet(noteStore: NoteStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    val note = noteStore.get(id) ?: throw notFound(tr("笔记不存在: $id", "No such note: $id"))
    return buildJsonObject {
        put("note", buildJsonObject {
            put("id", note.id)
            put("title", note.title)
            put("description", note.description)
            put("createdAt", note.createdAt)
            put("updatedAt", note.updatedAt)
        })
    }
}

private suspend fun noteDelete(noteStore: NoteStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    if (!noteStore.delete(id)) throw notFound(tr("笔记不存在: $id", "No such note: $id"))
    return ok()
}

private suspend fun noteCreate(noteStore: NoteStore, params: JsonObject): JsonObject {
    val title = params.string("title")?.takeIf { it.isNotBlank() } ?: tr("未命名记忆", "Untitled idea")
    val description = params.string("description")!!.trim()
    val id = noteStore.create(title, description)
    return buildJsonObject { put("id", id) }
}

private suspend fun noteUpdate(noteStore: NoteStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    val title = params.string("title")?.takeIf { it.isNotBlank() } ?: tr("未命名记忆", "Untitled idea")
    val description = params.string("description")!!.trim()
    if (!noteStore.update(id, title, description)) throw notFound(tr("笔记不存在: $id", "No such note: $id"))
    return ok()
}

private fun recordJson(record: RecordEntity): JsonObject =
    buildJsonObject {
        put("id", record.id)
        put("time", record.time)
        put("event", record.event)
    }

private suspend fun recordList(recordStore: RecordStore): JsonObject {
    val records = recordStore.list().map { recordJson(it) }
    return buildJsonObject { put("records", json.encodeToJsonElement(records)) }
}

private suspend fun recordGet(recordStore: RecordStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    val record = recordStore.get(id) ?: throw notFound(tr("记录不存在: $id", "No such journal entry: $id"))
    return buildJsonObject { put("record", recordJson(record)) }
}

private suspend fun recordDelete(recordStore: RecordStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    if (!recordStore.delete(id)) throw notFound(tr("记录不存在: $id", "No such journal entry: $id"))
    return ok()
}

private suspend fun recordAdd(recordStore: RecordStore, params: JsonObject): JsonObject {
    val event = params.string("event")?.takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException(tr("event 不能为空", "event is required"))
    val id = recordStore.add(event.trim())
    return buildJsonObject { put("id", id) }
}

private suspend fun recordUpdate(recordStore: RecordStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    val event = params.string("event")?.takeIf { it.isNotBlank() }
        ?: throw IllegalArgumentException(tr("event 不能为空", "event is required"))
    if (!recordStore.update(id, event.trim())) throw notFound(tr("记录不存在: $id", "No such journal entry: $id"))
    return ok()
}
