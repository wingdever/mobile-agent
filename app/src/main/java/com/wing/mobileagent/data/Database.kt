package com.wing.mobileagent.data

import android.content.Context
import androidx.room.*

@Entity(
    tableName = "workspaces",
    indices = [Index("folderPath", unique = true)],
)
data class WorkspaceEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val folderPath: String,
    val folderName: String,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val model: String?,
    val workspaceId: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(
    tableName = "turns",
    foreignKeys = [ForeignKey(
        entity = SessionEntity::class,
        parentColumns = ["id"],
        childColumns = ["sessionId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("sessionId")],
)
data class TurnEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    val status: String,
    val startedAt: Long,
    val endedAt: Long? = null,
)

@Entity(
    tableName = "steps",
    foreignKeys = [ForeignKey(
        entity = TurnEntity::class,
        parentColumns = ["id"],
        childColumns = ["turnId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("turnId")],
)
data class StepEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val turnId: Long,
    val seq: Int = 0,
    val status: String = "running",
    val startedAt: Long,
    val endedAt: Long? = null,
)

@Entity(
    tableName = "messages",
    foreignKeys = [
        ForeignKey(
            entity = StepEntity::class,
            parentColumns = ["id"],
            childColumns = ["stepId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("stepId")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val stepId: Long,
    val role: String,
    val content: String,
    val toolCallId: String? = null,
    val thought: String? = null,
    val createdAt: Long,
)

@Entity(
    tableName = "calls",
    foreignKeys = [ForeignKey(
        entity = MessageEntity::class,
        parentColumns = ["id"],
        childColumns = ["replyId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("replyId")],
)
data class CallEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val replyId: Long,
    val seq: Int,
    val callId: String? = null,
    val name: String,
    val arguments: String,
)

@Dao
interface AgentDao {
    @Insert
    suspend fun insertSession(session: SessionEntity): Long

    @Query("SELECT * FROM sessions ORDER BY updatedAt DESC")
    suspend fun listSessions(): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE workspaceId = :workspaceId ORDER BY updatedAt DESC")
    suspend fun listSessionsByWorkspace(workspaceId: Long): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun getSession(id: Long): SessionEntity?

    @Insert
    suspend fun insertWorkspace(workspace: WorkspaceEntity): Long

    @Query("SELECT * FROM workspaces WHERE folderPath = :path")
    suspend fun getWorkspaceByPath(path: String): WorkspaceEntity?

    @Query("SELECT * FROM workspaces WHERE id = :id")
    suspend fun getWorkspace(id: Long): WorkspaceEntity?

    @Update
    suspend fun updateSession(session: SessionEntity)

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun deleteSession(id: Long)

    @Insert
    suspend fun insertTurn(turn: TurnEntity): Long

    @Query("UPDATE turns SET status = :status, endedAt = :endedAt WHERE id = :id")
    suspend fun finishTurn(id: Long, status: String, endedAt: Long)

    @Insert
    suspend fun insertStep(step: StepEntity): Long

    @Query("UPDATE steps SET status = :status, endedAt = :endedAt WHERE id = :id")
    suspend fun finishStep(id: Long, status: String, endedAt: Long)

    @Query("SELECT id FROM steps WHERE turnId = :turnId ORDER BY seq ASC")
    suspend fun listStepIdsByTurn(turnId: Long): List<Long>

    @Query(
        "SELECT s.id FROM steps s JOIN turns t ON s.turnId = t.id " +
            "WHERE t.sessionId = :sessionId ORDER BY s.id ASC",
    )
    suspend fun listStepIdsBySession(sessionId: Long): List<Long>

    @Insert
    suspend fun insertMessage(message: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE stepId = :stepId ORDER BY id ASC")
    suspend fun listMessagesByStep(stepId: Long): List<MessageEntity>

    @Query(
        "SELECT m.content FROM messages m JOIN steps s ON m.stepId = s.id " +
            "JOIN turns t ON s.turnId = t.id WHERE t.sessionId = :sessionId " +
            "AND m.role = 'system' ORDER BY m.id ASC LIMIT 1",
    )
    suspend fun getSystemPrompt(sessionId: Long): String?

    @Insert
    suspend fun insertCall(call: CallEntity): Long

    @Query("SELECT * FROM calls WHERE replyId = :replyId ORDER BY seq ASC")
    suspend fun listCallsByReply(replyId: Long): List<CallEntity>

    @Query("UPDATE steps SET status = :status, endedAt = :endedAt WHERE turnId = :turnId")
    suspend fun finishSteps(turnId: Long, status: String, endedAt: Long)
}

@Database(
    entities = [WorkspaceEntity::class, SessionEntity::class, TurnEntity::class, StepEntity::class, MessageEntity::class, CallEntity::class],
    version = 5,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun dao(): AgentDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "agent.db",
                ).fallbackToDestructiveMigration().build().also { instance = it }
            }
    }
}
