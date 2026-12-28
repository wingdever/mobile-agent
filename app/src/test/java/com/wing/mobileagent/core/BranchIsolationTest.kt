package com.wing.mobileagent.core

import com.wing.mobileagent.agents.DirProfileStore
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.data.FakeChatDao
import com.wing.mobileagent.storage.DeviceStorage
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

class BranchIsolationTest {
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

    @Test fun branchSharesPrefixWithoutFollowingLaterParentMessages() = runBlocking {
        val dao = FakeChatDao()
        val s = store(dao)
        val parent = s.createSession("parent", 1L, null, "main")
        val first = s.startGroup(parent)
        s.append(parent, first, "user", "q1", 1L)
        s.append(parent, first, "assistant", "a1", 2L)
        val prefix = dao.messages.last().id
        val second = s.startGroup(parent)
        s.append(parent, second, "user", "q2", 3L)

        val child = s.branchSession(parent, prefix).long("id")!!
        assertEquals(listOf("q1", "a1"), s.surface(child).map { it.string("content") })
        assertEquals(s.systemPrompt(parent), s.systemPrompt(child))

        // Continuing the parent does not change the child's tail.
        s.append(parent, second, "assistant", "a2", 4L)
        assertEquals(listOf("q1", "a1", "q2", "a2"), s.surface(parent).map { it.string("content") })
        assertEquals(listOf("q1", "a1"), s.surface(child).map { it.string("content") })
    }
}
