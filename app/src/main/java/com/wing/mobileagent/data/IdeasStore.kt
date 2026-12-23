package com.wing.mobileagent.data

class IdeasStore(private val dao: IdeasDao) {
    suspend fun list(): List<IdeasEntity> = dao.listIdeas()

    suspend fun get(id: Long): IdeasEntity? = dao.getIdea(id)

    suspend fun create(title: String, description: String): Long {
        val now = System.currentTimeMillis()
        return dao.insertIdea(
            IdeasEntity(title = title, description = description, createdAt = now, updatedAt = now),
        )
    }

    suspend fun update(id: Long, title: String, description: String): Boolean {
        if (dao.getIdea(id) == null) return false
        dao.updateIdea(id, title, description, System.currentTimeMillis())
        return true
    }

    suspend fun delete(id: Long): Boolean {
        if (dao.getIdea(id) == null) return false
        dao.deleteIdea(id)
        return true
    }
}
