package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.ContactDao
import com.wing.mobileagent.data.ContactEntity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonObject

/**
 * Contacts (ledger/plans/user-identity-trust.md §4): people whose signed card
 * this phone has. A card is taken only when its key is its id and its
 * signature holds; the same id later keeps the newest card, the petname and
 * the strongest verification seen.
 */
class ContactStore(
    private val dao: ContactDao,
    private val selfId: () -> String?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** What [add] did: new, updated (a newer card), same (nothing newer). */
    data class Added(val contact: ContactEntity, val result: String)

    suspend fun list(): List<ContactEntity> = dao.listContacts()

    suspend fun get(id: String): ContactEntity? = dao.getContact(id)

    /** Takes a card's text (from a QR code or pasted) as a contact, verified as [verified]. */
    suspend fun add(cardText: String, verified: String): Added {
        val level = checkLevel(verified)
        val card = parseCard(cardText)
        val id = str(card, "id")!!
        if (id == selfId()) throw IllegalArgumentException(tr("这是你自己的名片", "This is your own card"))
        val at = str(card, "at")!!
        val now = clock()
        val old = dao.getContact(id)
        val newer = old == null || at > old.cardAt
        val contact = ContactEntity(
            id = id,
            key = str(card, "key")!!,
            nickname = if (newer) str(card, "nickname")!! else old!!.nickname,
            petname = old?.petname,
            verified = if (old == null) level else stronger(old.verified, level),
            cardJson = if (newer) CanonicalJson.encode(card) else old!!.cardJson,
            cardAt = if (newer) at else old!!.cardAt,
            addedAt = old?.addedAt ?: now,
            updatedAt = now,
        )
        dao.putContact(contact)
        return Added(contact, if (old == null) "new" else if (newer) "updated" else "same")
    }

    /** The name I give them; blank clears it. */
    suspend fun setPetname(id: String, petname: String): ContactEntity {
        val old = need(id)
        val name = petname.trim()
        if (name.length > 40 || !plainText(name)) {
            throw IllegalArgumentException(tr("备注名为 1–40 个字符", "A petname is 1–40 characters"))
        }
        return old.copy(petname = name.ifEmpty { null }, updatedAt = clock()).also { dao.putContact(it) }
    }

    /** Sets how the key was confirmed to be theirs (also lowers it). */
    suspend fun setVerified(id: String, verified: String): ContactEntity =
        need(id).copy(verified = checkLevel(verified), updatedAt = clock()).also { dao.putContact(it) }

    suspend fun remove(id: String) = dao.deleteContact(id)

    /**
     * Takes the card from a checked GitHub proof (looked up by username) as a
     * contact, and records the proof. Verification is not raised: an account
     * proof is a clue, shown on its own (§5.4).
     */
    suspend fun addProven(found: GithubProof.Found): Added {
        val added = add(CanonicalJson.encode(found.card), "none")
        val contact = added.contact.copy(
            proofAccount = found.account, proofAccountId = found.accountId, proofUrl = found.url,
            proofState = "ok", proofCheckedAt = clock(),
        )
        dao.putContact(contact)
        return added.copy(contact = contact)
    }

    /**
     * Records a re-check of contact [id]'s proof: [found] is the account's
     * newest proof, or null when there is none any more. A proof for another
     * id never replaces the contact's key: it is flagged for the user (§5.3).
     */
    suspend fun proofChecked(id: String, found: GithubProof.Found?): ContactEntity {
        val old = need(id)
        val now = clock()
        val updated = when {
            found == null -> old.copy(proofState = "gone", proofCheckedAt = now)
            found.id != id -> old.copy(proofState = "changed", proofCheckedAt = now)
            else -> {
                add(CanonicalJson.encode(found.card), "none") // keeps the newer card
                need(id).copy(proofAccount = found.account, proofUrl = found.url, proofState = "ok", proofCheckedAt = now)
            }
        }
        dao.putContact(updated)
        return updated
    }

    private suspend fun need(id: String) =
        dao.getContact(id) ?: throw IllegalArgumentException(tr("没有这个联系人", "No such contact"))

    companion object {
        /** Weakest first. */
        val LEVELS = listOf("none", "fingerprint", "inperson")

        private const val MAX_CARD = 8 * 1024
        private val AT = Regex("""\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z""")

        /**
         * No control or bidi-override characters: a name must read as what it
         * is, not reorder the text around it to look like someone else's.
         */
        fun plainText(s: String): Boolean = s.none {
            it.isISOControl() || it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' || it == '\u200E' || it == '\u200F' || it == '\u061C'
        }

        fun stronger(a: String, b: String): String = if (LEVELS.indexOf(b) > LEVELS.indexOf(a)) b else a

        private fun checkLevel(level: String): String {
            if (level !in LEVELS) throw IllegalArgumentException("unknown verification: $level")
            return level
        }

        /** Whether [card] says it is a bot (§6.4 of the relay plan); the bot says so itself. */
        fun isBot(card: JsonObject): Boolean = (card["bot"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true

        /** [cardJson]'s bot flag; false when it does not parse. */
        fun isBot(cardJson: String): Boolean = runCatching { isBot(Json.parseToJsonElement(cardJson).jsonObject) }.getOrDefault(false)

        /** The card in [text], checked; throws with a reason the user can read. */
        fun parseCard(text: String): JsonObject {
            val trimmed = text.trim()
            if (trimmed.length > MAX_CARD) throw IllegalArgumentException(tr("名片太大", "The card is too large"))
            val card = runCatching { Json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
                ?: throw IllegalArgumentException(tr("这不是名片", "This is not a card"))
            Signed.checkCard(card)?.let {
                val reason = if (it == "bad signature" || it == "the key is not this id") {
                    tr("名片的签名不对，可能被改过", "The card's signature is wrong; it may have been changed")
                } else {
                    tr("这不是名片", "This is not a card") + " ($it)"
                }
                throw IllegalArgumentException(reason)
            }
            val nickname = str(card, "nickname")!!
            if (nickname.length > 40 || !plainText(nickname)) {
                throw IllegalArgumentException(tr("名片的昵称含不允许的字符", "The card's nickname has characters that are not allowed"))
            }
            if (str(card, "at")?.matches(AT) != true) throw IllegalArgumentException(tr("这不是名片", "This is not a card") + " (at)")
            // A bot's card (ledger/plans/relay.md §6.4): "bot" is a boolean, "about" a short plain text.
            card["bot"]?.let { if (it !is JsonPrimitive || it.isString || it.booleanOrNull == null) throw IllegalArgumentException(tr("这不是名片", "This is not a card") + " (bot)") }
            card["about"]?.let {
                val about = (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
                if (about == null || about.length > 200 || !plainText(about)) throw IllegalArgumentException(tr("这不是名片", "This is not a card") + " (about)")
            }
            return card
        }

        private fun str(obj: JsonObject, key: String) = (obj[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}
