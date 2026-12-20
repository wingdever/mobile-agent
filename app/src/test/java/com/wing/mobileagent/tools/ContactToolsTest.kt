package com.wing.mobileagent.tools

import com.wing.mobileagent.data.AttestationDao
import com.wing.mobileagent.data.AttestationEntity
import com.wing.mobileagent.data.ContactDao
import com.wing.mobileagent.data.ContactEntity
import com.wing.mobileagent.model.ToolCall
import com.wing.mobileagent.policy.ApprovalBus
import com.wing.mobileagent.policy.PermissionGate
import com.wing.mobileagent.remote.fingerprintOf
import com.wing.mobileagent.trust.CanonicalJson
import com.wing.mobileagent.trust.ContactStore
import com.wing.mobileagent.trust.IdentityKeys
import com.wing.mobileagent.trust.Signed
import com.wing.mobileagent.trust.TrustStore
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.math.BigInteger

class ContactToolsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun card(d: BigInteger, nickname: String): String {
        val enc = IdentityKeys.publicSpki(IdentityKeys.scalar(IdentityKeys.bytes(d), IdentityKeys.infoEnc(1)))
        return CanonicalJson.encode(Signed.sign(Signed.card(IdentityKeys.publicSpki(d), nickname, enc, 1, Signed.now(1000))) { IdentityKeys.sign(d, it) })
    }

    @Test fun agentsReadContactsAndTrustButNotNotes() = runBlocking {
        val contactRows = linkedMapOf<String, ContactEntity>()
        val statementRows = HashMap<List<String>, AttestationEntity>()
        val contactDao = object : ContactDao {
            override suspend fun listContacts() = contactRows.values.toList()
            override suspend fun getContact(id: String) = contactRows[id]
            override suspend fun putContact(contact: ContactEntity) { contactRows[contact.id] = contact }
            override suspend fun deleteContact(id: String) { contactRows.remove(id) }
        }
        val statementDao = object : AttestationDao {
            override suspend fun listAttestations() = statementRows.values.toList()
            override suspend fun getAttestation(type: String, fromId: String, toId: String, scope: String) = statementRows[listOf(type, fromId, toId, scope)]
            override suspend fun putAttestation(attestation: AttestationEntity) {
                statementRows[listOf(attestation.type, attestation.fromId, attestation.toId, attestation.scope)] = attestation
            }
            override suspend fun deleteFrom(fromId: String) { statementRows.values.removeAll { it.fromId == fromId } }
        }
        val me = IdentityKeys.newScalar()
        val meId = fingerprintOf(IdentityKeys.publicSpki(me))
        val contacts = ContactStore(contactDao, { meId })
        val trust = TrustStore(statementDao, { meId }, { obj -> Signed.sign(obj) { IdentityKeys.sign(me, it) } })
        val tools = ContactTools(contacts, trust, PermissionGate(File(tmp.root, "p.json"), ApprovalBus()))
        suspend fun run(name: String, args: String = "{}") = tools.execute(ToolCall("c", name, args)) {}

        assertEquals("No contacts yet", run("contact_list"))

        val alice = IdentityKeys.newScalar()
        val aliceId = contacts.add(card(alice, "alice"), "inperson").contact.id
        contacts.setPetname(aliceId, "Ali")
        trust.sign("rely", aliceId, 2, note = "my private reason")
        val bob1 = contacts.add(card(IdentityKeys.newScalar(), "bob"), "none").contact.id
        contacts.add(card(IdentityKeys.newScalar(), "bob"), "none")

        val list = Json.parseToJsonElement(run("contact_list")).jsonArray
        assertEquals(3, list.size)
        val ali = list.first { (it.jsonObject["id"] as JsonPrimitive).content == aliceId }.jsonObject
        assertEquals("Ali", (ali["name"] as JsonPrimitive).content)
        assertEquals("full", (ali["trust"] as JsonPrimitive).content)

        // By petname or nickname; the private note never leaves.
        val explained = run("contact_trust", """{"id":"ali"}""")
        val e = Json.parseToJsonElement(explained).jsonObject
        assertEquals(aliceId, (e["id"] as JsonPrimitive).content)
        assertEquals("full", (e["direct"] as JsonPrimitive).content)
        assertFalse(explained.contains("my private reason"))
        assertEquals("unknown", (Json.parseToJsonElement(run("contact_trust", """{"id":"$bob1"}""")).jsonObject["tier"] as JsonPrimitive).content)
        assertTrue(run("contact_trust", """{"id":"bob"}""").contains("2 contacts have that name"))
        assertTrue(run("contact_trust", """{"id":"carol"}""").contains("No contact by that name"))
        // Nothing here writes: the tools offered are read-only.
        assertTrue(run("contact_rely", """{"id":"$bob1"}""").startsWith("unknown tool"))
        assertEquals(1, statementRows.size)
        assertTrue(e["path"] is JsonArray && (e["path"] as JsonArray).isEmpty())
        assertTrue(e["note"] is JsonPrimitive && !(e["note"] as JsonPrimitive).content.contains("private"))
        Unit
    }
}
