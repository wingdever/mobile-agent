package com.wing.mobileagent.data

class NoteStore(private val dao: AgentDao) {
    suspend fun list(): List<NoteEntity> = dao.listNotes()

    suspend fun get(id: Long): NoteEntity? = dao.getNote(id)

    suspend fun create(title: String, description: String): Long {
        val now = System.currentTimeMillis()
        return dao.insertNote(
            NoteEntity(title = title, description = description, createdAt = now, updatedAt = now),
        )
    }

    suspend fun update(id: Long, title: String, description: String): Boolean {
        if (dao.getNote(id) == null) return false
        dao.updateNote(id, title, description, System.currentTimeMillis())
        return true
    }

    suspend fun delete(id: Long): Boolean {
        if (dao.getNote(id) == null) return false
        dao.deleteNote(id)
        return true
    }
}
