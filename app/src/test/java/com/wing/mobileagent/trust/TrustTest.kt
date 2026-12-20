package com.wing.mobileagent.trust

import com.wing.mobileagent.data.AttestationDao
import com.wing.mobileagent.data.AttestationEntity
import com.wing.mobileagent.remote.fingerprintOf
import com.wing.mobileagent.trust.TrustGraph.Edge
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class TrustTest {
    private fun rely(from: String, to: String, level: Int) = Edge(from, to, level)

    // The example in ledger/plans/user-identity-trust.md §7.
    private val example = listOf(
        rely("me", "A", 2), rely("me", "B", 1),
        rely("A", "C", 2), rely("B", "C", 2), rely("C", "D", 1),
        rely("S1", "S2", 2), rely("S2", "S1", 2), rely("S1", "D", 2),
    )

    @Test fun planExampleAddsUp() {
        val c = TrustGraph.explain("me", example, emptyList(), "C")
        assertEquals(0.8, c.value, 1e-9)
        assertEquals("high", c.tier)
        assertEquals(listOf("A", "C"), c.path.map { it.id })

        val d = TrustGraph.explain("me", example, emptyList(), "D")
        assertEquals(0.32, d.value, 1e-9)
        assertEquals("some", d.tier)
        assertEquals(listOf("A", "C", "D"), d.path.map { it.id })

        // Sybils vouching for each other get nowhere.
        assertEquals("unknown", TrustGraph.explain("me", example, emptyList(), "S1").tier)
        assertEquals("unknown", TrustGraph.explain("me", example, emptyList(), "S2").tier)
    }

    @Test fun myOwnWordIsFinal() {
        val graph = example + rely("me", "C", -1)
        val c = TrustGraph.explain("me", graph, emptyList(), "C")
        assertEquals(-1, c.direct)
        assertEquals("distrust", c.tier)
        // And nobody passes through someone I distrust.
        assertEquals("unknown", TrustGraph.explain("me", graph, emptyList(), "D").tier)

        // A direct limited stays limited, even with a stronger path around it.
        val limited = TrustGraph.explain("me", example + rely("me", "C", 1), emptyList(), "C")
        assertEquals("limited", limited.tier)
        assertTrue(limited.path.isEmpty())
        // Withdrawn (0) is no statement at all: derived again.
        assertEquals("high", TrustGraph.explain("me", example + rely("me", "C", 0), emptyList(), "C").tier)
    }

    @Test fun pathsStopAtThreeHopsAndAtWeakLinks() {
        val chain = listOf(rely("me", "A", 2), rely("A", "B", 2), rely("B", "C", 2), rely("C", "D", 2))
        assertEquals(0.64, TrustGraph.explain("me", chain, emptyList(), "C").value, 1e-9)
        assertEquals("unknown", TrustGraph.explain("me", chain, emptyList(), "D").tier)
        // B is only worth 0.5 × 0.5 × 0.8 = 0.2 to me, so B's word does not carry.
        val weak = listOf(rely("me", "A", 1), rely("A", "B", 1), rely("B", "C", 2))
        assertEquals(0.2, TrustGraph.explain("me", weak, emptyList(), "B").value, 1e-9)
        assertEquals("unknown", TrustGraph.explain("me", weak, emptyList(), "C").tier)
    }

    @Test fun distrustAndVouchingFromPeopleITrust() {
        val graph = example + rely("A", "D", -1) + rely("S1", "C", -1)
        val verify = listOf(Edge("A", "X", 1), Edge("S1", "X", 1), Edge("B", "X", 0))
        val d = TrustGraph.explain("me", graph, verify, "D")
        assertEquals(listOf("A"), d.distrustedBy)
        // S1 is nobody to me: their distrust is not reported.
        assertTrue(TrustGraph.explain("me", graph, verify, "C").distrustedBy.isEmpty())
        assertEquals(listOf("A"), TrustGraph.explain("me", graph, verify, "X").vouchedBy)
    }

    private class FakeDao : AttestationDao {
        val rows = HashMap<List<String>, AttestationEntity>()
        override suspend fun listAttestations() = rows.values.toList()
        override suspend fun getAttestation(type: String, fromId: String, toId: String, scope: String) = rows[listOf(type, fromId, toId, scope)]
        override suspend fun putAttestation(attestation: AttestationEntity) {
            rows[listOf(attestation.type, attestation.fromId, attestation.toId, attestation.scope)] = attestation
        }
        override suspend fun deleteFrom(fromId: String) { rows.values.removeAll { it.fromId == fromId } }
    }

    @Test fun storeSignsKeepsNewestAndChecksOthers(): Unit = runBlocking {
        val me = IdentityKeys.newScalar()
        val meId = fingerprintOf(IdentityKeys.publicSpki(me))
        val alice = IdentityKeys.newScalar()
        val aliceSpki = IdentityKeys.publicSpki(alice)
        val aliceId = fingerprintOf(aliceSpki)
        val bobId = fingerprintOf(IdentityKeys.publicSpki(IdentityKeys.newScalar()))
        val dao = FakeDao()
        var now = 1_000L
        val store = TrustStore(dao, { meId }, { obj -> Signed.sign(obj) { IdentityKeys.sign(me, it) } }, { now })

        val first = store.sign("rely", aliceId, 2, note = "college friend")
        assertNull(Signed.checkAttestation(JsonParse(first.json), IdentityKeys.publicSpki(me)))
        // Same millisecond: still strictly newer, and the note stays.
        val second = store.sign("rely", aliceId, 1)
        assertTrue(second.at > first.at)
        assertEquals("college friend", second.note)
        assertEquals("limited", store.explain(aliceId)!!.tier)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.sign("rely", meId, 2) } }

        // Alice's statement about Bob, checked against Alice's key.
        now = 5_000L
        val aliceSays = Signed.sign(Signed.attestation("rely", aliceId, bobId, 2, "*", Signed.now(4_000))) { IdentityKeys.sign(alice, it) }
        assertTrue(store.accept(aliceSays, aliceSpki, via = aliceId))
        assertEquals(0.4, store.explain(bobId)!!.value, 1e-9) // 0.5 × 1.0 × 0.8
        // An older one does not replace it; a forged one is refused.
        val older = Signed.sign(Signed.attestation("rely", aliceId, bobId, -1, "*", Signed.now(3_000))) { IdentityKeys.sign(alice, it) }
        assertFalse(store.accept(older, aliceSpki, via = aliceId))
        val forged = JsonObject(aliceSays + ("level" to JsonPrimitive(-1)))
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.accept(forged, aliceSpki, null) } }
        val notHers = Signed.sign(Signed.attestation("rely", aliceId, bobId, 2, "*", Signed.now(6_000))) { IdentityKeys.sign(me, it) }
        assertThrows(IllegalArgumentException::class.java) { runBlocking { store.accept(notHers, aliceSpki, null) } }
    }

    private fun JsonParse(text: String) = kotlinx.serialization.json.Json.parseToJsonElement(text) as JsonObject
}
