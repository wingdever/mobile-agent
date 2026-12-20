package com.wing.mobileagent.trust

import com.wing.mobileagent.data.ContactDao
import com.wing.mobileagent.data.ContactEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger

class ContactStoreTest {
    private class FakeDao : ContactDao {
        val rows = linkedMapOf<String, ContactEntity>()
        override suspend fun listContacts() = rows.values.sortedBy { (it.petname ?: it.nickname).lowercase() }
        override suspend fun getContact(id: String) = rows[id]
        override suspend fun putContact(contact: ContactEntity) { rows[contact.id] = contact }
        override suspend fun deleteContact(id: String) { rows.remove(id) }
    }

    private fun cardText(d: BigInteger, nickname: String, clock: Long): String {
        val spki = IdentityKeys.publicSpki(d)
        val enc = IdentityKeys.publicSpki(IdentityKeys.scalar(IdentityKeys.bytes(d), IdentityKeys.infoEnc(1)))
        return CanonicalJson.encode(Signed.sign(Signed.card(spki, nickname, enc, 1, Signed.now(clock))) { IdentityKeys.sign(d, it) })
    }

    private fun idOf(d: BigInteger) = com.wing.mobileagent.remote.fingerprintOf(IdentityKeys.publicSpki(d))

    @Test fun addsKeepsNewestCardAndStrongestVerification() = runBlocking {
        val dao = FakeDao()
        val store = ContactStore(dao, { null }, { 5L })
        val alice = IdentityKeys.newScalar()

        val first = store.add(cardText(alice, "alice", 1000), "none")
        assertEquals("new", first.result)
        assertEquals(idOf(alice), first.contact.id)
        assertEquals("none", first.contact.verified)

        store.setPetname(idOf(alice), "  Al  ")
        // A newer card renames; petname stays, verification rises.
        val second = store.add(cardText(alice, "alice2", 2000), "inperson")
        assertEquals("updated", second.result)
        assertEquals("alice2", second.contact.nickname)
        assertEquals("Al", second.contact.petname)
        assertEquals("inperson", second.contact.verified)

        // An older card changes nothing but cannot lower verification either.
        val third = store.add(cardText(alice, "old name", 1500), "none")
        assertEquals("same", third.result)
        assertEquals("alice2", third.contact.nickname)
        assertEquals("inperson", third.contact.verified)

        assertEquals("none", store.setVerified(idOf(alice), "none").verified)
        assertNull(store.setPetname(idOf(alice), "").petname)
        store.remove(idOf(alice))
        assertTrue(store.list().isEmpty())
    }

    @Test fun refusesBadCards() = runBlocking {
        val me = IdentityKeys.newScalar()
        val store = ContactStore(FakeDao(), { idOf(me) })
        val bob = IdentityKeys.newScalar()
        val good = cardText(bob, "bob", 1000)

        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.add(cardText(me, "me", 1000), "inperson") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.add("not json", "none") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.add(good.replace("\"bob\"", "\"mallory\""), "none") } }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.add(good, "trusted") } }
        // A signed card is still refused when its nickname could disguise itself.
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.add(cardText(bob, "bob\u202Eecila", 1000), "none") } }
        assertEquals("new", store.add("\n " + good + " \n", "none").result)
    }

    @Test fun cardParsesFromCopiedText() {
        val card: JsonObject = ContactStore.parseCard(cardText(IdentityKeys.newScalar(), "王 Wing", 0))
        assertEquals("王 Wing", (card["nickname"] as JsonPrimitive).content)
        assertTrue(ContactStore.plainText("王 Wing"))
        assertTrue(!ContactStore.plainText("a\u2067b"))
    }
}
