package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.ContactEntity
import com.wing.mobileagent.data.RelayDao
import com.wing.mobileagent.data.RelayQueueEntity
import com.wing.mobileagent.data.RelayRouteEntity
import com.wing.mobileagent.data.RelaySeenEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Contacts reached through a relay (ledger/plans/relay.md §3–4, N1–N2).
 *
 * Connecting: [offer] makes a queue on my relay for one contact and seals
 * its address, with my card, to their card's encryption key, signed by me.
 * The sealed text is safe on any channel. When they take it ([accept]),
 * their app keeps my address and delivers its own address back through my
 * queue; from then on [sync] carries card and statement updates both ways.
 *
 * Every message inside is signed by its sender's identity key and checked
 * against the card I have for them; a message from anyone but the queue's
 * contact is dropped.
 */
class RelayLink(
    private val dao: RelayDao,
    private val contacts: ContactStore,
    private val exchange: Exchange,
    private val client: RelayClient,
    private val myCard: () -> JsonObject?,
    /** Signs with my identity key (may ask for the screen lock). */
    private val signer: (JsonObject) -> JsonObject,
    /** My encryption private key, for opening what was sealed to me. */
    private val encKey: () -> BigInteger,
    private val relayUrl: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    data class Accepted(val added: ContactStore.Added, val replied: Boolean)

    /**
     * Other message types, by type (group-join and group-key from [Groups],
     * chat from [DirectChat]): called with the checked sender, the payload
     * and the whole signed message (for its msgId and time).
     */
    val handlers = HashMap<String, suspend (contact: ContactEntity, payload: JsonObject, inner: JsonObject) -> Unit>()
    data class Synced(val received: Int, val sent: Int, val failed: Int, val errors: List<String>)

    /** none, invited (my queue exists, no address from them yet) or connected (I can deliver to them). */
    suspend fun state(contactId: String): String = when {
        dao.getRoute(contactId) != null -> "connected"
        dao.getQueue(contactId) != null -> "invited"
        else -> "none"
    }

    /** A sealed connection offer for [contactId], to send them any way you like. */
    suspend fun offer(contactId: String): String {
        val contact = contacts.get(contactId) ?: throw IllegalArgumentException(tr("没有这个联系人", "No such contact"))
        val card = myCard() ?: throw IllegalStateException(tr("这台手机还没有身份", "This phone has no identity yet"))
        val queue = queueFor(contactId)
        val inner = inner(card, "offer", buildJsonObject {
            put("card", card)
            put("address", address(queue))
        })
        val env = Envelope.seal(encSpki(contact), OFFER, CanonicalJson.encode(inner).toByteArray())
        return CanonicalJson.encode(buildJsonObject {
            put("v", 1)
            put("type", "sealed")
            put("to", contact.id)
            put("env", env)
        })
    }

    /** Whether [text] is a sealed offer (rather than a card or a bundle). */
    fun isSealed(text: String): Boolean =
        runCatching { (Json.parseToJsonElement(text.trim()).jsonObject["type"] as JsonPrimitive).content == "sealed" }.getOrDefault(false)

    /** Takes a sealed offer: the sender as a contact, their address, and my address sent back if I have a relay. */
    suspend fun accept(text: String): Accepted {
        val card = myCard() ?: throw IllegalStateException(tr("这台手机还没有身份", "This phone has no identity yet"))
        val outer = runCatching { Json.parseToJsonElement(text.trim()).jsonObject }.getOrNull()
            ?: throw IllegalArgumentException(tr("这不是连接邀请", "This is not a connection offer"))
        if ((outer["to"] as? JsonPrimitive)?.content != str(card, "id")) {
            throw IllegalArgumentException(tr("这份连接邀请不是给你的", "This connection offer is not for you"))
        }
        val env = outer["env"] as? JsonObject ?: throw IllegalArgumentException(tr("这不是连接邀请", "This is not a connection offer"))
        val inner = parse(Envelope.open(encKey(), OFFER, env))
        val payload = inner["payload"] as? JsonObject ?: throw IllegalArgumentException("offer: no payload")
        val theirCard = payload["card"] as? JsonObject ?: throw IllegalArgumentException("offer: no card")
        val added = contacts.add(theirCard.toString(), "none")
        checkInner(inner, added.contact, "offer")
        val address = payload["address"] as? JsonObject ?: throw IllegalArgumentException("offer: no address")
        keepRoute(added.contact.id, address)
        val replied = relayUrl() != null && runCatching { sendAddress(added.contact) }.isSuccess
        return Accepted(added, replied)
    }

    /** Fetches from all my queues, takes what checks out, then sends my bundle where it changed. */
    suspend fun sync(): Synced {
        val r = receive()
        val errors = r.errors.toMutableList()
        val sent = sendBundles(errors)
        return Synced(r.received, sent, r.failed, errors)
    }

    /**
     * Fetches and takes what checks out, sending nothing: needs no signature,
     * so it runs with the screen locked (the background check, a watch push).
     * [queueIds]: only these of my queues (null: all).
     */
    suspend fun receive(queueIds: Set<String>? = null): Synced {
        var received = 0
        var failed = 0
        val errors = mutableListOf<String>()
        val enc by lazy { encKey() }
        for (queue in dao.listQueues()) {
            if (queueIds != null && queue.queueId !in queueIds) continue
            val contact = contacts.get(queue.contactId) ?: continue
            var cursor = queue.cursor
            try {
                val recvKey = BigInteger(1, Signed.decode(queue.recvKey))
                while (true) {
                    val batch = client.fetch(queue.relay, queue.queueId, recvKey, cursor)
                    for (m in batch) {
                        cursor = maxOf(cursor, m.ref)
                        val ok = runCatching { take(contact, queue, enc, m.body) }
                        ok.exceptionOrNull()?.let { failed++; errors += "${contact.nickname}: ${it.message}" }
                        if (ok.getOrDefault(false)) received++
                    }
                    if (batch.size < RelayClientLimit) break
                }
            } catch (e: Exception) {
                errors += "${contact.nickname}: ${e.message}"
            }
            if (cursor != queue.cursor) dao.putQueue(queue.copy(cursor = cursor))
        }
        dao.pruneSeen(clock() - SEEN_DAYS * 86_400_000L)
        return Synced(received, 0, failed, errors)
    }

    /** My receiving queues (to watch them). */
    suspend fun queues(): List<RelayQueueEntity> = dao.listQueues()

    /** Sends a signed [type] message with [payload] to [contactId], who must be connected; the message as sent. */
    suspend fun send(contactId: String, type: String, payload: JsonObject): JsonObject {
        val card = myCard() ?: throw IllegalStateException(tr("这台手机还没有身份", "This phone has no identity yet"))
        val contact = contacts.get(contactId) ?: throw IllegalArgumentException(tr("对方不是你的联系人", "They are not one of your contacts"))
        val route = dao.getRoute(contactId)
            ?: throw IllegalStateException(tr("还没有经中继与对方连通：先发送连接邀请", "Not connected through a relay yet: send a connection offer first"))
        val message = inner(card, type, payload)
        deliver(contact, route, message)
        return message
    }

    /** Whether I can deliver to [contactId] (they gave me their address). */
    suspend fun connected(contactId: String): Boolean = dao.getRoute(contactId) != null

    /** Contacts I can deliver to. */
    suspend fun connectedIds(): List<String> = dao.listRoutes().map { it.contactId }

    /** Forgets the relay link to [contactId]: my queue (also on the relay, if it answers) and their address. */
    suspend fun forget(contactId: String) {
        dao.getQueue(contactId)?.let { q ->
            runCatching { client.deleteQueue(q.relay, q.queueId, BigInteger(1, Signed.decode(q.recvKey))) }
        }
        dao.deleteQueue(contactId)
        dao.deleteRoute(contactId)
    }

    /** Forgets every relay link (when the identity is removed). */
    suspend fun forgetAll() {
        dao.listQueues().forEach { forget(it.contactId) }
        dao.clearRoutes()
        dao.clearSeen()
    }

    /** One message from my queue for [contact]: true when it was new and taken. */
    private suspend fun take(contact: ContactEntity, queue: RelayQueueEntity, enc: BigInteger, body: ByteArray): Boolean {
        val inner = parse(Envelope.open(enc, queue.queueId, Envelope.parse(String(body))))
        val type = checkInner(inner, contact, null)
        val msgId = str(inner, "msgId")!!
        if (dao.seen(msgId) > 0) return false
        val payload = inner["payload"] as? JsonObject ?: throw IllegalArgumentException("no payload")
        when (type) {
            "address" -> keepRoute(contact.id, payload)
            "bundle" -> {
                val card = payload["card"] as? JsonObject
                if (card == null || str(card, "id") != contact.id) throw IllegalArgumentException("bundle: not their card")
                exchange.import(CanonicalJson.encode(payload))
            }
            else -> handlers[type]?.invoke(contact, payload, inner) ?: throw IllegalArgumentException("unknown message type: $type")
        }
        dao.markSeen(RelaySeenEntity(msgId, clock()))
        return true
    }

    private suspend fun sendBundles(errors: MutableList<String>): Int {
        val card = myCard() ?: return 0
        val routes = dao.listRoutes()
        if (routes.isEmpty()) return 0
        val (text, _) = exchange.bundle(card)
        val hash = sha256(text)
        var sent = 0
        for (route in routes) {
            if (route.sentHash == hash) continue
            val contact = contacts.get(route.contactId) ?: continue
            try {
                deliver(contact, route, inner(card, "bundle", parse(text.toByteArray())))
                dao.putRoute(route.copy(sentHash = hash, updatedAt = clock()))
                sent++
            } catch (e: Exception) {
                errors += "${contact.nickname}: ${e.message}"
            }
        }
        return sent
    }

    private suspend fun sendAddress(contact: ContactEntity) {
        val card = myCard() ?: return
        val route = dao.getRoute(contact.id) ?: return
        deliver(contact, route, inner(card, "address", address(queueFor(contact.id))))
    }

    private fun deliver(contact: ContactEntity, route: RelayRouteEntity, inner: JsonObject) {
        val env = Envelope.seal(encSpki(contact), route.queueId, CanonicalJson.encode(inner).toByteArray())
        client.deliver(route.relay, route.queueId, Signed.decode(route.sendKey), CanonicalJson.encode(env).toByteArray())
    }

    /** My queue for [contactId], made on my relay the first time. */
    private suspend fun queueFor(contactId: String): RelayQueueEntity {
        dao.getQueue(contactId)?.let { return it }
        val relay = relayUrl() ?: throw IllegalStateException(tr("先在设置 › 中继填写你的中继地址", "Set your relay first in Settings › Relay"))
        val recvKey = IdentityKeys.newScalar(random)
        val sendKey = ByteArray(32).also { random.nextBytes(it) }
        val queueId = client.create(relay, recvKey, sendKey)
        val queue = RelayQueueEntity(contactId, RelayClient.base(relay), queueId, Signed.encode(IdentityKeys.bytes(recvKey)), Signed.encode(sendKey), 0, clock())
        dao.putQueue(queue)
        return queue
    }

    private fun address(queue: RelayQueueEntity) = buildJsonObject {
        put("relay", queue.relay)
        put("queueId", queue.queueId)
        put("sendKey", queue.sendKey)
    }

    private suspend fun keepRoute(contactId: String, address: JsonObject) {
        val relay = RelayClient.base(str(address, "relay") ?: throw IllegalArgumentException("address: no relay"))
        val queueId = str(address, "queueId")?.takeIf { QUEUE_ID.matches(it) } ?: throw IllegalArgumentException("address: bad queueId")
        val sendKey = str(address, "sendKey")?.takeIf { runCatching { Signed.decode(it).size == 32 }.getOrDefault(false) }
            ?: throw IllegalArgumentException("address: bad sendKey")
        val old = dao.getRoute(contactId)
        val same = old != null && old.relay == relay && old.queueId == queueId && old.sendKey == sendKey
        dao.putRoute(RelayRouteEntity(contactId, relay, queueId, sendKey, if (same) old!!.sentHash else null, clock()))
    }

    private fun inner(card: JsonObject, type: String, payload: JsonObject): JsonObject = signer(buildJsonObject {
        put("v", 1)
        put("msgId", Signed.encode(ByteArray(16).also { random.nextBytes(it) }))
        put("from", str(card, "id"))
        put("type", type)
        put("at", Signed.now(clock()))
        put("payload", payload)
    })

    /** Checks [inner] is from [contact], signed by their key; returns its type. */
    private fun checkInner(inner: JsonObject, contact: ContactEntity, type: String?): String {
        if ((inner["v"] as? JsonPrimitive)?.content != "1") throw IllegalArgumentException("message: not v1")
        if (str(inner, "from") != contact.id) throw IllegalArgumentException(tr("消息不是这个联系人发的", "The message is not from this contact"))
        if (str(inner, "msgId").isNullOrEmpty()) throw IllegalArgumentException("message: no msgId")
        val t = str(inner, "type") ?: throw IllegalArgumentException("message: no type")
        if (type != null && t != type) throw IllegalArgumentException("message: expected $type")
        if (!Signed.verify(inner, Signed.decode(contact.key))) throw IllegalArgumentException(tr("消息签名不对", "The message's signature is wrong"))
        return t
    }

    private fun encSpki(contact: ContactEntity): ByteArray {
        val card = parse(contact.cardJson.toByteArray())
        return Signed.decode(str(card, "encKey") ?: throw IllegalStateException("the card has no encKey"))
    }

    private fun parse(bytes: ByteArray): JsonObject =
        runCatching { Json.parseToJsonElement(String(bytes)).jsonObject }.getOrNull() ?: throw IllegalArgumentException("not JSON")

    private fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun sha256(text: String) = Signed.encode(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))

    companion object {
        /** Context of sealed offers (not bound to a queue). */
        const val OFFER = "offer"
        private const val SEEN_DAYS = 60
        /** network-relay's FetchLimit: a full batch means there may be more. */
        private const val RelayClientLimit = 100
        private val QUEUE_ID = Regex("[A-Za-z0-9_-]{22,64}")
        private val random = SecureRandom()
    }
}
