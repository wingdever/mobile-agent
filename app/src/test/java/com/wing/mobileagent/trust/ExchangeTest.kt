package com.wing.mobileagent.trust

import com.wing.mobileagent.data.AttestationDao
import com.wing.mobileagent.data.AttestationEntity
import com.wing.mobileagent.data.ContactDao
import com.wing.mobileagent.data.ContactEntity
import com.wing.mobileagent.remote.fingerprintOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class ExchangeTest {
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

    /** One user's phone: identity key, contacts, statements. */
    private class Phone(val nickname: String) {
        val key: BigInteger = IdentityKeys.newScalar()
        val id: String = fingerprintOf(IdentityKeys.publicSpki(key))
        val card: JsonObject = run {
            val enc = IdentityKeys.publicSpki(IdentityKeys.scalar(IdentityKeys.bytes(key), IdentityKeys.infoEnc(1)))
            Signed.sign(Signed.card(IdentityKeys.publicSpki(key), nickname, enc, 1, Signed.now(1000))) { IdentityKeys.sign(key, it) }
        }
        val statements = Statements()
        val contacts = ContactStore(Contacts(), { id })
        val trust = TrustStore(statements, { id }, { obj -> Signed.sign(obj) { IdentityKeys.sign(key, it) } })
        val exchange = Exchange(contacts, trust)
    }

    @Test fun trustFlowsThroughABundle() = runBlocking {
        val me = Phone("me")
        val alice = Phone("alice")
        val bob = Phone("bob")
        val carol = Phone("carol")

        // Alice trusts Bob fully and shares it; her distrust of Carol stays private.
        alice.trust.sign("rely", bob.id, 2)
        alice.trust.sign("verify", bob.id, 1)
        alice.trust.sign("rely", carol.id, -1)
        assertEquals(2, alice.trust.setShare(bob.id, "contacts"))
        assertEquals("contacts", alice.trust.shareFor(bob.id))
        assertEquals("self", alice.trust.shareFor(carol.id))
        // A later change keeps the share setting.
        alice.trust.sign("rely", bob.id, 1)
        alice.trust.sign("rely", bob.id, 2)
        val (text, count) = alice.exchange.bundle(alice.card)
        assertEquals(2, count)
        assertTrue(Bundle.isBundle(text))
        assertFalse(Bundle.isBundle(CanonicalJson.encode(alice.card)))

        // I trust Alice; before her bundle, Bob is unknown to me.
        me.contacts.add(CanonicalJson.encode(alice.card), "inperson")
        me.trust.sign("rely", alice.id, 2)
        assertEquals("unknown", me.trust.explain(bob.id)!!.tier)

        val imported = me.exchange.import(text)
        assertEquals("same", imported.added.result)
        assertEquals("inperson", imported.added.contact.verified)
        assertEquals(2, imported.kept)
        assertEquals(0, imported.skipped)
        val bobTrust = me.trust.explain(bob.id)!!
        assertEquals(0.8, bobTrust.value, 1e-9)
        assertEquals(listOf(alice.id, bob.id), bobTrust.path.map { it.id })
        assertEquals(listOf(alice.id), bobTrust.vouchedBy)
        assertEquals("unknown", me.trust.explain(carol.id)!!.tier)
        // Importing again keeps nothing new.
        assertEquals(0, me.exchange.import(text).kept)

        // Forgetting Alice forgets what she said, not what I said about her.
        me.trust.forgetFrom(alice.id)
        assertEquals("unknown", me.trust.explain(bob.id)!!.tier)
        assertEquals("full", me.trust.explain(alice.id)!!.tier)
    }

    @Test fun bundlesOnlyCarryTheSendersOwnSignedWord() = runBlocking {
        val me = Phone("me")
        val alice = Phone("alice")
        val bob = Phone("bob")
        val mallory = Phone("mallory")
        val good = Signed.sign(Signed.attestation("rely", alice.id, bob.id, 2, "*", Signed.now(2000))) { IdentityKeys.sign(alice.key, it) }
        val forged = JsonObject(good + ("level" to JsonPrimitive(-1)))
        val malloryWords = Signed.sign(Signed.attestation("rely", mallory.id, bob.id, -1, "*", Signed.now(2000))) { IdentityKeys.sign(mallory.key, it) }
        val inAlicesName = Signed.sign(Signed.attestation("rely", alice.id, mallory.id, 2, "*", Signed.now(2000))) { IdentityKeys.sign(mallory.key, it) }

        val imported = me.exchange.import(Bundle.build(alice.card, listOf(good, forged, malloryWords, inAlicesName)))
        assertEquals("new", imported.added.result)
        assertEquals("none", imported.added.contact.verified)
        assertEquals(1, imported.kept)
        assertEquals(3, imported.skipped)

        // Not a bundle, my own bundle, a tampered card.
        assertThrows(IllegalArgumentException::class.java) { runBlocking { me.exchange.import("{}") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { me.exchange.import(Bundle.build(me.card, emptyList())) } }
        val tampered = JsonObject(alice.card + ("nickname" to JsonPrimitive("bob")))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { me.exchange.import(Bundle.build(tampered, listOf(good))) } }
        Unit
    }
}
