package com.wing.mobileagent.trust

import com.wing.mobileagent.data.AttestationDao
import com.wing.mobileagent.data.AttestationEntity
import com.wing.mobileagent.data.ContactDao
import com.wing.mobileagent.data.ContactEntity
import com.wing.mobileagent.data.RelayDao
import com.wing.mobileagent.data.RelayQueueEntity
import com.wing.mobileagent.data.RelayRouteEntity
import com.wing.mobileagent.data.RelaySeenEntity
import com.wing.mobileagent.remote.fingerprintOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

class RelayLinkTest {
    /** An in-memory relay with network-relay's checks (receiver signature, sender HMAC over the body). */
    class FakeRelay : RelayClient.Http {
        class Q(val recvKey: ByteArray, val sendKey: ByteArray, val messages: MutableList<Pair<Long, ByteArray>> = mutableListOf(), var next: Long = 1)
        val queues = HashMap<String, Q>()
        private var counter = 0

        override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Pair<Int, String> {
            val path = url.substringAfter("://").substringAfter('/').let { "/$it" }
            val parts = path.substringBefore('?').split('/').filter { it.isNotEmpty() }
            return when {
                method == "GET" && path == "/v1/info" -> 200 to """{"version":"fake"}"""
                method == "POST" && parts == listOf("v1", "queues") -> {
                    val o = Json.parseToJsonElement(String(body!!)).jsonObject
                    val id = "queue-${++counter}-abcdefghijklmnopqrstu"
                    queues[id] = Q(Signed.decode((o["recvKey"] as JsonPrimitive).content), Signed.decode((o["sendKey"] as JsonPrimitive).content))
                    200 to """{"queueId":"$id"}"""
                }
                method == "POST" && parts.size == 4 && parts[3] == "messages" -> {
                    val q = queues[parts[2]] ?: return 404 to """{"error":"no such queue"}"""
                    val t = headers["X-Relay-Time"]!!
                    val sum = MessageDigest.getInstance("SHA-256").digest(body!!).joinToString("") { "%02x".format(it) }
                    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(q.sendKey, "HmacSHA256")) }.doFinal("${parts[2]}\n$t\n$sum".toByteArray())
                    if (!mac.contentEquals(Signed.decode(headers["X-Relay-Auth"]!!))) return 403 to """{"error":"bad sender credential"}"""
                    val ref = q.next++
                    q.messages += ref to body
                    200 to """{"msgRef":"$ref"}"""
                }
                method == "GET" && parts.size == 4 && parts[3] == "messages" -> {
                    val q = queues[parts[2]] ?: return 404 to "{}"
                    if (!receiverOk(q, method, path, headers)) return 403 to """{"error":"bad receiver signature"}"""
                    val after = path.substringAfter("after=", "0").toLong()
                    200 to buildJsonObject {
                        put("messages", buildJsonArray {
                            q.messages.filter { it.first > after }.forEach { (ref, b) ->
                                add(buildJsonObject { put("msgRef", ref.toString()); put("at", 0); put("body", Signed.encode(b)) })
                            }
                        })
                    }.toString()
                }
                method == "DELETE" && parts.size == 3 -> {
                    val q = queues[parts[2]] ?: return 404 to "{}"
                    if (!receiverOk(q, method, path, headers)) return 403 to "{}"
                    queues.remove(parts[2])
                    204 to ""
                }
                else -> 404 to "{}"
            }
        }

        private fun receiverOk(q: Q, method: String, path: String, headers: Map<String, String>): Boolean {
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(q.recvKey))
            return Signature.getInstance("SHA256withECDSA").apply { initVerify(key); update("$method\n$path\n${headers["X-Relay-Time"]}".toByteArray()) }
                .verify(Signed.decode(headers["X-Relay-Sig"]!!))
        }
    }

    private class Contacts : ContactDao {
        val rows = linkedMapOf<String, ContactEntity>()
        override suspend fun listContacts() = rows.values.toList()
        override suspend fun getContact(id: String) = rows[id]
        override suspend fun putContact(contact: ContactEntity) { rows[contact.id] = contact }
        override suspend fun deleteContact(id: String) { rows.remove(id) }
    }

    private class Statements : AttestationDao {
        val rows = HashMap<List<String>, AttestationEntity>()
        override suspend fun listAttestations() = rows.values.toList()
        override suspend fun getAttestation(type: String, fromId: String, toId: String, scope: String) = rows[listOf(type, fromId, toId, scope)]
        override suspend fun putAttestation(attestation: AttestationEntity) {
            rows[listOf(attestation.type, attestation.fromId, attestation.toId, attestation.scope)] = attestation
        }
        override suspend fun deleteFrom(fromId: String) { rows.values.removeAll { it.fromId == fromId } }
    }

    private class Relays : RelayDao {
        val queues = HashMap<String, RelayQueueEntity>()
        val routes = HashMap<String, RelayRouteEntity>()
        val seen = HashMap<String, Long>()
        override suspend fun listQueues() = queues.values.toList()
        override suspend fun getQueue(contactId: String) = queues[contactId]
        override suspend fun putQueue(queue: RelayQueueEntity) { queues[queue.contactId] = queue }
        override suspend fun deleteQueue(contactId: String) { queues.remove(contactId) }
        override suspend fun listRoutes() = routes.values.toList()
        override suspend fun getRoute(contactId: String) = routes[contactId]
        override suspend fun putRoute(route: RelayRouteEntity) { routes[route.contactId] = route }
        override suspend fun deleteRoute(contactId: String) { routes.remove(contactId) }
        override suspend fun seen(msgId: String) = if (seen.containsKey(msgId)) 1 else 0
        override suspend fun markSeen(seen: RelaySeenEntity) { this.seen.putIfAbsent(seen.msgId, seen.at) }
        override suspend fun pruneSeen(before: Long) { seen.values.removeAll { it < before } }
        override suspend fun clearSeen() = seen.clear()
        override suspend fun clearQueues() = queues.clear()
        override suspend fun clearRoutes() = routes.clear()
    }

    private class Phone(nickname: String, net: FakeRelay, url: String? = "https://relay.example") {
        val key: BigInteger = IdentityKeys.newScalar()
        val id: String = fingerprintOf(IdentityKeys.publicSpki(key))
        val enc: BigInteger = IdentityKeys.scalar(IdentityKeys.bytes(key), IdentityKeys.infoEnc(1))
        val card: JsonObject = Signed.sign(Signed.card(IdentityKeys.publicSpki(key), nickname, IdentityKeys.publicSpki(enc), 1, Signed.now(1000))) { IdentityKeys.sign(key, it) }
        val contacts = ContactStore(Contacts(), { id })
        val trust = TrustStore(Statements(), { id }, { o -> Signed.sign(o) { IdentityKeys.sign(key, it) } })
        val exchange = Exchange(contacts, trust)
        val relays = Relays()
        var relayUrl = url
        val link = RelayLink(relays, contacts, exchange, RelayClient(net), { card }, { o -> Signed.sign(o) { IdentityKeys.sign(key, it) } }, { enc }, { relayUrl })
    }

    @Test fun connectThenUpdatesFlowBothWays(): Unit = runBlocking {
        val net = FakeRelay()
        val alice = Phone("alice", net)
        val bob = Phone("bob", net)
        val carol = Phone("carol", net)

        // Alice has Bob's card (scanned), and makes him an offer.
        alice.contacts.add(CanonicalJson.encode(bob.card), "inperson")
        val offer = alice.link.offer(bob.id)
        assertTrue(alice.link.isSealed(offer))
        assertFalse(offer.contains("alice")) // the card inside is sealed
        assertEquals("invited", alice.link.state(bob.id))
        // Only Bob can open it.
        assertThrows(IllegalArgumentException::class.java) { runBlocking { carol.link.accept(offer) } }

        val accepted = bob.link.accept(offer)
        assertEquals("new", accepted.added.result)
        assertTrue(accepted.replied)
        assertEquals("connected", bob.link.state(alice.id))

        // Alice syncs: gets Bob's address, sends her bundle.
        alice.trust.sign("rely", carol.id, 2)
        alice.trust.setShare(carol.id, "contacts")
        val a1 = alice.link.sync()
        assertEquals(1, a1.received)
        assertEquals(1, a1.sent)
        assertEquals("connected", alice.link.state(bob.id))

        // Bob syncs: gets Alice's bundle with her statement about Carol, sends his.
        val b1 = bob.link.sync()
        assertEquals(listOf<String>(), b1.errors)
        assertEquals(1, b1.received)
        assertEquals(1, b1.sent)
        bob.trust.sign("rely", alice.id, 2)
        assertEquals(0.8, bob.trust.explain(carol.id)!!.value, 1e-9)

        // Nothing changed: nothing more is sent; the next change goes out.
        // Bob's trust in Alice is not shared, so his bundle did not change.
        assertEquals(0, bob.link.sync().sent)
        val a2 = alice.link.sync()
        assertEquals(1, a2.received)
        assertEquals(0, a2.sent)
        alice.trust.sign("rely", carol.id, 1)
        assertEquals(1, alice.link.sync().sent)
        bob.link.sync()
        assertEquals(0.4, bob.trust.explain(carol.id)!!.value, 1e-9)
    }

    @Test fun dropsWhatIsNotFromTheContact(): Unit = runBlocking {
        val net = FakeRelay()
        val alice = Phone("alice", net)
        val bob = Phone("bob", net)
        val mallory = Phone("mallory", net)
        alice.contacts.add(CanonicalJson.encode(bob.card), "inperson")
        bob.link.accept(alice.link.offer(bob.id))
        alice.link.sync()

        // Mallory got hold of Alice's queue for Bob (address and send key) and writes in Bob's name.
        val queue = alice.relays.queues[bob.id]!!
        val client = RelayClient(net)
        val inner = Signed.sign(buildJsonObject {
            put("v", 1); put("msgId", "m1"); put("from", bob.id); put("type", "address")
            put("at", Signed.now(5000)); put("payload", buildJsonObject { })
        }) { IdentityKeys.sign(mallory.key, it) }
        val env = Envelope.seal(IdentityKeys.publicSpki(alice.enc), queue.queueId, CanonicalJson.encode(inner).toByteArray())
        client.deliver(queue.relay, queue.queueId, Signed.decode(queue.sendKey), CanonicalJson.encode(env).toByteArray())
        val r = alice.link.sync()
        assertEquals(0, r.received)
        assertEquals(1, r.failed)
        assertTrue(r.errors.single().contains("signature"))

        // A wrong send key is refused by the relay itself.
        assertThrows(RelayClient.RelayError::class.java) { client.deliver(queue.relay, queue.queueId, ByteArray(32), "x".toByteArray()) }
        // Forgetting Bob deletes the queue on the relay.
        alice.link.forget(bob.id)
        assertFalse(net.queues.containsKey(queue.queueId))
        assertEquals("none", alice.link.state(bob.id))
    }

    @Test fun envelopesAreBoundToTheirQueue() {
        val enc = IdentityKeys.newScalar()
        val env = Envelope.seal(IdentityKeys.publicSpki(enc), "queue-a", "hello".toByteArray())
        assertEquals("hello", String(Envelope.open(enc, "queue-a", env)))
        assertThrows(IllegalArgumentException::class.java) { Envelope.open(enc, "queue-b", env) }
        assertThrows(IllegalArgumentException::class.java) { Envelope.open(IdentityKeys.newScalar(), "queue-a", env) }
        val tampered = JsonObject(env + ("ct" to JsonPrimitive(Signed.encode(Signed.decode((env["ct"] as JsonPrimitive).content).also { it[0] = (it[0] + 1).toByte() }))))
        assertThrows(IllegalArgumentException::class.java) { Envelope.open(enc, "queue-a", tampered) }
        assertThrows(IllegalArgumentException::class.java) { RelayClient.base("http://relay.example") }
        assertEquals("http://127.0.0.1:8443", RelayClient.base("http://127.0.0.1:8443/"))
    }
}
