package com.wing.mobileagent.memory

import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.tools.MemoryTools
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MemoryStoreTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = 1000L
    private fun store() = MemoryStore(File(tmp.root, "memory.json")) { now++ }

    @Test fun addUpdateDeleteAndSurviveReload() {
        val store = store()
        val a = store.add("  用户叫小王，\n是前端工程师 ")
        assertEquals("用户叫小王， 是前端工程师", a.text)
        assertEquals(a, store.add("用户叫小王， 是前端工程师")) // same text: no duplicate
        val b = store.add("用户喜欢简短的回答")
        assertEquals(listOf(1L, 2L), store().list().map { it.id }) // read back from disk
        store.update(b.id, "用户喜欢详细的回答")
        assertEquals("用户喜欢详细的回答", store().list().last().text)
        assertTrue(store.delete(a.id))
        assertFalse(store.delete(a.id))
        assertEquals(3L, store.add("新的一条").id) // ids are not reused
        store.clear()
        assertTrue(store().list().isEmpty())
    }

    @Test fun refusesEmptyLongAndTooMany() {
        val store = store()
        assertThrows(IllegalArgumentException::class.java) { store.add("   ") }
        assertThrows(IllegalArgumentException::class.java) { store.add("长".repeat(MemoryStore.MAX_CHARS + 1)) }
        assertThrows(IllegalArgumentException::class.java) { store.update(99, "x") }
        repeat(MemoryStore.MAX_ITEMS) { store.add("事实 $it") }
        assertThrows(IllegalStateException::class.java) { store.add("再多一条") }
    }

    @Test fun promptListsItemsWithIds() {
        val store = store()
        assertTrue(store.promptText().contains("(none yet)"))
        store.add("用户在杭州")
        val prompt = store.promptText()
        assertTrue(prompt.contains("[1] 用户在杭州"))
        assertTrue(prompt.contains("memory_save"))
    }

    @Test fun toolsSaveUpdateForget() = runBlocking {
        val store = store()
        val gate = PermissionGate(File(tmp.root, "permissions.json"), ApprovalBus())
        val tools = MemoryTools(store, gate)
        fun call(name: String, args: String) = runBlocking { tools.execute(ToolCall("c", name, args)) {} }
        assertEquals("Remembered [1] 用户养了一只猫", call("memory_save", """{"text":"用户养了一只猫"}"""))
        assertEquals("Updated [1] 用户养了两只猫", call("memory_update", """{"id":"1","text":"用户养了两只猫"}"""))
        assertEquals("Forgot [1]", call("memory_forget", """{"id":"[1]"}"""))
        assertTrue(call("memory_forget", """{"id":"1"}""").startsWith("No such memory"))
        assertTrue(call("memory_save", """{"text":""}""").startsWith("error:"))
        assertTrue(store.list().isEmpty())
    }
}
