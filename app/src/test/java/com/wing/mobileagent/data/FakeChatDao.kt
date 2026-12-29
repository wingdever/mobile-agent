package com.wing.mobileagent.data

/** [ChatDao] in memory, with the same ordering and filters as Room's queries. */
class FakeChatDao : ChatDao {
    val sessions = mutableListOf<SessionEntity>()
    val workspaces = mutableListOf<WorkspaceEntity>()
    val messages = mutableListOf<MessageEntity>()
    val anchors = mutableListOf<CompactionAnchorEntity>()
    val calls = mutableListOf<CallEntity>()
    val routes = mutableListOf<RouteEntity>()
    private var nextId = 1L
    private fun id() = nextId++

    // ---- sessions ----

    override suspend fun insertSession(session: SessionEntity) = id().also { sessions.add(session.copy(id = it)) }
    override suspend fun listSessions() = sessions.filter { it.deletedAt == null && it.discardedAt == null }.sortedByDescending { it.updatedAt }
    override suspend fun listAllSessions() = sessions.toList()
    override suspend fun listSessionsByWorkspace(workspaceId: Long) =
        sessions.filter { it.workspaceId == workspaceId && it.deletedAt == null && it.discardedAt == null }.sortedByDescending { it.updatedAt }
    override suspend fun getSession(id: Long) = sessions.firstOrNull { it.id == id }
    override suspend fun updateSession(session: SessionEntity) { sessions.replaceAll { if (it.id == session.id) session else it } }
    override suspend fun deleteSession(id: Long) {
        sessions.removeAll { it.id == id }
        routes.removeAll { it.sessionId == id }
    }

    // ---- trash ----

    override suspend fun listTrashedSessions() = sessions.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }
    override suspend fun setSessionsDeleted(ids: List<Long>, deletedAt: Long?): Int {
        var changed = 0
        sessions.replaceAll { if (it.id in ids) it.copy(deletedAt = deletedAt).also { changed++ } else it }
        return changed
    }

    // ---- workspaces ----

    override suspend fun insertWorkspace(workspace: WorkspaceEntity) = id().also { workspaces.add(workspace.copy(id = it)) }
    override suspend fun getWorkspaceByPath(path: String) = workspaces.firstOrNull { it.folderPath == path }
    override suspend fun getWorkspace(id: Long) = workspaces.firstOrNull { it.id == id }

    // ---- messages, anchors and calls ----

    override suspend fun insertMessage(message: MessageEntity) = id().also { messages.add(message.copy(id = it)) }
    override suspend fun updateMessage(message: MessageEntity) { messages.replaceAll { if (it.id == message.id) message else it } }
    override suspend fun getMessage(id: Long) = messages.firstOrNull { it.id == id }
    override suspend fun deleteMessage(id: Long) {
        messages.removeAll { it.id == id }
        calls.removeAll { it.replyId == id }
    }
    override suspend fun listMessagesByStep(stepId: Long) = messages.filter { it.stepId == stepId }.sortedBy { it.id }
    override suspend fun insertCompactionAnchor(anchor: CompactionAnchorEntity) = id().also { anchors.add(anchor.copy(id = it)) }
    override suspend fun listCompactionAnchors() = anchors.sortedByDescending { it.coversUntilMessageId }
    override suspend fun deleteCompactionAnchors(messageId: Long) { anchors.removeAll { it.coversUntilMessageId == messageId } }
    override suspend fun insertCall(call: CallEntity) = id().also { calls.add(call.copy(id = it)) }
    override suspend fun listCallsByReply(replyId: Long) = calls.filter { it.replyId == replyId }.sortedBy { it.seq }

    // ---- routes ----

    override suspend fun insertRoute(route: RouteEntity) = id().also { routes.add(route.copy(id = it)) }
    override suspend fun setRouteStep(id: Long, stepId: Long) {
        routes.replaceAll { if (it.id == id) it.copy(stepId = stepId) else it }
    }
    override suspend fun listRoutes(sessionId: Long) = routes.filter { it.sessionId == sessionId }.sortedBy { it.createdAt }
    override suspend fun listRecentRoutes(limit: Int) = routes.sortedByDescending { it.createdAt }.take(limit)
}
