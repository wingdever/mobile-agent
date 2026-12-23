package com.wing.mobileagent.tools

import com.wing.mobileagent.data.TodoDao
import com.wing.mobileagent.data.TodoEntity
import com.wing.mobileagent.data.TodoStore
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.policy.ProfilePermissions
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.rpc.RpcRequest
import com.wing.mobileagent.rpc.commands.defineTodoCommands
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class TodoToolsTest {
    @get:Rule val tmp = TemporaryFolder()

    private val dao = FakeTodoDao()
    private val store = TodoStore(dao)
    private val permissions by lazy { PermissionGate(File(tmp.root, "permissions.json"), ApprovalBus()) }
    private val tools by lazy { TodoTools(store, permissions) }
    private val rpc = com.wing.mobileagent.rpc.RpcRegistry().apply { defineTodoCommands(store) }

    private suspend fun call(fn: String, params: JsonObject = JsonObject(emptyMap())): JsonObject =
        rpc.handle(RpcRequest(fn, params), {}).jsonObject

    private fun emitNone(@Suppress("UNUSED_PARAMETER") e: RpcEvent) {}

    @Test fun rpcAddsListsUpdatesAndDeletesTodos() = runBlocking {
        val id = call("todo.add", buildJsonObject { put("text", "买牛奶") })["id"]!!.jsonPrimitive.long
        val created = store.get(id)!!
        assertFalse(created.done)
        assertTrue(created.createdAt > 0)

        // Order: unfinished first, newest first within each group.
        dao.insertTodo(TodoEntity(text = "旧待办", done = false, createdAt = created.createdAt - 1000))
        dao.insertTodo(TodoEntity(text = "已完成", done = true, createdAt = created.createdAt + 1000))
        val list = call("todo.list")["todos"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }
        assertEquals(listOf("买牛奶", "旧待办", "已完成"), list)

        call("todo.update", buildJsonObject { put("id", id); put("done", true) })
        val done = store.get(id)!!
        assertTrue(done.done)
        assertEquals("买牛奶", done.text)
        assertEquals(created.createdAt, done.createdAt)
        val afterDone = call("todo.list")["todos"]!!.jsonArray.map { it.jsonObject["text"]!!.jsonPrimitive.content }
        assertEquals(listOf("旧待办", "已完成", "买牛奶"), afterDone)

        call("todo.update", buildJsonObject { put("id", id); put("text", "买燕麦奶") })
        assertEquals("买燕麦奶", store.get(id)!!.text)
        assertTrue(store.get(id)!!.done)

        assertEquals("买燕麦奶", call("todo.get", buildJsonObject { put("id", id) })["todo"]!!.jsonObject["text"]!!.jsonPrimitive.content)
        call("todo.delete", buildJsonObject { put("id", id) })
        assertEquals(null, store.get(id))
    }

    @Test fun rpcRejectsInvalidArguments() = runBlocking {
        val id = call("todo.add", buildJsonObject { put("text", "回电话") })["id"]!!.jsonPrimitive.long
        assertTrue(runCatching { call("todo.add", buildJsonObject { put("text", "  ") }) }.isFailure)
        assertTrue(runCatching { call("todo.update", buildJsonObject { put("id", id) }) }.isFailure)
        assertTrue(runCatching { call("todo.update", buildJsonObject { put("id", id); put("done", "maybe") }) }.isFailure)
        assertTrue(runCatching { call("todo.get", buildJsonObject { put("id", 9999) }) }.isFailure)
    }

    @Test fun toolsAddToggleAndDeleteWithProfilePermissions() = runBlocking {
        val ctx = ProfilePermissions(mapOf("todo_delete" to "allow"))
        withContext(ctx) {
            val added = tools.execute(ToolCall("1", "todo_add", """{"text":"交报告"}"""), ::emitNone)
            assertTrue(added.startsWith("ok, todo id="))
            val id = added.substringAfter("todo id=").trim().toLong()
            val listed = tools.execute(ToolCall("2", "todo_list", "{}"), ::emitNone)
            assertTrue(listed.contains("交报告"))
            assertEquals("ok", tools.execute(ToolCall("3", "todo_update", """{"id":"$id","done":true}"""), ::emitNone))
            assertTrue(store.get(id)!!.done)
            assertEquals("ok", tools.execute(ToolCall("4", "todo_delete", """{"id":"$id"}"""), ::emitNone))
            assertEquals(null, store.get(id))
        }
    }

    private class FakeTodoDao : TodoDao {
        private val rows = linkedMapOf<Long, TodoEntity>()
        private var next = 1L

        override suspend fun listTodos(): List<TodoEntity> =
            rows.values.sortedWith(compareBy({ it.done }, { -it.createdAt }))

        override suspend fun getTodo(id: Long): TodoEntity? = rows[id]

        override suspend fun insertTodo(todo: TodoEntity): Long {
            val id = next++
            rows[id] = todo.copy(id = id)
            return id
        }

        override suspend fun updateTodo(id: Long, text: String, done: Boolean) {
            rows[id]?.let { rows[id] = it.copy(text = text, done = done) }
        }

        override suspend fun deleteTodo(id: Long) { rows.remove(id) }
    }
}
