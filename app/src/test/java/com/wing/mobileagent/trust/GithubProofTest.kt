package com.wing.mobileagent.trust

import com.wing.mobileagent.data.ContactDao
import com.wing.mobileagent.data.ContactEntity
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException
import java.math.BigInteger

class GithubProofTest {
    private val gistA = "aa11bb22cc33dd44ee55ff66aa11bb22"
    private val gistB = "bb22cc33dd44ee55ff66aa11bb22cc33"

    private fun card(d: BigInteger, nickname: String = "wing", clock: Long = 1000): JsonObject {
        val enc = IdentityKeys.publicSpki(IdentityKeys.scalar(IdentityKeys.bytes(d), IdentityKeys.infoEnc(1)))
        return Signed.sign(Signed.card(IdentityKeys.publicSpki(d), nickname, enc, 1, Signed.now(clock))) { IdentityKeys.sign(d, it) }
    }

    private fun content(d: BigInteger, accountId: Long, account: String = "wing"): String {
        val c = card(d)
        val proof = Signed.sign(Signed.proof((c["id"] as JsonPrimitive).content, "github", account, accountId, Signed.now(2000))) { IdentityKeys.sign(d, it) }
        return GithubProof.content(proof, c)
    }

    private fun gist(id: String, ownerId: Long, login: String, text: String, public: Boolean = true) = buildJsonObject {
        put("id", id)
        put("public", public)
        put("html_url", "https://gist.github.com/$login/$id")
        put("owner", buildJsonObject { put("login", login); put("id", ownerId) })
        put("files", buildJsonObject {
            put(GithubProof.FILE, buildJsonObject { put("content", text); put("truncated", false) })
        })
    }.toString()

    /** A fake GitHub: path → (status, body). */
    private class Fake(val routes: MutableMap<String, Pair<Int, String>>) : GithubProof.Http {
        override fun get(url: String) = routes[url.removePrefix("https://api.github.com")] ?: (404 to "{}")
    }

    @Test fun checksAGistAndFindsItByUsername() {
        val d = IdentityKeys.newScalar()
        val routes = mutableMapOf(
            "/users/wing" to (200 to """{"login":"Wing","id":42}"""),
            "/user/42" to (200 to """{"login":"Wing","id":42}"""),
            "/users/Wing/gists?per_page=100&page=1" to (200 to buildJsonArray {
                add(buildJsonObject { put("id", "cc"); put("files", buildJsonObject { put("notes.md", buildJsonObject {}) }) })
                add(buildJsonObject { put("id", gistA); put("files", buildJsonObject { put(GithubProof.FILE, buildJsonObject {}) }) })
            }.toString()),
            "/gists/$gistA" to (200 to gist(gistA, 42, "Wing", content(d, 42))),
        )
        val gh = GithubProof(Fake(routes))
        assertEquals("Wing" to 42L, gh.user("@wing"))
        val found = gh.find("wing")
        assertEquals("Wing", found.account)
        assertEquals(42L, found.accountId)
        assertEquals("https://gist.github.com/Wing/$gistA", found.url)
        assertEquals(found.id, (found.card["id"] as JsonPrimitive).content)
        assertEquals(found.id, gh.gist("https://gist.github.com/Wing/$gistA/").id)
        assertEquals(found.id, gh.findById(42).id)
    }

    @Test fun refusesProofsThatDoNotHold() {
        val d = IdentityKeys.newScalar()
        val routes = mutableMapOf<String, Pair<Int, String>>()
        val gh = GithubProof(Fake(routes))
        // Someone else's gist holding my proof for account 42.
        routes["/gists/$gistA"] = 200 to gist(gistA, 7, "mallory", content(d, 42))
        assertThrows(GithubProof.NoProof::class.java) { gh.gist(gistA) }
        // The proof altered after signing.
        routes["/gists/$gistA"] = 200 to gist(gistA, 42, "wing", content(d, 42).replace("\"wing\"", "\"w1ng\""))
        assertThrows(GithubProof.NoProof::class.java) { gh.gist(gistA) }
        // A proof signed by another key than the card's.
        val other = IdentityKeys.newScalar()
        val c = card(d)
        val forged = Signed.sign(Signed.proof((c["id"] as JsonPrimitive).content, "github", "wing", 42, Signed.now(0))) { IdentityKeys.sign(other, it) }
        routes["/gists/$gistA"] = 200 to gist(gistA, 42, "wing", GithubProof.content(forged, c))
        assertThrows(GithubProof.NoProof::class.java) { gh.gist(gistA) }
        // Secret gist, missing gist, a user without a proof, rate limit.
        routes["/gists/$gistA"] = 200 to gist(gistA, 42, "wing", content(d, 42), public = false)
        assertThrows(GithubProof.NoProof::class.java) { gh.gist(gistA) }
        assertThrows(GithubProof.NoProof::class.java) { gh.gist(gistB) }
        routes["/users/bob"] = 200 to """{"login":"bob","id":9}"""
        routes["/users/bob/gists?per_page=100&page=1"] = 200 to "[]"
        assertThrows(GithubProof.NoProof::class.java) { gh.find("bob") }
        routes["/users/bob"] = 403 to "{}"
        assertThrows(IOException::class.java) { gh.find("bob") }
        assertThrows(GithubProof.NoProof::class.java) { gh.user("not a name") }
    }

    @Test fun gistIdsFromLinks() {
        assertEquals(gistA, GithubProof.gistId("https://gist.github.com/wing/$gistA"))
        assertEquals(gistA, GithubProof.gistId("gist.github.com/wing/$gistA#file-x"))
        assertEquals(gistA, GithubProof.gistId(" $gistA "))
        assertNull(GithubProof.gistId("https://evil.example/wing/$gistA"))
        assertNull(GithubProof.gistId("https://gist.github.com/wing"))
    }

    @Test fun contactsKeepTheirProofAndNoticeChanges() = runBlocking {
        val rows = linkedMapOf<String, ContactEntity>()
        val dao = object : ContactDao {
            override suspend fun listContacts() = rows.values.toList()
            override suspend fun getContact(id: String) = rows[id]
            override suspend fun putContact(contact: ContactEntity) { rows[contact.id] = contact }
            override suspend fun deleteContact(id: String) { rows.remove(id) }
        }
        val store = ContactStore(dao, { null })
        val d = IdentityKeys.newScalar()
        val routes = mutableMapOf("/gists/$gistA" to (200 to gist(gistA, 42, "wing", content(d, 42))))
        val gh = GithubProof(Fake(routes))

        val added = store.addProven(gh.gist(gistA))
        assertEquals("new", added.result)
        assertEquals("none", added.contact.verified)
        assertEquals("ok", added.contact.proofState)
        assertEquals(42L, added.contact.proofAccountId)
        val id = added.contact.id

        assertEquals("gone", store.proofChecked(id, null).proofState)
        assertEquals("ok", store.proofChecked(id, gh.gist(gistA)).proofState)
        routes["/gists/$gistA"] = 200 to gist(gistA, 42, "wing", content(IdentityKeys.newScalar(), 42))
        val changed = store.proofChecked(id, gh.gist(gistA))
        assertEquals("changed", changed.proofState)
        assertEquals(id, changed.id)
        assertEquals(1, rows.size)
    }
}
