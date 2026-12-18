package com.wing.mobileagent.data

import com.wing.mobileagent.config.tr

/**
 * The 回收站 for conversations. Moving to the trash only marks the session
 * (sessions.deletedAt), so it can be restored with everything attached; it is
 * removed for good after [TRASH_DAYS] or when the user empties it. Agents
 * (the app manager) can trash and restore but never delete for good.
 */
class SessionTrash(private val dao: AgentDao) {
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
        dao.deleteSession(id)
        return true
    }

    suspend fun purgeExpired(now: Long = System.currentTimeMillis()): Int =
        dao.purgeTrash(now - TRASH_DAYS * DAY_MS)

    fun expiresAt(deletedAt: Long): Long = deletedAt + TRASH_DAYS * DAY_MS
}
