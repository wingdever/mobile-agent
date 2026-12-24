package com.wing.mobileagent.data

/** [ChatDao] in memory, with the same ordering and filters as Room's queries. */
class FakeChatDao : ChatDao {
    val sessions = mutableListOf<SessionEntity>()
    val workspaces = mutableListOf<WorkspaceEntity>()
    val turns = mutableListOf<TurnEntity>()
    val steps = mutableListOf<StepEntity>()
    val messages = mutableListOf<MessageEntity>()
    val calls = mutableListOf<CallEntity>()
    val routes = mutableListOf<RouteEntity>()
    val forks = mutableListOf<SessionForkEntity>()
    private var nextId = 1L
    private fun id() = nextId++

    // ---- sessions ----

    override suspend fun insertSession(session: SessionEntity) = id().also { sessions.add(session.copy(id = it)) }
    override suspend fun listSessions() = sessions.filter { it.deletedAt == null }.sortedByDescending { it.updatedAt }
    override suspend fun listSessionsByWorkspace(workspaceId: Long) =
        sessions.filter { it.workspaceId == workspaceId && it.deletedAt == null }.sortedByDescending { it.updatedAt }
    override suspend fun getSession(id: Long) = sessions.firstOrNull { it.id == id }
    override suspend fun updateSession(session: SessionEntity) { sessions.replaceAll { if (it.id == session.id) session else it } }
    override suspend fun deleteSession(id: Long) { sessions.removeAll { it.id == id } }

    // ---- trash ----

    override suspend fun listTrashedSessions() = sessions.filter { it.deletedAt != null }.sortedByDescending { it.deletedAt }
    override suspend fun setSessionsDeleted(ids: List<Long>, deletedAt: Long?): Int {
        var changed = 0
        sessions.replaceAll { if (it.id in ids) it.copy(deletedAt = deletedAt).also { changed++ } else it }
        return changed
    }
    override suspend fun purgeTrash(before: Long): Int {
        val gone = sessions.filter { it.deletedAt != null && it.deletedAt < before }
        sessions.removeAll(gone)
        return gone.size
    }

    // ---- workspaces ----

    override suspend fun insertWorkspace(workspace: WorkspaceEntity) = id().also { workspaces.add(workspace.copy(id = it)) }
    override suspend fun getWorkspaceByPath(path: String) = workspaces.firstOrNull { it.folderPath == path }
    override suspend fun getWorkspace(id: Long) = workspaces.firstOrNull { it.id == id }

    // ---- turns and steps ----

    override suspend fun insertTurn(turn: TurnEntity) = id().also { turns.add(turn.copy(id = it)) }
    override suspend fun finishTurn(id: Long, status: String, endedAt: Long) {
        turns.replaceAll { if (it.id == id) it.copy(status = status, endedAt = endedAt) else it }
    }
    override suspend fun insertStep(step: StepEntity) = id().also { steps.add(step.copy(id = it)) }
    override suspend fun finishStep(id: Long, status: String, endedAt: Long) {
        steps.replaceAll { if (it.id == id) it.copy(status = status, endedAt = endedAt) else it }
    }
    override suspend fun finishSteps(turnId: Long, status: String, endedAt: Long) {
        steps.replaceAll { if (it.turnId == turnId) it.copy(status = status, endedAt = endedAt) else it }
    }
    override suspend fun listStepIdsByTurn(turnId: Long) = steps.filter { it.turnId == turnId }.sortedBy { it.seq }.map { it.id }
    override suspend fun listTurns(sessionId: Long) = turns.filter { it.sessionId == sessionId }.sortedBy { it.id }
    override suspend fun listSteps(turnId: Long) = steps.filter { it.turnId == turnId }.sortedBy { it.seq }
    override suspend fun listStepIdsBySession(sessionId: Long): List<Long> {
        val mine = turns.filter { it.sessionId == sessionId }.map { it.id }.toSet()
        return steps.filter { it.turnId in mine }.map { it.id }.sorted()
    }

    // ---- messages and calls ----

    override suspend fun insertMessage(message: MessageEntity) = id().also { messages.add(message.copy(id = it)) }
    override suspend fun listMessagesByStep(stepId: Long) = messages.filter { it.stepId == stepId }.sortedBy { it.id }
    override suspend fun getSystemPrompt(sessionId: Long): String? {
        val mine = listStepIdsBySession(sessionId).toSet()
        return messages.filter { it.stepId in mine && it.role == "system" }.minByOrNull { it.id }?.content
    }
    override suspend fun insertCall(call: CallEntity) = id().also { calls.add(call.copy(id = it)) }
    override suspend fun listCallsByReply(replyId: Long) = calls.filter { it.replyId == replyId }.sortedBy { it.seq }

    // ---- routes ----

    override suspend fun insertRoute(route: RouteEntity) = id().also { routes.add(route.copy(id = it)) }
    override suspend fun setRouteStep(id: Long, stepId: Long) {
        routes.replaceAll { if (it.id == id) it.copy(stepId = stepId) else it }
    }
    override suspend fun listRoutes(sessionId: Long) = routes.filter { it.sessionId == sessionId }.sortedBy { it.createdAt }
    override suspend fun listRecentRoutes(limit: Int) = routes.sortedByDescending { it.createdAt }.take(limit)

    // ---- forks ----

    override suspend fun insertFork(fork: SessionForkEntity) { forks.add(fork) }
    override suspend fun getFork(childId: Long) = forks.firstOrNull { it.childSessionId == childId }
    override suspend fun maxCompletedMessageId(sessionId: Long): Long? {
        val mine = turns.filter { it.sessionId == sessionId && it.status != "running" }.map { it.id }.toSet()
        val stepIds = steps.filter { it.turnId in mine }.map { it.id }.toSet()
        return messages.filter { it.stepId in stepIds }.maxOfOrNull { it.id }
    }
}
