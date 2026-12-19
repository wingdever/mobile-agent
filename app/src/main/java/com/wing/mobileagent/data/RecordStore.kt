package com.wing.mobileagent.data

class RecordStore(private val dao: RecordDao) {
    suspend fun list(): List<RecordEntity> = dao.listRecords()

    suspend fun get(id: Long): RecordEntity? = dao.getRecord(id)

    suspend fun add(event: String): Long {
        val now = System.currentTimeMillis()
        return dao.insertRecord(RecordEntity(time = now, event = event))
    }

    suspend fun update(id: Long, event: String): Boolean {
        if (dao.getRecord(id) == null) return false
        dao.updateRecord(id, event)
        return true
    }

    suspend fun delete(id: Long): Boolean {
        if (dao.getRecord(id) == null) return false
        dao.deleteRecord(id)
        return true
    }
}
