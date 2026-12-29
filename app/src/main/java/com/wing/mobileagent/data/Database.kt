package com.wing.mobileagent.data

import android.content.Context
import androidx.room.*
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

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
    /** The message this tail currently ends at; null until the first message. */
    val tailMessageId: Long? = null,
    val workspaceId: Long? = null,
    // Agent Profile id ("chat" in sessions created before profiles = main).
    @ColumnInfo(defaultValue = "chat") val agentKind: String = "chat",
    // AgentProfile JSON frozen at creation; null for sessions before version 9.
    val profileSnapshot: String? = null,
    /** Set when this tail is superseded by a branch; orthogonal to the trash. */
    val discardedAt: Long? = null,
    // Set when moved to the trash (回收站); null = live. Purged after TRASH_DAYS.
    val deletedAt: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

@Entity(tableName = "ideas")
data class IdeasEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val description: String,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * People whose card this phone has (ledger/plans/user-identity-trust.md §4).
 * The card is stored as received, signature included; nickname and key are
 * copied out of it for listing.
 */
@Entity(tableName = "contacts")
data class ContactEntity(
    /** The contact's id: their public key's fingerprint. */
    @PrimaryKey val id: String,
    val key: String,
    /** From their card. */
    val nickname: String,
    /** The name I give them; only here. */
    val petname: String?,
    /** none / fingerprint / inperson. */
    val verified: String,
    val cardJson: String,
    /** The card's own `at`, to keep the newest. */
    val cardAt: String,
    val addedAt: Long,
    val updatedAt: Long,
    /** Their GitHub account proof (§5), when found: the owner's login and numeric id. */
    val proofAccount: String? = null,
    val proofAccountId: Long? = null,
    /** The gist's page. */
    val proofUrl: String? = null,
    /** ok / gone (withdrawn) / changed (the account now names another key). */
    val proofState: String? = null,
    val proofCheckedAt: Long? = null,
)

/**
 * Signed statements (ledger/plans/user-identity-trust.md §6): only the
 * effective one per type, from → to and scope is kept (the newest `at`).
 */
@Entity(
    tableName = "attestations",
    primaryKeys = ["type", "fromId", "toId", "scope"],
    indices = [Index("toId")],
)
data class AttestationEntity(
    /** verify / rely. */
    val type: String,
    val fromId: String,
    val toId: String,
    val scope: String,
    val level: Int,
    val at: String,
    /** The statement as signed. */
    val json: String,
    /** My own words about it; only on this phone, never signed or shared. */
    val note: String?,
    /** Who passed it on, when it came from someone else (U3); null for mine. */
    val via: String?,
    val receivedAt: Long,
    /** Mine only: self (default, never leaves this phone) or contacts (goes in my statement bundle). */
    val share: String = "self",
)

/**
 * My receiving queue for one contact (ledger/plans/relay.md §3): on my relay,
 * only that contact can deliver to it. The receive key signs fetches; the
 * send key is what I gave the contact.
 */
@Entity(tableName = "relay_queues")
data class RelayQueueEntity(
    @PrimaryKey val contactId: String,
    val relay: String,
    val queueId: String,
    /** P-256 private key, 32 bytes base64: signs fetch and delete requests. */
    val recvKey: String,
    /** 32 bytes base64. */
    val sendKey: String,
    /** The last msgRef read. */
    val cursor: Long,
    val createdAt: Long,
)

/** Where to deliver to one contact: the address they gave me. */
@Entity(tableName = "relay_routes")
data class RelayRouteEntity(
    @PrimaryKey val contactId: String,
    val relay: String,
    val queueId: String,
    val sendKey: String,
    /** SHA-256 of the last bundle sent, to send again only when it changed. */
    val sentHash: String?,
    val updatedAt: Long,
)

/** Message ids already taken, so a message delivered twice counts once. */
@Entity(tableName = "relay_seen")
data class RelaySeenEntity(
    @PrimaryKey val msgId: String,
    val at: Long,
)

/**
 * A public slot of mine (ledger/plans/relay.md §6.1): my public profile, or
 * the document of a group I own. The write key signs writes to the slot.
 */
@Entity(tableName = "public_slots")
data class PublicSlotEntity(
    @PrimaryKey val slotId: String,
    val relay: String,
    /** profile or group. */
    val kind: String,
    /** P-256 private key, 32 bytes base64. */
    val writeKey: String,
    /** The last seq written. */
    val seq: Long,
    /** SHA-256 of the last content written, to write again only when it changed. */
    val sentHash: String?,
    val updatedAt: Long,
)

/** Someone's public profile I read (§6.1): where, and the highest seq seen (no rollback). */
@Entity(tableName = "public_follows")
data class PublicFollowEntity(
    @PrimaryKey val contactId: String,
    val relay: String,
    val slotId: String,
    val seq: Long,
    val checkedAt: Long,
)

/**
 * A public group I own, post to or read (§6.2), named by the public slot
 * holding its document.
 */
@Entity(tableName = "relay_groups")
data class GroupEntity(
    @PrimaryKey val slotId: String,
    val relay: String,
    val ownerId: String,
    val name: String,
    /** The latest checked group document. */
    val docJson: String,
    val docSeq: Long,
    val queueRelay: String,
    val queueId: String,
    /** owner, member or reader. */
    val role: String,
    /** My send key for posting, and which sender it is on the relay ("0" for the queue's own). */
    val senderId: String?,
    val sendKey: String?,
    /** Owner only: the queue's receive key (manages senders, deletes posts). */
    val recvKey: String?,
    /** The last msgRef read. */
    val cursor: Long,
    val unread: Int,
    val addedAt: Long,
    val updatedAt: Long,
)

/** One checked post of a group. */
@Entity(tableName = "group_posts", indices = [Index("groupId")])
data class GroupPostEntity(
    @PrimaryKey val msgId: String,
    val groupId: String,
    val ref: Long,
    val fromId: String,
    val authorName: String,
    /** The author's public key (SPKI base64), for posts that come without a card. */
    val authorKey: String,
    val text: String,
    val replyTo: String?,
    val at: String,
    val receivedAt: Long,
    /** The author's card says it is a bot (relay plan §6.4). */
    @ColumnInfo(defaultValue = "0") val authorBot: Boolean = false,
)

/** Owner side: someone who asked to post in my group, or was let in (with the sender id to revoke). */
@Entity(tableName = "group_members", primaryKeys = ["groupId", "memberId"])
data class GroupMemberEntity(
    val groupId: String,
    val memberId: String,
    /** requested or member. */
    val state: String,
    val senderId: String?,
    val note: String,
    val at: Long,
)

/** One message of a direct chat with a contact (ledger/plans/relay.md §6.3), sent or received. */
@Entity(tableName = "direct_messages", indices = [Index("contactId")])
data class DirectMessageEntity(
    @PrimaryKey val msgId: String,
    val contactId: String,
    /** Sent by me (kept here: their queue is on their relay, I cannot fetch it back). */
    val mine: Boolean,
    val text: String,
    val replyTo: String?,
    /** The sender's time, as signed. */
    val at: String,
    /** When this phone sent or took it: the order shown. */
    val receivedAt: Long,
    val read: Boolean,
)

@Entity(
    tableName = "records",
    indices = [Index("time")],
)
data class RecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val time: Long,
    val event: String,
)

@Entity(
    tableName = "todos",
    indices = [Index("done"), Index("createdAt")],
)
data class TodoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val text: String,
    val done: Boolean = false,
    val createdAt: Long,
)

@Entity(
    tableName = "voice_records",
    indices = [Index("createdAt")],
)
data class VoiceRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val audioPath: String,
    val audioMime: String,
    val durationMs: Long,
    @ColumnInfo(defaultValue = "") val rawText: String = "",
    @ColumnInfo(defaultValue = "") val correctedText: String = "",
    @ColumnInfo(defaultValue = "pending") val status: String = "pending",
    val error: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

/**
 * One routing decision: a message the user sent through 自动选择, the
 * conversation it went to and why. Kept apart from messages so it never
 * reaches a model's context; removed with its conversation.
 */
@Entity(
    tableName = "routes",
    foreignKeys = [ForeignKey(
        entity = SessionEntity::class,
        parentColumns = ["id"],
        childColumns = ["sessionId"],
        onDelete = ForeignKey.CASCADE,
    )],
    indices = [Index("sessionId")],
)
data class RouteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,
    // First step of the routed turn (it holds the user message); set once the turn starts.
    val stepId: Long? = null,
    // What the router saw (the message, capped).
    val text: String,
    val agentId: String,
    val reason: String,
    // false: the router fell back to main; reason says why.
    val routed: Boolean,
    // JSON array of the agent ids offered.
    val candidates: String,
    val model: String?,
    val latencyMs: Long,
    val createdAt: Long,
)

/**
 * A summary that replaces the history up to [coversUntilMessageId] in model
 * replays. The original messages stay in the chain and remain traceable.
 */
@Entity(tableName = "compaction_anchors")
data class CompactionAnchorEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val coversUntilMessageId: Long,
    val summary: String,
    val createdAt: Long,
)

/**
 * One node of the conversation's message chain. [prevMessageId] links it to
 * the previous node; sharing a prefix means several messages point at the same
 * predecessor. [turnId] and [stepId] are grouping markers, not foreign keys:
 * they carry the id of the first message in the group.
 */
@Entity(
    tableName = "messages",
    indices = [Index("prevMessageId"), Index("turnId"), Index("stepId")],
)
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val prevMessageId: Long? = null,
    val turnId: Long? = null,
    val stepId: Long? = null,
    val turnSeq: Int = 0,
    val stepSeq: Int = 0,
    val role: String,
    val content: String,
    val toolCallId: String? = null,
    val thought: String? = null,
    val createdAt: Long,
    // Assistant messages: how long the model thought, and its call's token usage.
    val thinkMs: Long? = null,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val reasoningTokens: Int? = null,
    val cachedTokens: Int? = null,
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

/** Chats: session tails, the message chain, compaction anchors, calls, routes and workspaces. */
@Dao
interface ChatDao {
    @Insert
    suspend fun insertSession(session: SessionEntity): Long

    @Query("SELECT * FROM sessions WHERE deletedAt IS NULL AND discardedAt IS NULL ORDER BY updatedAt DESC")
    suspend fun listSessions(): List<SessionEntity>

    @Query("SELECT * FROM sessions")
    suspend fun listAllSessions(): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE workspaceId = :workspaceId AND deletedAt IS NULL AND discardedAt IS NULL ORDER BY updatedAt DESC")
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

    @Query("SELECT * FROM sessions WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    suspend fun listTrashedSessions(): List<SessionEntity>

    // Trash (deletedAt = now) or restore (deletedAt = null); returns rows changed.
    @Query("UPDATE sessions SET deletedAt = :deletedAt WHERE id IN (:ids)")
    suspend fun setSessionsDeleted(ids: List<Long>, deletedAt: Long?): Int

    @Insert
    suspend fun insertMessage(message: MessageEntity): Long

    @Query("SELECT * FROM messages WHERE id = :id")
    suspend fun getMessage(id: Long): MessageEntity?

    @Update
    suspend fun updateMessage(message: MessageEntity)

    @Query("DELETE FROM messages WHERE id = :id")
    suspend fun deleteMessage(id: Long)

    @Query("SELECT * FROM messages WHERE stepId = :stepId ORDER BY id ASC")
    suspend fun listMessagesByStep(stepId: Long): List<MessageEntity>

    @Insert
    suspend fun insertCompactionAnchor(anchor: CompactionAnchorEntity): Long

    @Query("SELECT * FROM compaction_anchors ORDER BY coversUntilMessageId DESC")
    suspend fun listCompactionAnchors(): List<CompactionAnchorEntity>

    @Query("DELETE FROM compaction_anchors WHERE coversUntilMessageId = :messageId")
    suspend fun deleteCompactionAnchors(messageId: Long)

    @Insert
    suspend fun insertCall(call: CallEntity): Long

    @Query("SELECT * FROM calls WHERE replyId = :replyId ORDER BY seq ASC")
    suspend fun listCallsByReply(replyId: Long): List<CallEntity>

    @Insert
    suspend fun insertRoute(route: RouteEntity): Long

    @Query("UPDATE routes SET stepId = :stepId WHERE id = :id")
    suspend fun setRouteStep(id: Long, stepId: Long)

    @Query("SELECT * FROM routes WHERE sessionId = :sessionId ORDER BY createdAt")
    suspend fun listRoutes(sessionId: Long): List<RouteEntity>

    @Query("SELECT * FROM routes ORDER BY createdAt DESC LIMIT :limit")
    suspend fun listRecentRoutes(limit: Int): List<RouteEntity>
}

/** Ideas (the ideas table). */
@Dao
interface IdeasDao {
    @Query("SELECT * FROM ideas ORDER BY updatedAt DESC")
    suspend fun listIdeas(): List<IdeasEntity>

    @Query("SELECT * FROM ideas WHERE id = :id")
    suspend fun getIdea(id: Long): IdeasEntity?

    @Insert
    suspend fun insertIdea(idea: IdeasEntity): Long

    @Query("UPDATE ideas SET title = :title, description = :description, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateIdea(id: Long, title: String, description: String, updatedAt: Long)

    @Query("DELETE FROM ideas WHERE id = :id")
    suspend fun deleteIdea(id: Long)
}

/** Journal entries (the records table). */
@Dao
interface RecordDao {
    @Query("SELECT * FROM records ORDER BY time DESC")
    suspend fun listRecords(): List<RecordEntity>

    @Query("SELECT * FROM records WHERE id = :id")
    suspend fun getRecord(id: Long): RecordEntity?

    @Insert
    suspend fun insertRecord(record: RecordEntity): Long

    @Query("UPDATE records SET event = :event WHERE id = :id")
    suspend fun updateRecord(id: Long, event: String)

    @Query("DELETE FROM records WHERE id = :id")
    suspend fun deleteRecord(id: Long)
}

/** Todos (the todos table). */
@Dao
interface TodoDao {
    @Query("SELECT * FROM todos ORDER BY done ASC, createdAt DESC")
    suspend fun listTodos(): List<TodoEntity>

    @Query("SELECT * FROM todos WHERE id = :id")
    suspend fun getTodo(id: Long): TodoEntity?

    @Insert
    suspend fun insertTodo(todo: TodoEntity): Long

    @Query("UPDATE todos SET text = :text, done = :done WHERE id = :id")
    suspend fun updateTodo(id: Long, text: String, done: Boolean)

    @Query("DELETE FROM todos WHERE id = :id")
    suspend fun deleteTodo(id: Long)
}

/** Voice notes (the voice_records table). */
@Dao
interface VoiceDao {
    @Query("SELECT * FROM voice_records ORDER BY createdAt DESC")
    suspend fun listVoiceRecords(): List<VoiceRecordEntity>

    @Query("SELECT * FROM voice_records WHERE id = :id")
    suspend fun getVoiceRecord(id: Long): VoiceRecordEntity?

    @Insert
    suspend fun insertVoiceRecord(record: VoiceRecordEntity): Long

    @Query("UPDATE voice_records SET correctedText = :correctedText, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateVoiceCorrected(id: Long, correctedText: String, updatedAt: Long)

    @Query(
        "UPDATE voice_records SET rawText = :rawText, correctedText = :rawText, " +
            "status = 'done', error = NULL, updatedAt = :updatedAt WHERE id = :id",
    )
    suspend fun markVoiceTranscribed(id: Long, rawText: String, updatedAt: Long)

    @Query("UPDATE voice_records SET status = 'error', error = :error, updatedAt = :updatedAt WHERE id = :id")
    suspend fun markVoiceError(id: Long, error: String, updatedAt: Long)

    @Query("DELETE FROM voice_records WHERE id = :id")
    suspend fun deleteVoiceRecord(id: Long)
}

/** Relay queues, routes and seen message ids. */
@Dao
interface RelayDao {
    @Query("SELECT * FROM relay_queues")
    suspend fun listQueues(): List<RelayQueueEntity>

    @Query("SELECT * FROM relay_queues WHERE contactId = :contactId")
    suspend fun getQueue(contactId: String): RelayQueueEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun putQueue(queue: RelayQueueEntity)

    @Query("DELETE FROM relay_queues WHERE contactId = :contactId")
    suspend fun deleteQueue(contactId: String)

    @Query("SELECT * FROM relay_routes")
    suspend fun listRoutes(): List<RelayRouteEntity>

    @Query("SELECT * FROM relay_routes WHERE contactId = :contactId")
    suspend fun getRoute(contactId: String): RelayRouteEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun putRoute(route: RelayRouteEntity)

    @Query("DELETE FROM relay_routes WHERE contactId = :contactId")
    suspend fun deleteRoute(contactId: String)

    @Query("SELECT COUNT(*) FROM relay_seen WHERE msgId = :msgId")
    suspend fun seen(msgId: String): Int

    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun markSeen(seen: RelaySeenEntity)

    @Query("DELETE FROM relay_seen WHERE at < :before")
    suspend fun pruneSeen(before: Long)

    @Query("DELETE FROM relay_seen")
    suspend fun clearSeen()

    @Query("DELETE FROM relay_queues")
    suspend fun clearQueues()

    @Query("DELETE FROM relay_routes")
    suspend fun clearRoutes()
}

/** Public slots, followed profiles and public groups (ledger/plans/relay.md §6.1–6.2). */
@Dao
interface PublicDao {
    @Query("SELECT * FROM public_slots WHERE kind = :kind")
    suspend fun slotsOf(kind: String): List<PublicSlotEntity>

    @Query("SELECT * FROM public_slots WHERE slotId = :slotId")
    suspend fun getSlot(slotId: String): PublicSlotEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun putSlot(slot: PublicSlotEntity)

    @Query("DELETE FROM public_slots WHERE slotId = :slotId")
    suspend fun deleteSlot(slotId: String)

    @Query("SELECT * FROM public_follows")
    suspend fun listFollows(): List<PublicFollowEntity>

    @Query("SELECT * FROM public_follows WHERE contactId = :contactId")
    suspend fun getFollow(contactId: String): PublicFollowEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun putFollow(follow: PublicFollowEntity)

    @Query("DELETE FROM public_follows WHERE contactId = :contactId")
    suspend fun deleteFollow(contactId: String)

    @Query("SELECT * FROM relay_groups ORDER BY updatedAt DESC")
    suspend fun listGroups(): List<GroupEntity>

    @Query("SELECT * FROM relay_groups WHERE slotId = :slotId")
    suspend fun getGroup(slotId: String): GroupEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun putGroup(group: GroupEntity)

    @Query("DELETE FROM relay_groups WHERE slotId = :slotId")
    suspend fun deleteGroup(slotId: String)

    @Query("SELECT * FROM group_posts WHERE groupId = :groupId ORDER BY ref DESC LIMIT :limit")
    suspend fun latestPosts(groupId: String, limit: Int): List<GroupPostEntity>

    @Query("SELECT COUNT(*) FROM group_posts WHERE msgId = :msgId")
    suspend fun hasPost(msgId: String): Int

    @Query("SELECT authorKey FROM group_posts WHERE fromId = :fromId LIMIT 1")
    suspend fun authorKey(fromId: String): String?

    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun putPost(post: GroupPostEntity)

    @Query("DELETE FROM group_posts WHERE groupId = :groupId AND fromId = :fromId")
    suspend fun deletePostsFrom(groupId: String, fromId: String)

    @Query("DELETE FROM group_posts WHERE groupId = :groupId AND ref = :ref")
    suspend fun deletePost(groupId: String, ref: Long)

    @Query("DELETE FROM group_posts WHERE groupId = :groupId")
    suspend fun deletePosts(groupId: String)

    @Query("SELECT * FROM group_members WHERE groupId = :groupId ORDER BY at")
    suspend fun members(groupId: String): List<GroupMemberEntity>

    @Query("SELECT * FROM group_members WHERE groupId = :groupId AND memberId = :memberId")
    suspend fun getMember(groupId: String, memberId: String): GroupMemberEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun putMember(member: GroupMemberEntity)

    @Query("DELETE FROM group_members WHERE groupId = :groupId AND memberId = :memberId")
    suspend fun deleteMember(groupId: String, memberId: String)

    @Query("DELETE FROM group_members WHERE groupId = :groupId")
    suspend fun deleteMembers(groupId: String)

    @Query("DELETE FROM public_slots")
    suspend fun clearSlots()

    @Query("DELETE FROM public_follows")
    suspend fun clearFollows()
}

/** Direct chats with contacts (ledger/plans/relay.md §6.3). */
@Dao
interface DirectDao {
    @Query("SELECT * FROM direct_messages WHERE contactId = :contactId ORDER BY receivedAt DESC LIMIT :limit")
    suspend fun latest(contactId: String, limit: Int): List<DirectMessageEntity>

    @Query("SELECT COUNT(*) FROM direct_messages WHERE contactId = :contactId AND mine = 0 AND read = 0")
    suspend fun unread(contactId: String): Int

    @Query("SELECT DISTINCT contactId FROM direct_messages")
    suspend fun contactIds(): List<String>

    @Insert(onConflict = androidx.room.OnConflictStrategy.IGNORE)
    suspend fun put(message: DirectMessageEntity)

    @Query("UPDATE direct_messages SET read = 1 WHERE contactId = :contactId AND read = 0")
    suspend fun markRead(contactId: String)

    @Query("DELETE FROM direct_messages WHERE contactId = :contactId")
    suspend fun deleteFor(contactId: String)

    @Query("DELETE FROM direct_messages")
    suspend fun clear()
}

/** Statements (the attestations table). */
@Dao
interface AttestationDao {
    @Query("SELECT * FROM attestations")
    suspend fun listAttestations(): List<AttestationEntity>

    @Query("SELECT * FROM attestations WHERE type = :type AND fromId = :fromId AND toId = :toId AND scope = :scope")
    suspend fun getAttestation(type: String, fromId: String, toId: String, scope: String): AttestationEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun putAttestation(attestation: AttestationEntity)

    @Query("DELETE FROM attestations WHERE fromId = :fromId")
    suspend fun deleteFrom(fromId: String)
}

/** Contacts (the contacts table). */
@Dao
interface ContactDao {
    @Query("SELECT * FROM contacts ORDER BY COALESCE(petname, nickname) COLLATE NOCASE")
    suspend fun listContacts(): List<ContactEntity>

    @Query("SELECT * FROM contacts WHERE id = :id")
    suspend fun getContact(id: String): ContactEntity?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun putContact(contact: ContactEntity)

    @Query("DELETE FROM contacts WHERE id = :id")
    suspend fun deleteContact(id: String)
}

@Database(
    entities = [WorkspaceEntity::class, SessionEntity::class, MessageEntity::class, CompactionAnchorEntity::class, CallEntity::class, IdeasEntity::class, RecordEntity::class, TodoEntity::class, VoiceRecordEntity::class, RouteEntity::class, ContactEntity::class, AttestationEntity::class, RelayQueueEntity::class, RelayRouteEntity::class, RelaySeenEntity::class, PublicSlotEntity::class, PublicFollowEntity::class, GroupEntity::class, GroupPostEntity::class, GroupMemberEntity::class, DirectMessageEntity::class],
    version = 20,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun chatDao(): ChatDao
    abstract fun ideasDao(): IdeasDao
    abstract fun recordDao(): RecordDao
    abstract fun todoDao(): TodoDao
    abstract fun voiceDao(): VoiceDao
    abstract fun contactDao(): ContactDao
    abstract fun attestationDao(): AttestationDao
    abstract fun relayDao(): RelayDao
    abstract fun publicDao(): PublicDao
    abstract fun directDao(): DirectDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN agentKind TEXT NOT NULL DEFAULT 'chat'")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `notes` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`title` TEXT NOT NULL, " +
                        "`description` TEXT NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL" +
                        ")",
                )
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `voice_records` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`audioPath` TEXT NOT NULL, " +
                        "`audioMime` TEXT NOT NULL, " +
                        "`durationMs` INTEGER NOT NULL, " +
                        "`rawText` TEXT NOT NULL DEFAULT '', " +
                        "`correctedText` TEXT NOT NULL DEFAULT '', " +
                        "`status` TEXT NOT NULL DEFAULT 'pending', " +
                        "`error` TEXT, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "`updatedAt` INTEGER NOT NULL" +
                        ")",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_voice_records_createdAt` ON `voice_records` (`createdAt`)")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `records` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`time` INTEGER NOT NULL, " +
                        "`event` TEXT NOT NULL" +
                        ")",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_records_time` ON `records` (`time`)")
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN profileSnapshot TEXT")
            }
        }

        // Must match Room's generated schema for RouteEntity exactly.
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `routes` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`sessionId` INTEGER NOT NULL, " +
                        "`stepId` INTEGER, " +
                        "`text` TEXT NOT NULL, " +
                        "`agentId` TEXT NOT NULL, " +
                        "`reason` TEXT NOT NULL, " +
                        "`routed` INTEGER NOT NULL, " +
                        "`candidates` TEXT NOT NULL, " +
                        "`model` TEXT, " +
                        "`latencyMs` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL, " +
                        "FOREIGN KEY(`sessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE" +
                        ")",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_routes_sessionId` ON `routes` (`sessionId`)")
            }
        }

        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN deletedAt INTEGER")
            }
        }

        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE messages ADD COLUMN thinkMs INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN inputTokens INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN outputTokens INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN reasoningTokens INTEGER")
                db.execSQL("ALTER TABLE messages ADD COLUMN cachedTokens INTEGER")
            }
        }

        /** The relay tables, as Room creates them (schema 13). */
        val RELAY_TABLES = listOf(
            "CREATE TABLE IF NOT EXISTS `relay_queues` (`contactId` TEXT NOT NULL, `relay` TEXT NOT NULL, `queueId` TEXT NOT NULL, " +
                "`recvKey` TEXT NOT NULL, `sendKey` TEXT NOT NULL, `cursor` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`contactId`))",
            "CREATE TABLE IF NOT EXISTS `relay_routes` (`contactId` TEXT NOT NULL, `relay` TEXT NOT NULL, `queueId` TEXT NOT NULL, " +
                "`sendKey` TEXT NOT NULL, `sentHash` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`contactId`))",
            "CREATE TABLE IF NOT EXISTS `relay_seen` (`msgId` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`msgId`))",
        )

        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `contacts` (`id` TEXT NOT NULL, `key` TEXT NOT NULL, `nickname` TEXT NOT NULL, " +
                        "`petname` TEXT, `verified` TEXT NOT NULL, `cardJson` TEXT NOT NULL, `cardAt` TEXT NOT NULL, " +
                        "`addedAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `proofAccount` TEXT, `proofAccountId` INTEGER, " +
                        "`proofUrl` TEXT, `proofState` TEXT, `proofCheckedAt` INTEGER, PRIMARY KEY(`id`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `attestations` (`type` TEXT NOT NULL, `fromId` TEXT NOT NULL, `toId` TEXT NOT NULL, " +
                        "`scope` TEXT NOT NULL, `level` INTEGER NOT NULL, `at` TEXT NOT NULL, `json` TEXT NOT NULL, `note` TEXT, " +
                        "`via` TEXT, `receivedAt` INTEGER NOT NULL, `share` TEXT NOT NULL, PRIMARY KEY(`type`, `fromId`, `toId`, `scope`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_attestations_toId` ON `attestations` (`toId`)")
                RELAY_TABLES.forEach { db.execSQL(it) }
            }
        }

        /** Public slots and groups (schema 14), as Room creates them. */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `public_slots` (`slotId` TEXT NOT NULL, `relay` TEXT NOT NULL, `kind` TEXT NOT NULL, " +
                        "`writeKey` TEXT NOT NULL, `seq` INTEGER NOT NULL, `sentHash` TEXT, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`slotId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `public_follows` (`contactId` TEXT NOT NULL, `relay` TEXT NOT NULL, `slotId` TEXT NOT NULL, " +
                        "`seq` INTEGER NOT NULL, `checkedAt` INTEGER NOT NULL, PRIMARY KEY(`contactId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `relay_groups` (`slotId` TEXT NOT NULL, `relay` TEXT NOT NULL, `ownerId` TEXT NOT NULL, " +
                        "`name` TEXT NOT NULL, `docJson` TEXT NOT NULL, `docSeq` INTEGER NOT NULL, `queueRelay` TEXT NOT NULL, " +
                        "`queueId` TEXT NOT NULL, `role` TEXT NOT NULL, `senderId` TEXT, `sendKey` TEXT, `recvKey` TEXT, " +
                        "`cursor` INTEGER NOT NULL, `unread` INTEGER NOT NULL, `addedAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, PRIMARY KEY(`slotId`))",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `group_posts` (`msgId` TEXT NOT NULL, `groupId` TEXT NOT NULL, `ref` INTEGER NOT NULL, " +
                        "`fromId` TEXT NOT NULL, `authorName` TEXT NOT NULL, `authorKey` TEXT NOT NULL, `text` TEXT NOT NULL, " +
                        "`replyTo` TEXT, `at` TEXT NOT NULL, `receivedAt` INTEGER NOT NULL, PRIMARY KEY(`msgId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_group_posts_groupId` ON `group_posts` (`groupId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `group_members` (`groupId` TEXT NOT NULL, `memberId` TEXT NOT NULL, `state` TEXT NOT NULL, " +
                        "`senderId` TEXT, `note` TEXT NOT NULL, `at` INTEGER NOT NULL, PRIMARY KEY(`groupId`, `memberId`))",
                )
            }
        }

        /** Ideas table name (schema 18), keeping all rows intact. */
        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` RENAME TO `ideas`")
            }
        }

        /** Session forks (schema 19), as Room creates them. */
        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `session_forks` (" +
                        "`childSessionId` INTEGER NOT NULL, `parentSessionId` INTEGER NOT NULL, " +
                        "`parentBoundarySeq` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`childSessionId`), " +
                        "FOREIGN KEY(`childSessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE, " +
                        "FOREIGN KEY(`parentSessionId`) REFERENCES `sessions`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE " +
                        ")",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_session_forks_parentSessionId` ON `session_forks` (`parentSessionId`)")
            }
        }

        /** Message chain and compaction anchors (schema 20), as Room creates them. */
        private val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("PRAGMA foreign_keys=OFF")
                listOf("calls", "messages", "steps", "turns", "session_forks", "sessions").forEach {
                    db.execSQL("DROP TABLE IF EXISTS `$it`")
                }
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `sessions` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `model` TEXT, " +
                        "`tailMessageId` INTEGER, `workspaceId` INTEGER, " +
                        "`agentKind` TEXT NOT NULL DEFAULT 'chat', `profileSnapshot` TEXT, " +
                        "`discardedAt` INTEGER, `deletedAt` INTEGER, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `messages` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `prevMessageId` INTEGER, " +
                        "`turnId` INTEGER, `stepId` INTEGER, `turnSeq` INTEGER NOT NULL DEFAULT 0, `stepSeq` INTEGER NOT NULL DEFAULT 0, " +
                        "`role` TEXT NOT NULL, `content` TEXT NOT NULL, `toolCallId` TEXT, `thought` TEXT, `createdAt` INTEGER NOT NULL, " +
                        "`thinkMs` INTEGER, `inputTokens` INTEGER, `outputTokens` INTEGER, `reasoningTokens` INTEGER, `cachedTokens` INTEGER)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_prevMessageId` ON `messages` (`prevMessageId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_turnId` ON `messages` (`turnId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_messages_stepId` ON `messages` (`stepId`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `compaction_anchors` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `coversUntilMessageId` INTEGER NOT NULL, " +
                        "`summary` TEXT NOT NULL, `createdAt` INTEGER NOT NULL)",
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `calls` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `replyId` INTEGER NOT NULL, `seq` INTEGER NOT NULL, " +
                        "`callId` TEXT, `name` TEXT NOT NULL, `arguments` TEXT NOT NULL, " +
                        "FOREIGN KEY(`replyId`) REFERENCES `messages`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE)",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_calls_replyId` ON `calls` (`replyId`)")
                db.execSQL("PRAGMA foreign_keys=ON")
            }
        }

        /** Todos (schema 17), as Room creates them. */
        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `todos` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`text` TEXT NOT NULL, " +
                        "`done` INTEGER NOT NULL DEFAULT 0, " +
                        "`createdAt` INTEGER NOT NULL" +
                        ")",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_todos_done` ON `todos` (`done`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_todos_createdAt` ON `todos` (`createdAt`)")
            }
        }

        /** Direct chats (schema 15), as Room creates them. */
        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `group_posts` ADD COLUMN `authorBot` INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `direct_messages` (`msgId` TEXT NOT NULL, `contactId` TEXT NOT NULL, `mine` INTEGER NOT NULL, " +
                        "`text` TEXT NOT NULL, `replyTo` TEXT, `at` TEXT NOT NULL, `receivedAt` INTEGER NOT NULL, `read` INTEGER NOT NULL, PRIMARY KEY(`msgId`))",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_direct_messages_contactId` ON `direct_messages` (`contactId`)")
            }
        }

        fun get(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "agent.db",
                ).addMigrations(MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20).fallbackToDestructiveMigration().build().also { instance = it }
            }
    }
}
