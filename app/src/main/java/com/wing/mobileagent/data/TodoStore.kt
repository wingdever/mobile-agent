package com.wing.mobileagent.data

class TodoStore(private val dao: TodoDao) {
    suspend fun list(): List<TodoEntity> = dao.listTodos()

    suspend fun get(id: Long): TodoEntity? = dao.getTodo(id)

    suspend fun add(text: String): Long {
        val now = System.currentTimeMillis()
        return dao.insertTodo(TodoEntity(text = text, done = false, createdAt = now))
    }

    suspend fun update(id: Long, text: String? = null, done: Boolean? = null): Boolean {
        val existing = dao.getTodo(id) ?: return false
        dao.updateTodo(id, text ?: existing.text, done ?: existing.done)
        return true
    }

    suspend fun delete(id: Long): Boolean {
        if (dao.getTodo(id) == null) return false
        dao.deleteTodo(id)
        return true
    }
}
