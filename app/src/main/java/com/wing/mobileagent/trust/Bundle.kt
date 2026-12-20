package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * A statement bundle (ledger/plans/user-identity-trust.md §8): my card and
 * the statements I chose to share, passed as text through any channel.
 *
 *     {"v":1, "type":"bundle", "card":{…}, "statements":[{…}, …]}
 *
 * The bundle itself is not signed; the card and every statement are. Only
 * statements made by the card's owner are taken; anything else is skipped.
 */
object Bundle {
    private const val MAX = 256 * 1024
    private const val MAX_STATEMENTS = 1000

    fun build(card: JsonObject, statements: List<JsonObject>): String =
        CanonicalJson.encode(buildJsonObject {
            put("v", 1)
            put("type", "bundle")
            put("card", card)
            put("statements", JsonArray(statements))
        })

    /** Whether [text] looks like a bundle (rather than a card). */
    fun isBundle(text: String): Boolean {
        val obj = runCatching { Json.parseToJsonElement(text.trim()).jsonObject }.getOrNull() ?: return false
        return (obj["type"] as? JsonPrimitive)?.content == "bundle"
    }

    /** The checked card and the statements that claim to be its owner's (each still to be checked). */
    fun parse(text: String): Pair<JsonObject, List<JsonObject>> {
        val trimmed = text.trim()
        if (trimmed.length > MAX) throw IllegalArgumentException(tr("声明包太大", "The bundle is too large"))
        val obj = runCatching { Json.parseToJsonElement(trimmed).jsonObject }.getOrNull()
            ?: throw IllegalArgumentException(tr("这不是声明包", "This is not a statement bundle"))
        if ((obj["v"] as? JsonPrimitive)?.content != "1" || (obj["type"] as? JsonPrimitive)?.content != "bundle") {
            throw IllegalArgumentException(tr("这不是声明包", "This is not a statement bundle"))
        }
        val cardObj = obj["card"] as? JsonObject ?: throw IllegalArgumentException(tr("声明包里没有名片", "The bundle has no card"))
        val card = ContactStore.parseCard(cardObj.toString())
        val statements = (obj["statements"] as? JsonArray).orEmpty().take(MAX_STATEMENTS).mapNotNull { it as? JsonObject }
        return card to statements
    }
}

/** Builds my bundle and takes in others' (§8). */
class Exchange(private val contacts: ContactStore, private val trust: TrustStore) {
    /** What an import did: the sender as a contact, and how many statements were kept or skipped. */
    data class Imported(val added: ContactStore.Added, val kept: Int, val skipped: Int)

    /** My bundle text and how many statements are in it. */
    suspend fun bundle(card: JsonObject): Pair<String, Int> {
        val statements = trust.shared()
        return Bundle.build(card, statements) to statements.size
    }

    /**
     * Takes a bundle: its card as a contact (not verified, like any card that
     * was sent), then each statement the card's owner signed and that is newer
     * than what is here.
     */
    suspend fun import(text: String): Imported {
        val (card, statements) = Bundle.parse(text)
        val added = contacts.add(CanonicalJson.encode(card), "none")
        val from = (card["id"] as JsonPrimitive).content
        val key = Signed.decode((card["key"] as JsonPrimitive).content)
        var kept = 0
        var skipped = 0
        for (s in statements) {
            val ok = (s["from"] as? JsonPrimitive)?.content == from &&
                runCatching { trust.accept(s, key, via = from) }.getOrDefault(false)
            if (ok) kept++ else skipped++
        }
        return Imported(added, kept, skipped)
    }
}
