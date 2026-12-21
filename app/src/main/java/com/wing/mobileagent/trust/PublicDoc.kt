package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * Public documents on the relay (ledger/plans/relay.md §6.1–6.2): signed,
 * not encrypted, read by anyone. A public profile and a group document sit
 * in public slots; posts sit in a group's queue.
 *
 * Every document carries its author's card in `payload.card`, so a reader
 * who has never met them can check the signature.
 */
object PublicDoc {
    const val MAX = 256 * 1024
    const val MAX_POST_TEXT = 4000

    /** Where a public slot is: shared as text, a link or a QR code. */
    data class Address(val type: String, val relay: String, val slotId: String) {
        fun text(): String = CanonicalJson.encode(buildJsonObject {
            put("v", 1)
            put("type", type)
            put("relay", relay)
            put("slotId", slotId)
        })
    }

    const val PROFILE_ADDRESS = "public-address"
    const val GROUP_ADDRESS = "group-address"

    /** The address in [text], or null when it is not one. */
    fun parseAddress(text: String): Address? {
        val o = runCatching { Json.parseToJsonElement(text.trim()).jsonObject }.getOrNull() ?: return null
        val type = str(o, "type")?.takeIf { it == PROFILE_ADDRESS || it == GROUP_ADDRESS } ?: return null
        if ((o["v"] as? JsonPrimitive)?.content != "1") return null
        val relay = str(o, "relay")?.let { runCatching { RelayClient.base(it) }.getOrNull() } ?: return null
        val slotId = str(o, "slotId")?.takeIf { ID.matches(it) } ?: return null
        return Address(type, relay, slotId)
    }

    /** A document to sign: [type], from the card's owner, with the card inside [payload]. */
    fun unsigned(card: JsonObject, type: String, seq: Long?, at: String, payload: JsonObject, extra: Map<String, String> = emptyMap()): JsonObject =
        buildJsonObject {
            put("v", 1)
            put("type", type)
            put("from", str(card, "id"))
            if (seq != null) put("seq", seq)
            extra.forEach { (k, v) -> put(k, v) }
            put("at", at)
            put("payload", JsonObject(payload + ("card" to card)))
        }

    /** A checked document: its author's card, and the document. */
    data class Checked(val card: JsonObject, val doc: JsonObject) {
        val from: String get() = str(card, "id")!!
        val payload: JsonObject get() = doc["payload"] as JsonObject
        val seq: Long get() = (doc["seq"] as? JsonPrimitive)?.longOrNull ?: 0
    }

    /**
     * Parses and checks a document of [type]: its card is a valid card, the
     * card is `from`, and the card's key signed it. [knownKey] checks a post
     * that came without a card.
     */
    fun check(bytes: ByteArray, type: String, knownKey: (String) -> String? = { null }): Checked {
        if (bytes.size > MAX) throw IllegalArgumentException(tr("内容太大", "Too large"))
        val doc = runCatching { Json.parseToJsonElement(String(bytes)).jsonObject }.getOrNull()
            ?: throw IllegalArgumentException("not JSON")
        if ((doc["v"] as? JsonPrimitive)?.content != "1" || str(doc, "type") != type) throw IllegalArgumentException("not a v1 $type")
        val from = str(doc, "from") ?: throw IllegalArgumentException("no from")
        val payload = doc["payload"] as? JsonObject ?: throw IllegalArgumentException("no payload")
        val card = (payload["card"] as? JsonObject)?.let { ContactStore.parseCard(it.toString()) }
        val key = if (card != null) {
            if (str(card, "id") != from) throw IllegalArgumentException("the card is not from")
            str(card, "key")!!
        } else {
            knownKey(from) ?: throw IllegalArgumentException("no card for $from")
        }
        if (!Signed.verify(doc, Signed.decode(key))) throw IllegalArgumentException(tr("签名不对", "The signature is wrong"))
        val shown = card ?: buildJsonObject { put("id", from); put("key", key); put("nickname", from.take(16)) }
        return Checked(shown, doc)
    }

    fun str(o: JsonObject, k: String) = (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content

    val ID = Regex("[A-Za-z0-9_-]{22,64}")
}
