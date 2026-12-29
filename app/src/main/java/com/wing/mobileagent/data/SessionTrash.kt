package com.wing.mobileagent.data

import com.wing.mobileagent.config.tr

/**
 * The 回收站 and hard delete for conversations. Moving to the trash only marks
 * the session (sessions.deletedAt), so it can be restored with everything
 * attached; it is removed for good after [TRASH_DAYS] or when the user empties
 * it. Agents (the app manager) can trash and restore but never delete for good.
 */
class SessionTrash(private val dao: ChatDao) {
    companion object {
        const val TRASH_DAYS = 30
        private const val DAY_MS = 24L * 60 * 60 * 1000
    }

    suspend fun trash(ids: List<Long>, now: Long = System.currentTimeMillis()): Int =
        if (ids.isEmpty()) 0 else dao.setSessionsDeleted(ids.distinct(), now)

    suspend fun restore(ids: List<Long>): Int =
        if (ids.isEmpty()) 0 else dao.setSessionsDeleted(ids.distinct(), null)

    suspend fun list(): List<SessionEntity> = dao.listTrashedSessions()

    /** Delete one trashed conversation for good (user action only). */
    suspend fun purge(id: Long): Boolean {
        val session = dao.getSession(id) ?: return false
        require(session.deletedAt != null) { tr("该对话不在回收站中", "This chat is not in the trash") }
        deleteTree(id)
        return true
    }

    suspend fun purgeExpired(now: Long = System.currentTimeMillis()): Int {
        val before = now - TRASH_DAYS * DAY_MS
        val expired = dao.listTrashedSessions().filter { (it.deletedAt ?: Long.MAX_VALUE) < before }
        expired.forEach { deleteTree(it.id) }
        return expired.size
    }

    fun expiresAt(deletedAt: Long): Long = deletedAt + TRASH_DAYS * DAY_MS

    /**
     * Hard delete one tail: remove the messages unique to it (calls cascade),
     * the compaction anchors covering them, and the session row. Messages
     * reachable from any other tail, including trashed or discarded ones, stay.
     */
    suspend fun deleteTree(sessionId: Long) {
        if (dao.getSession(sessionId) == null) return
        val own = chain(sessionId).map { it.id }.toHashSet()
        for (other in dao.listAllSessions()) {
            if (other.id != sessionId) {
                for (message in chain(other.id)) own.remove(message.id)
            }
        }
        for (messageId in own) {
            dao.deleteCompactionAnchors(messageId)
            dao.deleteMessage(messageId)
        }
        dao.deleteSession(sessionId)
    }

    /** Oldest-first chain of a session from its tail back to the head. */
    private suspend fun chain(sessionId: Long): List<MessageEntity> {
        val tail = dao.getSession(sessionId)?.tailMessageId ?: return emptyList()
        val out = mutableListOf<MessageEntity>()
        var cursor: Long? = tail
        val seen = HashSet<Long>()
        while (cursor != null && seen.add(cursor)) {
            val message = dao.getMessage(cursor) ?: break
            out.add(message)
            cursor = message.prevMessageId
        }
        return out
    }
}
