package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.ContactEntity
import com.wing.mobileagent.data.DirectDao
import com.wing.mobileagent.data.DirectMessageEntity
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Direct chats (ledger/plans/relay.md §6.3): `chat` messages over the
 * private relay queues between two connected contacts, sealed to the
 * other's key and signed like every other message there. [RelayLink] checks
 * them before [onChat] sees them; what I send is kept here, since it goes to
 * their queue on their relay.
 */
class DirectChat(
    private val dao: DirectDao,
    private val relay: RelayLink,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** Sends [text] to [contactId] (connected through a relay); the message as kept here. */
    suspend fun send(contactId: String, text: String, replyTo: String? = null): DirectMessageEntity {
        val body = text.trim()
        if (body.isEmpty() || body.length > MAX_TEXT) throw IllegalArgumentException(tr("消息须为 1–4000 个字", "A message is 1–4000 characters"))
        val sent = relay.send(contactId, TYPE, buildJsonObject {
            put("text", body)
            if (replyTo != null) put("replyTo", replyTo)
        })
        val message = DirectMessageEntity(
            msgId = str(sent, "msgId")!!, contactId = contactId, mine = true, text = body, replyTo = replyTo,
            at = str(sent, "at") ?: Signed.now(clock()), receivedAt = clock(), read = true,
        )
        dao.put(message)
        return message
    }

    /** A checked chat message from [contact] (RelayLink has verified it and that it is new). */
    suspend fun onChat(contact: ContactEntity, payload: JsonObject, inner: JsonObject) {
        val text = str(payload, "text")?.take(MAX_TEXT)?.takeIf { it.isNotBlank() } ?: throw IllegalArgumentException("chat: no text")
        dao.put(DirectMessageEntity(
            msgId = str(inner, "msgId")!!, contactId = contact.id, mine = false, text = text, replyTo = str(payload, "replyTo"),
            at = str(inner, "at") ?: "", receivedAt = clock(), read = false,
        ))
    }

    /** The latest [limit] messages with [contactId], oldest first. */
    suspend fun messages(contactId: String, limit: Int = 200): List<DirectMessageEntity> = dao.latest(contactId, limit).reversed()

    suspend fun last(contactId: String): DirectMessageEntity? = dao.latest(contactId, 1).firstOrNull()

    suspend fun unread(contactId: String): Int = dao.unread(contactId)

    suspend fun markRead(contactId: String) = dao.markRead(contactId)

    /** Contacts I have messages with. */
    suspend fun contactIds(): List<String> = dao.contactIds()

    suspend fun forget(contactId: String) = dao.deleteFor(contactId)

    suspend fun forgetAll() = dao.clear()

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    companion object {
        const val TYPE = "chat"
        const val MAX_TEXT = 4000
    }
}
