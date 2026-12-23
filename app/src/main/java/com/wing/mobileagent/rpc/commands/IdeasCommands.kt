package com.wing.mobileagent.rpc.commands

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.core.long
import com.wing.mobileagent.core.string
import com.wing.mobileagent.core.stringOrNull
import com.wing.mobileagent.data.IdeasStore
import com.wing.mobileagent.data.RecordEntity
import com.wing.mobileagent.data.RecordStore
import com.wing.mobileagent.data.TodoEntity
import com.wing.mobileagent.data.TodoStore
import com.wing.mobileagent.rpc.RpcRegistry
import com.wing.mobileagent.rpc.notFound
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put

/** Ideas: ideas.* (mobile-agent only). */
fun RpcRegistry.defineIdeasCommands(ideasStore: IdeasStore) {
    val needsDescription: (JsonObject) -> Unit = {
        require(it.string("description")?.isNotBlank() == true) { tr("description 不能为空", "description is required") }
    }
    define("ideas.list") { _, _ -> ideasList(ideasStore) }
    define("ideas.get", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> ideasGet(ideasStore, params) }
    define("ideas.create", setOf("title", "description"), check = needsDescription) { params, _ -> ideasCreate(ideasStore, params) }
    define("ideas.update", setOf("id", "title", "description"), check = { requireParam(it, "id"); needsDescription(it) }) { params, _ ->
        ideasUpdate(ideasStore, params)
    }
    define("ideas.delete", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> ideasDelete(ideasStore, params) }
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

/** Todos: todo.* (mobile-agent only). */
fun RpcRegistry.defineTodoCommands(todoStore: TodoStore) {
    val needsText: (JsonObject) -> Unit = {
        require(it.string("text")?.isNotBlank() == true) { tr("text 不能为空", "text is required") }
    }
    define("todo.list") { _, _ -> todoList(todoStore) }
    define("todo.get", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> todoGet(todoStore, params) }
    define("todo.add", setOf("text"), check = needsText) { params, _ -> todoAdd(todoStore, params) }
    define("todo.update", setOf("id", "text", "done"), check = {
        requireParam(it, "id")
        require(it["text"] != null || it["done"] != null) { tr("text 与 done 至少提供一项", "text or done is required") }
        if (it["text"] != null) needsText(it)
    }) { params, _ -> todoUpdate(todoStore, params) }
    define("todo.delete", setOf("id"), check = { requireParam(it, "id") }) { params, _ -> todoDelete(todoStore, params) }
}

private suspend fun ideasList(ideasStore: IdeasStore): JsonObject {
    val ideas = ideasStore.list().map { idea ->
        buildJsonObject {
            put("id", idea.id)
            put("title", idea.title)
            put("description", idea.description)
            put("createdAt", idea.createdAt)
            put("updatedAt", idea.updatedAt)
        }
    }
    return buildJsonObject { put("ideas", json.encodeToJsonElement(ideas)) }
}

private suspend fun ideasGet(ideasStore: IdeasStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    val idea = ideasStore.get(id) ?: throw notFound(tr("灵感记忆不存在: $id", "No such idea: $id"))
    return buildJsonObject {
        put("idea", buildJsonObject {
            put("id", idea.id)
            put("title", idea.title)
            put("description", idea.description)
            put("createdAt", idea.createdAt)
            put("updatedAt", idea.updatedAt)
        })
    }
}

private suspend fun ideasDelete(ideasStore: IdeasStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    if (!ideasStore.delete(id)) throw notFound(tr("灵感记忆不存在: $id", "No such idea: $id"))
    return ok()
}

private suspend fun ideasCreate(ideasStore: IdeasStore, params: JsonObject): JsonObject {
    val title = params.string("title")?.takeIf { it.isNotBlank() } ?: tr("未命名记忆", "Untitled idea")
    val description = params.string("description")!!.trim()
    val id = ideasStore.create(title, description)
    return buildJsonObject { put("id", id) }
}

private suspend fun ideasUpdate(ideasStore: IdeasStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    val title = params.string("title")?.takeIf { it.isNotBlank() } ?: tr("未命名记忆", "Untitled idea")
    val description = params.string("description")!!.trim()
    if (!ideasStore.update(id, title, description)) throw notFound(tr("灵感记忆不存在: $id", "No such idea: $id"))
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

private fun todoJson(todo: TodoEntity): JsonObject =
    buildJsonObject {
        put("id", todo.id)
        put("text", todo.text)
        put("done", todo.done)
        put("createdAt", todo.createdAt)
    }

private suspend fun todoList(todoStore: TodoStore): JsonObject {
    val todos = todoStore.list().map { todoJson(it) }
    return buildJsonObject { put("todos", json.encodeToJsonElement(todos)) }
}

private suspend fun todoGet(todoStore: TodoStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    val todo = todoStore.get(id) ?: throw notFound(tr("待办不存在: $id", "No such todo: $id"))
    return buildJsonObject { put("todo", todoJson(todo)) }
}

private suspend fun todoAdd(todoStore: TodoStore, params: JsonObject): JsonObject {
    val text = params.string("text")?.trim()
        ?: throw IllegalArgumentException(tr("text 不能为空", "text is required"))
    val id = todoStore.add(text)
    return buildJsonObject { put("id", id) }
}

private suspend fun todoUpdate(todoStore: TodoStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    val text = params["text"]?.let { it.stringOrNull()?.takeIf { s -> s.isNotBlank() }?.trim() }
    if (params["text"] != null && text == null) {
        throw IllegalArgumentException(tr("text 不能为空", "text is required"))
    }
    val done = params["done"]?.let { value ->
        (value as? JsonPrimitive)?.content?.toBooleanStrictOrNull()
            ?: throw IllegalArgumentException(tr("done 必须为 true 或 false", "done must be true or false"))
    }
    if (!todoStore.update(id, text, done)) throw notFound(tr("待办不存在: $id", "No such todo: $id"))
    return ok()
}

private suspend fun todoDelete(todoStore: TodoStore, params: JsonObject): JsonObject {
    val id = params.long("id") ?: throw IllegalArgumentException(tr("id 不能为空", "id is required"))
    if (!todoStore.delete(id)) throw notFound(tr("待办不存在: $id", "No such todo: $id"))
    return ok()
}
