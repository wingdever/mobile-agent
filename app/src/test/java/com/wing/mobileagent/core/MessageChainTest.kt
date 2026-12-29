package com.wing.mobileagent.core

import com.wing.mobileagent.agents.DirProfileStore
import com.wing.mobileagent.agents.ProfileRegistry
import com.wing.mobileagent.data.CallEntity
import com.wing.mobileagent.data.CompactionAnchorEntity
import com.wing.mobileagent.data.FakeChatDao
import com.wing.mobileagent.data.SessionTrash
import com.wing.mobileagent.storage.DeviceStorage
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MessageChainTest {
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

    private suspend fun twoTurns(s: ConversationStore, sessionId: Long) {
        val first = s.startGroup(sessionId)
        s.append(sessionId, first, "user", "q1", 1L)
        s.append(sessionId, first, "assistant", "a1", 2L)
        val second = s.startGroup(sessionId)
        s.append(sessionId, second, "user", "q2", 3L)
        s.append(sessionId, second, "assistant", "a2", 4L)
    }

    @Test fun branchReusesUserAndDiscardsOldTail() = runBlocking {
        val dao = FakeChatDao()
        val s = store(dao)
        val parent = s.createSession("parent", 1L, null, "main")
        twoTurns(s, parent)
        val user2 = dao.messages.last { it.role == "user" }.id

        s.discardSession(parent)
        val child = s.branchSession(parent, user2).long("id")!!
        assertEquals(1, s.listSessions().size)

        val group = s.startGroup(child)
        assertEquals(2, group.turnSeq)
        assertEquals(0, group.stepSeq)
        assertEquals(user2, group.turnId)
        s.append(child, group, "assistant", "a2-new", 5L)

        assertEquals(listOf("q1", "a1", "q2", "a2-new"), s.surface(child).map { it.string("content") })
        assertEquals(listOf("q1", "a1", "q2", "a2"), s.surface(parent).map { it.string("content") })
        assertEquals(listOf("user", "assistant", "user", "assistant", "assistant"), dao.messages.map { it.role })
        assertTrue(dao.messages.last().prevMessageId == user2)
        val sharedStep = dao.messages.first { it.id == user2 }.stepId!!
        assertEquals(listOf("q1", "a1"), s.listMessages(dao.messages.first().stepId!!, child).map { it.jsonObject.string("content") })
        assertEquals(listOf("q2", "a2"), s.listMessages(sharedStep, parent).map { it.jsonObject.string("content") })
        assertEquals(listOf("q2", "a2-new"), s.listMessages(sharedStep, child).map { it.jsonObject.string("content") })
    }

    @Test fun compactionAnchorBoundsReplayAndIsInheritedByBranches() = runBlocking {
        val dao = FakeChatDao()
        val s = store(dao)
        val parent = s.createSession("parent", 1L, null, "main")
        twoTurns(s, parent)
        val a1 = dao.messages.first { it.content == "a1" }.id
        dao.insertCompactionAnchor(CompactionAnchorEntity(coversUntilMessageId = a1, summary = "前情摘要", createdAt = 5L))

        assertEquals(listOf("前情摘要", "q2", "a2"), s.surface(parent).map { it.string("content") })
        assertEquals(1, s.trajectory(parent).size)

        val user2 = dao.messages.last { it.role == "user" }.id
        s.discardSession(parent)
        val child = s.branchSession(parent, user2).long("id")!!
        val group = s.startGroup(child)
        s.append(child, group, "assistant", "a2-new", 6L)
        assertEquals(listOf("前情摘要", "q2", "a2-new"), s.surface(child).map { it.string("content") })
    }

    @Test fun trajectoryProjectsTurnsAndStepsWithCalls() = runBlocking {
        val dao = FakeChatDao()
        val s = store(dao)
        val session = s.createSession("chat", 1L, null, "main")
        twoTurns(s, session)

        val turns = s.trajectory(session)
        assertEquals(2, turns.size)
        assertEquals(1, turns[0].jsonObject["seq"]!!.jsonPrimitive.int)
        assertEquals(2, turns[1].jsonObject["seq"]!!.jsonPrimitive.int)
        val firstMessages = turns[0].jsonObject["steps"]!!.jsonArray[0].jsonObject["messages"]!!.jsonArray
        assertEquals(listOf("q1", "a1"), firstMessages.map { it.jsonObject.string("content") })
    }

    @Test fun tailInfoReturnsTheLastUserAndTail() = runBlocking {
        val dao = FakeChatDao()
        val s = store(dao)
        val session = s.createSession("chat", 1L, null, "main")
        twoTurns(s, session)
        val (tail, lastUser) = s.tailInfo(session)
        assertEquals(dao.messages.last().id, tail)
        assertEquals(dao.messages.last { it.role == "user" }.id, lastUser)
    }

    @Test fun hardDeleteRemovesOnlyTailUniqueMessagesCallsAndAnchors() = runBlocking {
        val dao = FakeChatDao()
        val s = store(dao)
        val parent = s.createSession("parent", 1L, null, "main")
        twoTurns(s, parent)
        val a1 = dao.messages.first { it.content == "a1" }.id
        val a2 = dao.messages.first { it.content == "a2" }.id
        val user2 = dao.messages.last { it.role == "user" }.id
        dao.insertCall(CallEntity(replyId = a2, seq = 0, name = "tool", arguments = "{}"))
        dao.insertCompactionAnchor(CompactionAnchorEntity(coversUntilMessageId = a1, summary = "前情摘要", createdAt = 5L))
        dao.insertCompactionAnchor(CompactionAnchorEntity(coversUntilMessageId = a2, summary = "尾巴摘要", createdAt = 6L))

        s.discardSession(parent)
        val child = s.branchSession(parent, user2).long("id")!!
        val group = s.startGroup(child)
        s.append(child, group, "assistant", "a2-new", 7L)
        val a2New = dao.messages.last().id
        dao.insertCall(CallEntity(replyId = a2New, seq = 0, name = "tool", arguments = "{}"))

        s.deleteSession(parent)
        assertEquals(null, dao.getSession(parent))
        assertEquals(listOf("q1", "a1", "q2", "a2-new"), dao.messages.map { it.content })
        assertEquals(listOf("前情摘要", "q2", "a2-new"), s.surface(child).map { it.string("content") })
        assertEquals(listOf("前情摘要"), dao.anchors.map { it.summary })
        assertEquals(listOf(a2New), dao.calls.map { it.replyId })
    }

    @Test fun trashPurgeCleansTailUniqueMessagesAndAnchors() = runBlocking {
        val dao = FakeChatDao()
        val s = store(dao)
        val parent = s.createSession("parent", 1L, null, "main")
        twoTurns(s, parent)
        val a2 = dao.messages.first { it.content == "a2" }.id
        val user2 = dao.messages.last { it.role == "user" }.id
        dao.insertCompactionAnchor(CompactionAnchorEntity(coversUntilMessageId = a2, summary = "尾巴摘要", createdAt = 5L))
        val child = s.branchSession(parent, user2).long("id")!!
        val trash = SessionTrash(dao)
        trash.trash(listOf(parent), 10L)
        assertTrue(trash.purge(parent))

        val other = s.createSession("other", 1L, null, "main")
        val group = s.startGroup(other)
        s.append(other, group, "user", "solo", 11L)
        val solo = dao.messages.last().id
        dao.insertCompactionAnchor(CompactionAnchorEntity(coversUntilMessageId = solo, summary = "独享摘要", createdAt = 12L))
        trash.trash(listOf(other), 10L)

        assertEquals(1, trash.purgeExpired(10L + SessionTrash.TRASH_DAYS * 24L * 60 * 60 * 1000 + 1))
        assertEquals(listOf("q1", "a1", "q2"), dao.messages.map { it.content })
        assertTrue(dao.anchors.isEmpty())
        assertEquals(listOf("q1", "a1", "q2"), s.surface(child).map { it.string("content") })
    }
}
