package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.ContactEntity
import com.wing.mobileagent.data.GroupEntity
import com.wing.mobileagent.data.GroupMemberEntity
import com.wing.mobileagent.data.GroupPostEntity
import com.wing.mobileagent.data.PublicDao
import com.wing.mobileagent.data.PublicSlotEntity
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.SecureRandom

/**
 * Public groups (ledger/plans/relay.md §6.2): a queue anyone can read, and
 * a group document in a public slot saying who may post.
 *
 * The relay only checks send keys; who is a member, who is banned and
 * whether anyone may post is in the owner's signed document, and readers
 * drop posts it does not allow. Asking to join and handing over a send key
 * go through the private relay link between owner and member ([RelayLink]).
 */
class Groups(
    private val dao: PublicDao,
    private val client: RelayClient,
    private val myCard: () -> JsonObject?,
    private val signer: (JsonObject) -> JsonObject,
    private val relayUrl: () -> String?,
    /** Sends a signed private message to a connected contact (RelayLink.send). */
    private val sendPrivate: suspend (contactId: String, type: String, payload: JsonObject) -> Any,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun list(): List<GroupEntity> = dao.listGroups()

    suspend fun get(slotId: String): GroupEntity = dao.getGroup(slotId) ?: throw IllegalArgumentException(tr("没有这个群组", "No such group"))

    suspend fun posts(slotId: String, limit: Int = 200): List<GroupPostEntity> = dao.latestPosts(slotId, limit).reversed()

    suspend fun members(slotId: String): List<GroupMemberEntity> = dao.members(slotId)

    fun address(group: GroupEntity) = PublicDoc.Address(PublicDoc.GROUP_ADDRESS, group.relay, group.slotId)

    /** A new group on my relay, with me as its owner. */
    suspend fun create(name: String, about: String, open: Boolean): GroupEntity {
        val card = card()
        val title = name.trim()
        if (title.isEmpty() || title.length > 60) throw IllegalArgumentException(tr("群组名称须为 1–60 个字", "A group name is 1–60 characters"))
        val relay = RelayClient.base(relayUrl() ?: throw IllegalStateException(tr("先在设置 › 中继填写你的中继地址", "Set your relay first in Settings › Relay")))
        val recvKey = IdentityKeys.newScalar(random)
        val sendKey = ByteArray(32).also { random.nextBytes(it) }
        val queueId = client.create(relay, recvKey, sendKey, publicRead = true)
        val slot = PublicSlotEntity(PublicProfile.newId(), relay, GROUP, Signed.encode(IdentityKeys.bytes(IdentityKeys.newScalar(random))), 0, null, clock())
        dao.putSlot(slot)
        val now = clock()
        var group = GroupEntity(
            slotId = slot.slotId, relay = relay, ownerId = str(card, "id")!!, name = title, docJson = "{}", docSeq = 0,
            queueRelay = relay, queueId = queueId, role = OWNER, senderId = "0", sendKey = Signed.encode(sendKey),
            recvKey = Signed.encode(IdentityKeys.bytes(recvKey)), cursor = 0, unread = 0, addedAt = now, updatedAt = now,
        )
        dao.putGroup(group)
        group = publishDoc(group, Doc(title, about.trim().take(500), emptyList(), emptyList(), false))
        if (open) group = publishDoc(group, openUp(group, Doc.of(payloadOf(group))))
        return group
    }

    /** Starts reading the group at [address] (no posting until the owner lets me in, unless it is open). */
    suspend fun follow(address: PublicDoc.Address): GroupEntity {
        dao.getGroup(address.slotId)?.let { return it }
        val checked = fetchDoc(address.relay, address.slotId, null)
        val doc = Doc.of(checked.payload)
        val queue = checked.payload["queue"] as? JsonObject ?: throw IllegalArgumentException("group: no queue")
        val now = clock()
        val me = myCard()?.let { str(it, "id") }
        val group = GroupEntity(
            slotId = address.slotId, relay = address.relay, ownerId = checked.from, name = doc.name,
            docJson = CanonicalJson.encode(checked.doc), docSeq = checked.seq,
            queueRelay = RelayClient.base(str(queue, "relay") ?: throw IllegalArgumentException("group: no relay")),
            queueId = str(queue, "queueId")?.takeIf { PublicDoc.ID.matches(it) } ?: throw IllegalArgumentException("group: bad queueId"),
            role = if (checked.from == me) OWNER else READER, senderId = null, sendKey = null, recvKey = null,
            cursor = 0, unread = 0, addedAt = now, updatedAt = now,
        )
        dao.putGroup(group)
        return group
    }

    /** Re-reads the document and fetches new posts of every group; returns how many posts came. */
    suspend fun refreshAll(errors: MutableList<String>): Int {
        var n = 0
        for (g in dao.listGroups()) {
            try {
                n += refresh(g.slotId)
            } catch (e: Exception) {
                errors += "${g.name}: ${e.message}"
            }
        }
        return n
    }

    /** Re-reads [slotId]'s document, then takes its new posts; how many. */
    suspend fun refresh(slotId: String): Int {
        var group = get(slotId)
        group = refreshDoc(group)
        val doc = Doc.of(payloadOf(group))
        var cursor = group.cursor
        var taken = 0
        while (true) {
            val batch = client.fetchPublic(group.queueRelay, group.queueId, cursor)
            for (m in batch) {
                cursor = maxOf(cursor, m.ref)
                if (runCatching { take(group, doc, m.ref, m.body) }.getOrDefault(false)) taken++
            }
            if (batch.size < FETCH_LIMIT) break
        }
        group = get(slotId)
        dao.putGroup(group.copy(cursor = cursor, unread = group.unread + taken, updatedAt = if (taken > 0) clock() else group.updatedAt))
        return taken
    }

    suspend fun markRead(slotId: String) {
        val g = get(slotId)
        if (g.unread != 0) dao.putGroup(g.copy(unread = 0))
    }

    /** Posts [text] to the group; I must hold a send key (member, owner, or the group is open). */
    suspend fun post(slotId: String, text: String, replyTo: String? = null) {
        val card = card()
        val group = get(slotId)
        val body = text.trim()
        if (body.isEmpty() || body.length > PublicDoc.MAX_POST_TEXT) throw IllegalArgumentException(tr("帖子须为 1–4000 个字", "A post is 1–4000 characters"))
        val doc = Doc.of(payloadOf(group))
        val (senderId, sendKey) = when {
            group.sendKey != null -> group.senderId to group.sendKey
            doc.open && doc.openKey != null -> doc.openSenderId to doc.openKey
            else -> throw IllegalStateException(tr("还不能在这个群组发帖：先申请加入", "You cannot post here yet: ask to join first"))
        }
        val post = signer(PublicDoc.unsigned(card, POST, null, Signed.now(clock()), buildJsonObject {
            put("text", body)
            if (replyTo != null) put("replyTo", replyTo)
        }, mapOf("msgId" to Signed.encode(ByteArray(16).also { random.nextBytes(it) }), "group" to slotId)))
        client.deliver(group.queueRelay, group.queueId, Signed.decode(sendKey!!), CanonicalJson.encode(post).toByteArray(), senderId?.takeIf { it != "0" })
    }

    /** Asks the owner (a connected contact) to let me post. */
    suspend fun requestJoin(slotId: String, note: String) {
        val group = get(slotId)
        if (group.role != READER) throw IllegalStateException(tr("你已经能在这里发帖", "You can already post here"))
        sendPrivate(group.ownerId, JOIN, buildJsonObject {
            put("slotId", slotId)
            put("note", note.trim().take(200))
        })
    }

    /** Owner side: a join request that came through my private queue from [contact]. */
    suspend fun onJoin(contact: ContactEntity, payload: JsonObject) {
        val slotId = str(payload, "slotId") ?: throw IllegalArgumentException("join: no slotId")
        val group = dao.getGroup(slotId)?.takeIf { it.role == OWNER } ?: throw IllegalArgumentException("join: not my group")
        val old = dao.getMember(slotId, contact.id)
        if (old?.state == MEMBER) return
        if (contact.id in Doc.of(payloadOf(group)).banned) return
        dao.putMember(GroupMemberEntity(slotId, contact.id, REQUESTED, null, str(payload, "note").orEmpty().take(200), clock()))
    }

    /** Owner: lets [memberId] post: a send key on the relay, the member list, and the key sent to them privately. */
    suspend fun approve(slotId: String, memberId: String) {
        var group = owned(slotId)
        val sendKey = ByteArray(32).also { random.nextBytes(it) }
        val senderId = client.addSender(group.queueRelay, group.queueId, recvKey(group), sendKey)
        val doc = Doc.of(payloadOf(group))
        group = publishDoc(group, doc.copy(members = (doc.members + memberId).distinct(), banned = doc.banned - memberId))
        val note = dao.getMember(slotId, memberId)?.note.orEmpty()
        dao.putMember(GroupMemberEntity(slotId, memberId, MEMBER, senderId, note, clock()))
        sendPrivate(memberId, KEY, buildJsonObject {
            put("relay", group.relay)
            put("slotId", slotId)
            put("senderId", senderId)
            put("sendKey", Signed.encode(sendKey))
        })
    }

    /** Owner: turns a request down. */
    suspend fun decline(slotId: String, memberId: String) {
        owned(slotId)
        if (dao.getMember(slotId, memberId)?.state == REQUESTED) dao.deleteMember(slotId, memberId)
    }

    /** Owner: removes [memberId]: their send key revoked on the relay, banned in the document, their posts hidden. */
    suspend fun remove(slotId: String, memberId: String) {
        var group = owned(slotId)
        dao.getMember(slotId, memberId)?.senderId?.let { client.removeSender(group.queueRelay, group.queueId, recvKey(group), it) }
        val doc = Doc.of(payloadOf(group))
        group = publishDoc(group, doc.copy(members = doc.members - memberId, banned = (doc.banned + memberId).distinct()))
        dao.deleteMember(slotId, memberId)
        dao.deletePostsFrom(slotId, memberId)
    }

    /**
     * Owner: whether anyone may post. Opening adds a send key just for that
     * and puts it in the document; closing revokes it on the relay, so the
     * key that was public stops working.
     */
    suspend fun setOpen(slotId: String, open: Boolean) {
        val group = owned(slotId)
        val doc = Doc.of(payloadOf(group))
        if (doc.open == open) return
        if (open) {
            publishDoc(group, openUp(group, doc))
        } else {
            doc.openSenderId?.let { client.removeSender(group.queueRelay, group.queueId, recvKey(group), it) }
            publishDoc(group, doc.copy(open = false, openKey = null, openSenderId = null))
        }
    }

    private fun openUp(group: GroupEntity, doc: Doc): Doc {
        val key = ByteArray(32).also { random.nextBytes(it) }
        val sid = client.addSender(group.queueRelay, group.queueId, recvKey(group), key)
        return doc.copy(open = true, openKey = Signed.encode(key), openSenderId = sid)
    }

    /** Owner: deletes one post from the relay and here. */
    suspend fun deletePost(slotId: String, ref: Long) {
        val group = owned(slotId)
        client.deleteMessage(group.queueRelay, group.queueId, recvKey(group), ref)
        dao.deletePost(slotId, ref)
    }

    /** Member side: the owner ([contact]) let me in. */
    suspend fun onKey(contact: ContactEntity, payload: JsonObject) {
        val relay = RelayClient.base(str(payload, "relay") ?: throw IllegalArgumentException("key: no relay"))
        val slotId = str(payload, "slotId")?.takeIf { PublicDoc.ID.matches(it) } ?: throw IllegalArgumentException("key: bad slotId")
        val senderId = str(payload, "senderId") ?: throw IllegalArgumentException("key: no senderId")
        val sendKey = str(payload, "sendKey")?.takeIf { runCatching { Signed.decode(it).size == 32 }.getOrDefault(false) }
            ?: throw IllegalArgumentException("key: bad sendKey")
        val group = dao.getGroup(slotId) ?: follow(PublicDoc.Address(PublicDoc.GROUP_ADDRESS, relay, slotId))
        if (group.ownerId != contact.id) throw IllegalArgumentException("key: not from the group's owner")
        dao.putGroup(group.copy(role = MEMBER, senderId = senderId, sendKey = sendKey, updatedAt = clock()))
    }

    /** Stops reading [slotId]; for my own group, also deletes it from the relay. */
    suspend fun leave(slotId: String) {
        val group = get(slotId)
        if (group.role == OWNER && group.recvKey != null) {
            runCatching { client.deleteQueue(group.queueRelay, group.queueId, recvKey(group)) }
            dao.getSlot(slotId)?.let { slot -> runCatching { client.deleteSlot(slot.relay, slot.slotId, PublicProfile.key(slot)) } }
            dao.deleteSlot(slotId)
        }
        dao.deletePosts(slotId)
        dao.deleteMembers(slotId)
        dao.deleteGroup(slotId)
    }

    /** Forgets all groups (the identity is being removed); my own are deleted from the relay. */
    suspend fun forgetAll() {
        dao.listGroups().forEach { runCatching { leave(it.slotId) } }
    }

    /** One post: true when it checks out, is allowed by the document and is new. */
    private suspend fun take(group: GroupEntity, doc: Doc, ref: Long, body: ByteArray): Boolean {
        val claimed = runCatching { PublicDoc.str(kotlinx.serialization.json.Json.parseToJsonElement(String(body)) as JsonObject, "from") }.getOrNull()
        val known = claimed?.let { dao.authorKey(it) }
        val checked = PublicDoc.check(body, POST) { if (it == claimed) known else null }
        val d = checked.doc
        val msgId = str(d, "msgId")?.takeIf { it.isNotEmpty() && it.length <= 64 } ?: return false
        if (str(d, "group") != group.slotId) return false
        val from = checked.from
        val allowed = from == group.ownerId || (from !in doc.banned && (doc.open || from in doc.members))
        if (!allowed || dao.hasPost(msgId) > 0) return false
        val text = str(checked.payload, "text")?.take(PublicDoc.MAX_POST_TEXT) ?: return false
        dao.putPost(GroupPostEntity(
            msgId = msgId, groupId = group.slotId, ref = ref, fromId = from,
            authorName = str(checked.card, "nickname") ?: from.take(16), authorKey = str(checked.card, "key")!!,
            text = text, replyTo = str(checked.payload, "replyTo"), at = str(d, "at") ?: "", receivedAt = clock(),
            authorBot = ContactStore.isBot(checked.card),
        ))
        return true
    }

    /** Fetches and checks a group document; [owner] must sign it once known, and seq may not go back. */
    private fun fetchDoc(relay: String, slotId: String, known: GroupEntity?): PublicDoc.Checked {
        val slot = client.getSlot(relay, slotId) ?: throw IllegalArgumentException(tr("中继上没有这个群组", "The relay has no such group"))
        val checked = PublicDoc.check(slot.body, GROUP)
        if (known != null) {
            if (checked.from != known.ownerId) throw IllegalArgumentException("group: the document is signed by someone else")
            if (checked.seq < known.docSeq) throw IllegalStateException(tr("中继给出的是旧版本", "The relay served an older version"))
        }
        return checked
    }

    private suspend fun refreshDoc(group: GroupEntity): GroupEntity {
        val checked = fetchDoc(group.relay, group.slotId, group)
        if (checked.seq == group.docSeq) return group
        val doc = Doc.of(checked.payload)
        val old = Doc.of(payloadOf(group))
        (doc.banned - old.banned.toSet()).forEach { dao.deletePostsFrom(group.slotId, it) }
        val me = myCard()?.let { str(it, "id") }
        // Removed from the members: my key is revoked on the relay too.
        val role = if (group.role == MEMBER && me != null && (me !in doc.members || me in doc.banned)) READER else group.role
        val updated = group.copy(
            name = doc.name, docJson = CanonicalJson.encode(checked.doc), docSeq = checked.seq, role = role,
            senderId = if (role == READER) null else group.senderId, sendKey = if (role == READER) null else group.sendKey,
        )
        dao.putGroup(updated)
        return updated
    }

    /** Owner: signs and writes the group document with [doc]. */
    private suspend fun publishDoc(group: GroupEntity, doc: Doc): GroupEntity {
        val card = card()
        val slot = dao.getSlot(group.slotId) ?: throw IllegalStateException("no write key for this group")
        val payload = buildJsonObject {
            put("name", doc.name)
            put("about", doc.about)
            put("queue", buildJsonObject {
                put("relay", group.queueRelay)
                put("queueId", group.queueId)
            })
            put("members", JsonArray(doc.members.map { JsonPrimitive(it) }))
            put("banned", JsonArray(doc.banned.map { JsonPrimitive(it) }))
            put("open", doc.open)
            if (doc.open && doc.openKey != null) put("post", buildJsonObject {
                put("senderId", doc.openSenderId)
                put("sendKey", doc.openKey)
            })
        }
        val (written, signed) = PublicProfile.writeSlot(client, slot, card, GROUP, payload, signer, clock)
        dao.putSlot(written)
        val updated = group.copy(name = doc.name, docJson = CanonicalJson.encode(signed), docSeq = written.seq, updatedAt = clock())
        dao.putGroup(updated)
        return updated
    }

    private suspend fun owned(slotId: String): GroupEntity =
        get(slotId).takeIf { it.role == OWNER && it.recvKey != null } ?: throw IllegalStateException(tr("只有群主能这样做", "Only the group's owner can do that"))

    private fun recvKey(group: GroupEntity) = BigInteger(1, Signed.decode(group.recvKey!!))

    private fun card(): JsonObject = myCard() ?: throw IllegalStateException(tr("这台手机还没有身份", "This phone has no identity yet"))

    private fun payloadOf(group: GroupEntity): JsonObject =
        runCatching { (kotlinx.serialization.json.Json.parseToJsonElement(group.docJson) as JsonObject)["payload"] as JsonObject }.getOrDefault(JsonObject(emptyMap()))

    /** What a group document says. */
    data class Doc(
        val name: String,
        val about: String,
        val members: List<String>,
        val banned: List<String>,
        val open: Boolean,
        /** Open groups: the send key anyone may post with, and its sender id. */
        val openKey: String? = null,
        val openSenderId: String? = null,
    ) {
        companion object {
            fun of(payload: JsonObject): Doc {
                fun ids(k: String) = (payload[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
                val open = (payload["open"] as? JsonPrimitive)?.booleanOrNull == true
                return Doc(
                    name = str(payload, "name").orEmpty().take(60),
                    about = str(payload, "about").orEmpty().take(500),
                    members = ids("members"),
                    banned = ids("banned"),
                    open = open,
                    openKey = if (open) (payload["post"] as? JsonObject)?.let { str(it, "sendKey") } else null,
                    openSenderId = if (open) (payload["post"] as? JsonObject)?.let { str(it, "senderId") } else null,
                )
            }
        }
    }

    companion object {
        const val GROUP = "group"
        const val POST = "post"
        const val JOIN = "group-join"
        const val KEY = "group-key"
        const val OWNER = "owner"
        const val MEMBER = "member"
        const val READER = "reader"
        const val REQUESTED = "requested"
        private const val FETCH_LIMIT = 100
        private val random = SecureRandom()

        private fun str(o: JsonObject, k: String) = PublicDoc.str(o, k)
    }
}
