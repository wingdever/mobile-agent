package com.wing.mobileagent.core

import com.wing.mobileagent.agents.DirProfileStore
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.data.FakeChatDao
import com.wing.mobileagent.storage.DeviceStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class SessionForkTest {
    private fun store(dao: FakeChatDao) = ConversationStore(
        dao,
        ProfileRegistry(listOf(DirProfileStore(File("src/main/assets/agents")))),
        unused<DeviceStorage>(),
    )

    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T> unused(): T {
        val f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }
        val u = f.get(null)
        return u.javaClass.getMethod("allocateInstance", Class::class.java).invoke(u, T::class.java) as T
    }

    @Test fun forkBeforeLastUserFreezesInheritedHistory() = runBlocking {
        val dao = FakeChatDao()
        val s = store(dao)
        val parent = s.createSession("parent", 1L, null, "main")
        val turn1 = s.startTurn(parent, 1L)
        val step1 = s.startStep(turn1, 0, 1L)
        s.addMessage(step1, "user", "q1", 1L)
        s.addMessage(step1, "assistant", "a1", 1L)
        s.finishTurn(turn1, parent, "succeeded", 1L)
        val turn2 = s.startTurn(parent, 2L)
        val step2 = s.startStep(turn2, 0, 2L)
        s.addMessage(step2, "user", "q2", 2L)
        s.addMessage(step2, "assistant", "a2", 2L)
        s.finishTurn(turn2, parent, "succeeded", 2L)

        val row = s.forkSession(parent, "before-last-user")
        val child = row.long("id")!!
        assertEquals(listOf("q1", "a1"), s.surface(child).map { it.string("content") })
        assertEquals(s.systemPrompt(parent), s.systemPrompt(child))

        val turn3 = s.startTurn(parent, 3L)
        val step3 = s.startStep(turn3, 0, 3L)
        s.addMessage(step3, "user", "q3", 3L)
        assertEquals(listOf("q1", "a1", "q2", "a2", "q3"), s.surface(parent).map { it.string("content") })
        assertEquals(listOf("q1", "a1"), s.surface(child).map { it.string("content") })
    }
}
