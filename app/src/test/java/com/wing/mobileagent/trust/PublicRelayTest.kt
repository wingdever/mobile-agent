package com.wing.mobileagent.trust

import com.wing.mobileagent.data.AttestationDao
import com.wing.mobileagent.data.AttestationEntity
import com.wing.mobileagent.data.ContactDao
import com.wing.mobileagent.data.ContactEntity
import com.wing.mobileagent.data.DirectDao
import com.wing.mobileagent.data.DirectMessageEntity
import com.wing.mobileagent.data.GroupEntity
import com.wing.mobileagent.data.GroupMemberEntity
import com.wing.mobileagent.data.GroupPostEntity
import com.wing.mobileagent.data.PublicDao
import com.wing.mobileagent.data.PublicFollowEntity
import com.wing.mobileagent.data.PublicSlotEntity
import com.wing.mobileagent.data.RelayDao
import com.wing.mobileagent.data.RelayQueueEntity
import com.wing.mobileagent.data.RelayRouteEntity
import com.wing.mobileagent.data.RelaySeenEntity
import com.wing.mobileagent.remote.fingerprintOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** Public slots, profiles and groups against an in-memory relay with network-relay's checks. */
class PublicRelayTest {
    class FakeRelay : RelayClient.Http {
        class Q(val recvKey: ByteArray, val sendKey: ByteArray, val publicRead: Boolean) {
            val senders = HashMap<String, ByteArray>()
            var nextSender = 0
            val messages = mutableListOf<Pair<Long, ByteArray>>()
            var next = 1L
        }
        class S(val writeKey: ByteArray, val seq: Long, val body: ByteArray)
        val queues = HashMap<String, Q>()
        val slots = HashMap<String, S>()
        private var counter = 0

        override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Pair<Int, String> {
            val path = "/" + url.substringAfter("://").substringAfter('/')
            val parts = path.substringBefore('?').split('/').filter { it.isNotEmpty() }
            fun obj() = Json.parseToJsonElement(String(body!!)).jsonObject
            fun s(o: JsonObject, k: String) = (o[k] as JsonPrimitive).content
            return when {
                method == "POST" && parts == listOf("v1", "queues") -> {
                    val o = obj()
                    val id = "queue-${++counter}-abcdefghijklmnopqrstu"
                    queues[id] = Q(Signed.decode(s(o, "recvKey")), Signed.decode(s(o, "sendKey")), (o["publicRead"] as? JsonPrimitive)?.booleanOrNull == true)
                    200 to """{"queueId":"$id"}"""
                }
                method == "POST" && parts.size == 4 && parts[3] == "messages" -> {
                    val q = queues[parts[2]] ?: return 404 to "{}"
                    val sid = headers["X-Relay-Sender"]
                    val key = if (sid == null || sid == "0") q.sendKey else q.senders[sid] ?: return 403 to """{"error":"bad sender credential"}"""
                    val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(key, "HmacSHA256")) }
                        .doFinal("${parts[2]}\n${headers["X-Relay-Time"]}\n${hex(body!!)}".toByteArray())
                    if (!mac.contentEquals(Signed.decode(headers["X-Relay-Auth"]!!))) return 403 to """{"error":"bad sender credential"}"""
                    val ref = q.next++
                    q.messages += ref to body
                    200 to """{"msgRef":"$ref"}"""
                }
                method == "GET" && parts.size == 4 && parts[3] == "messages" -> {
                    val q = queues[parts[2]] ?: return 404 to "{}"
                    if (!q.publicRead && !sigOk(q.recvKey, "$method\n$path\n${headers["X-Relay-Time"]}", headers)) return 403 to "{}"
                    val after = path.substringAfter("after=", "0").toLong()
                    200 to buildJsonObject {
                        put("messages", buildJsonArray {
                            q.messages.filter { it.first > after }.forEach { (ref, b) ->
                                add(buildJsonObject { put("msgRef", ref.toString()); put("at", 0); put("body", Signed.encode(b)) })
                            }
                        })
                    }.toString()
                }
                method == "DELETE" && parts.size == 5 && parts[3] == "messages" -> {
                    val q = queues[parts[2]] ?: return 404 to "{}"
                    if (!sigOk(q.recvKey, "$method\n$path\n${headers["X-Relay-Time"]}", headers)) return 403 to "{}"
                    q.messages.removeAll { it.first == parts[4].toLong() }
                    204 to ""
                }
                method == "POST" && parts.size == 4 && parts[3] == "senders" -> {
                    val q = queues[parts[2]] ?: return 404 to "{}"
                    if (!q.publicRead) return 403 to "{}"
                    if (!sigOk(q.recvKey, "$method\n$path\n${headers["X-Relay-Time"]}\n${hex(body!!)}", headers)) return 403 to "{}"
                    val sid = (++q.nextSender).toString()
                    q.senders[sid] = Signed.decode(s(obj(), "sendKey"))
                    200 to """{"senderId":"$sid"}"""
                }
                method == "DELETE" && parts.size == 5 && parts[3] == "senders" -> {
                    val q = queues[parts[2]] ?: return 404 to "{}"
                    if (!sigOk(q.recvKey, "$method\n$path\n${headers["X-Relay-Time"]}", headers)) return 403 to "{}"
                    q.senders.remove(parts[4])
                    204 to ""
                }
                method == "DELETE" && parts.size == 3 && parts[1] == "queues" -> {
                    val q = queues[parts[2]] ?: return 404 to "{}"
                    if (!sigOk(q.recvKey, "$method\n$path\n${headers["X-Relay-Time"]}", headers)) return 403 to "{}"
                    queues.remove(parts[2])
                    204 to ""
                }
                method == "PUT" && parts.size == 3 && parts[1] == "slots" -> {
                    val o = obj()
                    val key = Signed.decode(s(o, "writeKey"))
                    val seq = (o["seq"] as JsonPrimitive).longOrNull!!
                    val old = slots[parts[2]]
                    if (!sigOk(old?.writeKey ?: key, "$method\n$path\n${headers["X-Relay-Time"]}\n${hex(body!!)}", headers)) return 403 to """{"error":"bad signature"}"""
                    if (old != null && (!old.writeKey.contentEquals(key) || seq <= old.seq)) return 409 to """{"error":"stale"}"""
                    slots[parts[2]] = S(key, seq, Signed.decode(s(o, "body")))
                    200 to """{"seq":$seq}"""
                }
                method == "GET" && parts.size == 3 && parts[1] == "slots" -> {
                    val sl = slots[parts[2]] ?: return 404 to """{"error":"no such slot"}"""
                    200 to """{"seq":${sl.seq},"at":0,"body":"${Signed.encode(sl.body)}"}"""
                }
                method == "DELETE" && parts.size == 3 && parts[1] == "slots" -> {
                    val sl = slots[parts[2]] ?: return 404 to "{}"
                    if (!sigOk(sl.writeKey, "$method\n$path\n${headers["X-Relay-Time"]}\n${hex(ByteArray(0))}", headers)) return 403 to "{}"
                    slots.remove(parts[2])
                    204 to ""
                }
                else -> 404 to "{}"
            }
        }

        private fun hex(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

        private fun sigOk(spki: ByteArray, signed: String, headers: Map<String, String>): Boolean {
            val sig = headers["X-Relay-Sig"] ?: return false
            val key = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(spki))
            return Signature.getInstance("SHA256withECDSA").apply { initVerify(key); update(signed.toByteArray()) }.verify(Signed.decode(sig))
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

    private class Publics : PublicDao {
        val slots = HashMap<String, PublicSlotEntity>()
        val follows = HashMap<String, PublicFollowEntity>()
        val groups = HashMap<String, GroupEntity>()
        val posts = linkedMapOf<String, GroupPostEntity>()
        val members = linkedMapOf<Pair<String, String>, GroupMemberEntity>()
        override suspend fun slotsOf(kind: String) = slots.values.filter { it.kind == kind }
        override suspend fun getSlot(slotId: String) = slots[slotId]
        override suspend fun putSlot(slot: PublicSlotEntity) { slots[slot.slotId] = slot }
        override suspend fun deleteSlot(slotId: String) { slots.remove(slotId) }
        override suspend fun listFollows() = follows.values.toList()
        override suspend fun getFollow(contactId: String) = follows[contactId]
        override suspend fun putFollow(follow: PublicFollowEntity) { follows[follow.contactId] = follow }
        override suspend fun deleteFollow(contactId: String) { follows.remove(contactId) }
        override suspend fun listGroups() = groups.values.sortedByDescending { it.updatedAt }
        override suspend fun getGroup(slotId: String) = groups[slotId]
        override suspend fun putGroup(group: GroupEntity) { groups[group.slotId] = group }
        override suspend fun deleteGroup(slotId: String) { groups.remove(slotId) }
        override suspend fun latestPosts(groupId: String, limit: Int) = posts.values.filter { it.groupId == groupId }.sortedByDescending { it.ref }.take(limit)
        override suspend fun hasPost(msgId: String) = if (posts.containsKey(msgId)) 1 else 0
        override suspend fun authorKey(fromId: String) = posts.values.firstOrNull { it.fromId == fromId }?.authorKey
        override suspend fun putPost(post: GroupPostEntity) { posts.putIfAbsent(post.msgId, post) }
        override suspend fun deletePostsFrom(groupId: String, fromId: String) { posts.values.removeAll { it.groupId == groupId && it.fromId == fromId } }
        override suspend fun deletePost(groupId: String, ref: Long) { posts.values.removeAll { it.groupId == groupId && it.ref == ref } }
        override suspend fun deletePosts(groupId: String) { posts.values.removeAll { it.groupId == groupId } }
        override suspend fun members(groupId: String) = members.values.filter { it.groupId == groupId }
        override suspend fun getMember(groupId: String, memberId: String) = members[groupId to memberId]
        override suspend fun putMember(member: GroupMemberEntity) { members[member.groupId to member.memberId] = member }
        override suspend fun deleteMember(groupId: String, memberId: String) { members.remove(groupId to memberId) }
        override suspend fun deleteMembers(groupId: String) { members.keys.removeAll { it.first == groupId } }
        override suspend fun clearSlots() = slots.clear()
        override suspend fun clearFollows() = follows.clear()
    }

    private class Directs : DirectDao {
        val rows = linkedMapOf<String, DirectMessageEntity>()
        override suspend fun latest(contactId: String, limit: Int) = rows.values.filter { it.contactId == contactId }.sortedByDescending { it.receivedAt }.take(limit)
        override suspend fun unread(contactId: String) = rows.values.count { it.contactId == contactId && !it.mine && !it.read }
        override suspend fun contactIds() = rows.values.map { it.contactId }.distinct()
        override suspend fun put(message: DirectMessageEntity) { rows.putIfAbsent(message.msgId, message) }
        override suspend fun markRead(contactId: String) { rows.replaceAll { _, m -> if (m.contactId == contactId) m.copy(read = true) else m } }
        override suspend fun deleteFor(contactId: String) { rows.values.removeAll { it.contactId == contactId } }
        override suspend fun clear() = rows.clear()
    }

    private class Phone(nickname: String, net: RelayClient.Http, url: String? = "https://relay.example") {
        val key: BigInteger = IdentityKeys.newScalar()
        val id: String = fingerprintOf(IdentityKeys.publicSpki(key))
        val enc: BigInteger = IdentityKeys.scalar(IdentityKeys.bytes(key), IdentityKeys.infoEnc(1))
        val card: JsonObject = Signed.sign(Signed.card(IdentityKeys.publicSpki(key), nickname, IdentityKeys.publicSpki(enc), 1, Signed.now(1000))) { IdentityKeys.sign(key, it) }
        val sign = { o: JsonObject -> Signed.sign(o) { IdentityKeys.sign(key, it) } }
        val contacts = ContactStore(Contacts(), { id })
        val trust = TrustStore(Statements(), { id }, sign)
        val exchange = Exchange(contacts, trust)
        val relays = Relays()
        val publics = Publics()
        val client = RelayClient(net)
        val link = RelayLink(relays, contacts, exchange, client, { card }, sign, { enc }, { url })
        val profile = PublicProfile(publics, exchange, client, { card }, sign, { url })
        val groups = Groups(publics, client, { card }, sign, { url }, { c, t, p -> link.send(c, t, p) }).also { g ->
            link.handlers[Groups.JOIN] = { c, p, _ -> g.onJoin(c, p) }
            link.handlers[Groups.KEY] = { c, p, _ -> g.onKey(c, p) }
        }
        var tick = 1000L
        val chat = DirectChat(Directs(), link) { tick++ }.also { c ->
            link.handlers[DirectChat.TYPE] = { contact, p, inner -> c.onChat(contact, p, inner) }
        }

        /** Connects with [other] through the relay, both ways. */
        suspend fun connect(other: Phone) {
            contacts.add(CanonicalJson.encode(other.card), "inperson")
            other.link.accept(link.offer(other.id))
            link.sync()
        }
    }

    @Test fun publicProfileIsReadByStrangersAndCannotRollBack(): Unit = runBlocking {
        val net = FakeRelay()
        val alice = Phone("alice", net)
        val bob = Phone("bob", net)
        val carol = Phone("carol", net)
        alice.trust.sign("rely", carol.id, 2)
        alice.trust.setShare(carol.id, "contacts")

        assertTrue(alice.profile.publish())
        assertFalse(alice.profile.publish()) // nothing changed
        val text = alice.profile.address()!!.text()
        val address = PublicDoc.parseAddress(text)!!

        // Bob has never met Alice: reading her profile adds her (not verified) with her statement.
        val imported = bob.profile.follow(address)
        assertEquals("new", imported.added.result)
        assertEquals("none", imported.added.contact.verified)
        assertEquals(1, imported.kept)

        // A change is picked up on refresh.
        alice.trust.sign("rely", carol.id, 1)
        assertTrue(alice.profile.publish())
        assertEquals(1, bob.profile.refresh(mutableListOf()))

        // The relay cannot hand Bob an older version.
        val slot = net.slots[address.slotId]!!
        val old = FakeRelay.S(slot.writeKey, 1, slot.body)
        alice.profile.publish(force = true)
        net.slots[address.slotId] = FakeRelay.S(slot.writeKey, slot.seq + 5, old.body) // stale doc, seq inside is low
        val errors = mutableListOf<String>()
        assertEquals(0, bob.profile.refresh(errors))
        // A stranger cannot overwrite the slot.
        assertThrows(RelayClient.RelayError::class.java) {
            bob.client.putSlot(address.relay, address.slotId, IdentityKeys.newScalar(), 99, "{}".toByteArray())
        }
        alice.profile.unpublish()
        assertFalse(net.slots.containsKey(address.slotId))
    }

    @Test fun groupMembersPostReadersReadRemovedMembersStop(): Unit = runBlocking {
        val net = FakeRelay()
        val owner = Phone("owner", net)
        val member = Phone("member", net)
        val reader = Phone("reader", net)

        val group = owner.groups.create("hikers", "weekend walks", open = false)
        val address = owner.groups.address(group)
        owner.groups.post(group.slotId, "welcome")

        // Anyone reads, without being anyone's contact.
        reader.groups.follow(PublicDoc.parseAddress(address.text())!!)
        assertEquals(1, reader.groups.refresh(group.slotId))
        assertEquals("welcome", reader.groups.posts(group.slotId).single().text)
        // A reader cannot post.
        assertThrows(IllegalStateException::class.java) { runBlocking { reader.groups.post(group.slotId, "hi") } }

        // Member asks to join over the private link; the owner lets them in.
        owner.connect(member)
        member.groups.follow(address)
        member.groups.requestJoin(group.slotId, "me please")
        owner.link.sync()
        assertEquals(Groups.REQUESTED, owner.groups.members(group.slotId).single().state)
        owner.groups.approve(group.slotId, member.id)
        member.link.sync()
        assertEquals(Groups.MEMBER, member.groups.get(group.slotId).role)
        member.groups.refresh(group.slotId)
        member.groups.post(group.slotId, "hello all")

        assertEquals(1, reader.groups.refresh(group.slotId))
        assertEquals(listOf("welcome", "hello all"), reader.groups.posts(group.slotId).map { it.text })
        assertEquals("member", reader.groups.posts(group.slotId).last().authorName)

        // A post forged in the member's name with the open key is dropped (signature), and one for another group too.
        val q = net.queues[group.queueId]!!
        val forged = Signed.sign(PublicDoc.unsigned(member.card, Groups.POST, null, Signed.now(1), buildJsonObject { put("text", "forged") },
            mapOf("msgId" to "forged-1", "group" to group.slotId))) { IdentityKeys.sign(reader.key, it) }
        owner.client.deliver(group.queueRelay, group.queueId, q.sendKey, CanonicalJson.encode(forged).toByteArray())
        val elsewhere = member.sign(PublicDoc.unsigned(member.card, Groups.POST, null, Signed.now(1), buildJsonObject { put("text", "moved") },
            mapOf("msgId" to "moved-1", "group" to "some-other-group-abcdefgh")))
        owner.client.deliver(group.queueRelay, group.queueId, q.sendKey, CanonicalJson.encode(elsewhere).toByteArray())
        assertEquals(0, reader.groups.refresh(group.slotId))

        // Removed: key revoked on the relay, banned in the document, posts hidden for readers.
        owner.groups.remove(group.slotId, member.id)
        assertThrows(RelayClient.RelayError::class.java) { runBlocking { member.groups.post(group.slotId, "still here?") } }
        reader.groups.refresh(group.slotId)
        assertEquals(listOf("welcome"), reader.groups.posts(group.slotId).map { it.text })
        member.groups.refresh(group.slotId)
        assertEquals(Groups.READER, member.groups.get(group.slotId).role)
    }

    @Test fun openGroupLetsAnyonePostExceptTheBanned(): Unit = runBlocking {
        val net = FakeRelay()
        val owner = Phone("owner", net)
        val stranger = Phone("stranger", net)
        val group = owner.groups.create("default", "", open = true)
        stranger.groups.follow(owner.groups.address(group))
        stranger.groups.post(group.slotId, "hi from nowhere")
        assertEquals(1, owner.groups.refresh(group.slotId))

        owner.groups.remove(group.slotId, stranger.id)
        stranger.groups.post(group.slotId, "again") // the open key still works on the relay…
        assertEquals(0, owner.groups.refresh(group.slotId)) // …but readers drop the banned
        assertTrue(owner.groups.posts(group.slotId).isEmpty())

        val openKey = Groups.Doc.of((Json.parseToJsonElement(owner.groups.get(group.slotId).docJson).jsonObject["payload"]) as JsonObject)
        owner.groups.setOpen(group.slotId, false)
        // The key that was public no longer works on the relay.
        assertThrows(RelayClient.RelayError::class.java) {
            stranger.client.deliver(group.queueRelay, group.queueId, Signed.decode(openKey.openKey!!), "x".toByteArray(), openKey.openSenderId)
        }
        stranger.groups.refresh(group.slotId)
        assertThrows(IllegalStateException::class.java) { runBlocking { stranger.groups.post(group.slotId, "closed?") } }

        // Leaving my own group deletes it from the relay.
        owner.groups.leave(group.slotId)
        assertFalse(net.queues.containsKey(group.queueId))
        assertFalse(net.slots.containsKey(group.slotId))
    }

    /**
     * The same flows against a real network-relay, when RELAY_LIVE names one
     * (e.g. RELAY_LIVE=http://127.0.0.1:18443 with `network-relay -addr 127.0.0.1:18443`).
     */
    @Test fun againstARealRelay(): Unit = runBlocking {
        val url = System.getenv("RELAY_LIVE")
        assumeTrue("set RELAY_LIVE to run against a real relay", !url.isNullOrBlank())
        val net = RelayClient.OkHttp()
        val owner = Phone("owner", net, url)
        val member = Phone("member", net, url)
        val reader = Phone("reader", net, url)

        // Public profile: published, read by a stranger, taken down.
        owner.trust.sign("rely", reader.id, 1)
        owner.trust.setShare(reader.id, "contacts")
        assertTrue(owner.profile.publish())
        assertEquals(1, reader.profile.follow(owner.profile.address()!!).kept)

        // Group: owner posts, member joins over the private link and posts, reader reads both.
        val group = owner.groups.create("live", "", open = false)
        owner.groups.post(group.slotId, "welcome")
        owner.connect(member)
        member.groups.follow(owner.groups.address(group))
        member.groups.requestJoin(group.slotId, "")
        owner.link.sync()
        owner.groups.approve(group.slotId, member.id)
        member.link.sync()
        member.groups.post(group.slotId, "hello")
        reader.groups.follow(owner.groups.address(group))
        assertEquals(2, reader.groups.refresh(group.slotId))

        // Removed member: the relay refuses their key.
        owner.groups.remove(group.slotId, member.id)
        assertThrows(RelayClient.RelayError::class.java) { runBlocking { member.groups.post(group.slotId, "again") } }
        // Open, then closed again: the public key stops working.
        owner.groups.setOpen(group.slotId, true)
        reader.groups.refresh(group.slotId)
        reader.groups.post(group.slotId, "open now")
        // The owner's first fetch: its own welcome and the open post; the removed member's post is dropped.
        assertEquals(2, owner.groups.refresh(group.slotId))
        assertEquals(listOf("welcome", "open now"), owner.groups.posts(group.slotId).map { it.text })
        owner.groups.setOpen(group.slotId, false)
        reader.groups.refresh(group.slotId)
        assertThrows(IllegalStateException::class.java) { runBlocking { reader.groups.post(group.slotId, "closed") } }

        owner.groups.leave(group.slotId)
        owner.profile.unpublish()
        assertEquals(null, RelayClient(net).getSlot(url!!, group.slotId))
    }

    @Test fun directChatGoesOnlyToTheContactAndCountsUnread(): Unit = runBlocking {
        val net = FakeRelay()
        val alice = Phone("alice", net)
        val bob = Phone("bob", net)
        val carol = Phone("carol", net)
        // Not connected yet: nothing to send to.
        alice.contacts.add(CanonicalJson.encode(bob.card), "inperson")
        assertThrows(IllegalStateException::class.java) { runBlocking { alice.chat.send(bob.id, "hi") } }

        alice.connect(bob)
        alice.chat.send(bob.id, "hi bob")
        alice.chat.send(bob.id, "are you there?")
        assertEquals(listOf("hi bob", "are you there?"), alice.chat.messages(bob.id).map { it.text })
        assertTrue(alice.chat.messages(bob.id).all { it.mine && it.read })

        bob.link.sync()
        assertEquals(listOf("hi bob", "are you there?"), bob.chat.messages(alice.id).map { it.text })
        assertEquals(2, bob.chat.unread(alice.id))
        // Delivered twice (e.g. two relays): counted once.
        bob.link.sync()
        assertEquals(2, bob.chat.messages(alice.id).size)
        bob.chat.markRead(alice.id)
        assertEquals(0, bob.chat.unread(alice.id))

        bob.chat.send(alice.id, "yes")
        alice.link.sync()
        assertEquals("yes", alice.chat.last(bob.id)!!.text)
        assertFalse(alice.chat.last(bob.id)!!.mine)
        // The relay only ever saw ciphertext.
        assertTrue(net.queues.values.flatMap { it.messages }.none { String(it.second).contains("hi bob") })
        // Carol is nobody's contact here and got nothing.
        assertTrue(carol.chat.contactIds().isEmpty())
        // An empty message is refused before anything is sent.
        assertThrows(IllegalArgumentException::class.java) { runBlocking { alice.chat.send(bob.id, "  ") } }
    }

    /** Real time against a real relay (RELAY_LIVE): a chat and a group post reach the other phone's watch within seconds. */
    @Test fun watchPushesInRealTime(): Unit = runBlocking {
        val url = System.getenv("RELAY_LIVE")
        assumeTrue("set RELAY_LIVE to run against a real relay", !url.isNullOrBlank())
        val net = RelayClient.OkHttp()
        val alice = Phone("alice", net, url)
        val bob = Phone("bob", net, url)
        alice.connect(bob)
        bob.link.sync()
        val group = alice.groups.create("live-watch", "", open = false)
        bob.groups.follow(alice.groups.address(group))

        val changes = java.util.concurrent.LinkedBlockingQueue<String>()
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO)
        val watch = RelayWatch(bob.link, bob.groups, scope).also { it.onChange = { key -> changes.put(key) } }
        try {
            watch.start()
            Thread.sleep(1500) // connect and subscribe
            alice.chat.send(bob.id, "ping over the watch")
            assertEquals("dm:" + alice.id, changes.poll(10, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals("ping over the watch", bob.chat.last(alice.id)!!.text)

            alice.groups.post(group.slotId, "a post")
            assertEquals("group:" + group.slotId, changes.poll(10, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals("a post", bob.groups.posts(group.slotId).last().text)
        } finally {
            watch.stop()
            alice.groups.leave(group.slotId)
        }
    }

    /**
     * The relay's own welcome bot (RELAY_LIVE, relay run with -bot welcome):
     * a phone finds it in /v1/info, reads its default group, gets an answer
     * to /help, and adds the bot from its profile address.
     */
    @Test fun relayWelcomeBotAnswersAPhone(): Unit = runBlocking {
        val url = System.getenv("RELAY_LIVE")
        assumeTrue("set RELAY_LIVE to run against a real relay", !url.isNullOrBlank())
        val net = RelayClient.OkHttp()
        val info = RelayClient(net).info(url)
        val bots = info["bots"] as? kotlinx.serialization.json.JsonArray
        assumeTrue("the relay runs no bot (-bot welcome)", !bots.isNullOrEmpty())
        val slotId = ((info["defaultGroup"] as JsonObject)["slotId"] as kotlinx.serialization.json.JsonPrimitive).content
        val ann = Phone("ann", net, url)

        val group = ann.groups.follow(PublicDoc.Address(PublicDoc.GROUP_ADDRESS, url, slotId))
        assertEquals("default", group.name)
        ann.groups.refresh(slotId)
        val intro = ann.groups.posts(slotId).first()
        assertTrue("the bot's posts are marked", intro.authorBot)
        assertEquals(group.ownerId, intro.fromId)

        ann.groups.post(slotId, "/help")
        var answer: com.wing.mobileagent.data.GroupPostEntity? = null
        for (i in 0 until 50) {
            ann.groups.refresh(slotId)
            val posts = ann.groups.posts(slotId)
            val mine = posts.lastOrNull { it.fromId == ann.id && it.text == "/help" }
            answer = posts.firstOrNull { it.authorBot && mine != null && it.replyTo == mine.msgId && it.text.contains("/rules") }
            if (answer != null) break
            Thread.sleep(200)
        }
        assertNotNull("the bot answered /help", answer)

        val address = PublicDoc.parseAddress(CanonicalJson.encode((bots!![0] as JsonObject)["address"]!!))!!
        ann.profile.follow(address)
        val bot = ann.contacts.get(group.ownerId)!!
        assertTrue(ContactStore.isBot(bot.cardJson))
    }
}
