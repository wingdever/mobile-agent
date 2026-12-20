package com.wing.mobileagent.trust

import com.wing.mobileagent.remote.fingerprintOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Base64

/**
 * Signed objects of the identity (ledger/plans/user-identity-trust.md §2–3):
 * the signature covers the canonical JSON of the object without "sig", and
 * "sig" is base64 DER ECDSA-SHA256. Binary values are standard base64.
 */
object Signed {
    private val b64 = Base64.getEncoder()
    private val unb64 = Base64.getDecoder()
    private val time = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(ZoneOffset.UTC)

    fun now(clock: Long = System.currentTimeMillis()): String = time.format(Instant.ofEpochMilli(clock))

    fun encode(bytes: ByteArray): String = b64.encodeToString(bytes)
    fun decode(text: String): ByteArray = unb64.decode(text)

    /** The bytes a signature over [obj] covers. */
    fun payload(obj: JsonObject): ByteArray = CanonicalJson.encode(JsonObject(obj - "sig")).toByteArray(Charsets.UTF_8)

    /** [obj] with "sig" set by [signer], which gets the payload bytes and returns a DER signature. */
    fun sign(obj: JsonObject, signer: (ByteArray) -> ByteArray): JsonObject =
        JsonObject(obj - "sig" + ("sig" to JsonPrimitive(encode(signer(payload(obj))))))

    fun verify(obj: JsonObject, spki: ByteArray): Boolean {
        val sig = (obj["sig"] as? JsonPrimitive)?.contentOrNull ?: return false
        val bytes = runCatching { decode(sig) }.getOrNull() ?: return false
        val payload = runCatching { payload(obj) }.getOrNull() ?: return false
        return IdentityKeys.verify(spki, payload, bytes)
    }

    /** An unsigned card: who I am (nickname), my public key, and the key to encrypt to me. */
    fun card(identitySpki: ByteArray, nickname: String, encSpki: ByteArray, encVer: Int, at: String): JsonObject =
        buildJsonObject {
            put("v", 1)
            put("type", "card")
            put("id", fingerprintOf(identitySpki))
            put("key", encode(identitySpki))
            put("nickname", nickname)
            put("encKey", encode(encSpki))
            put("encVer", encVer)
            put("at", at)
        }

    /** Null when [card] is a well-formed card whose key is its id and whose signature holds; else why not. */
    fun checkCard(card: JsonObject): String? {
        if (card.int("v") != 1 || card.str("type") != "card") return "not a v1 card"
        val id = card.str("id") ?: return "no id"
        val key = card.str("key")?.let { runCatching { decode(it) }.getOrNull() } ?: return "no key"
        if (fingerprintOf(key) != id) return "the key is not this id"
        if (card.str("nickname").isNullOrBlank()) return "no nickname"
        if (!verify(card, key)) return "bad signature"
        return null
    }

    /** An account proof (ledger/plans/user-identity-trust.md §5.1), to be signed. */
    fun proof(id: String, service: String, account: String, accountId: Long, at: String): JsonObject =
        buildJsonObject {
            put("v", 1)
            put("type", "proof")
            put("id", id)
            put("service", service)
            put("account", account)
            put("accountId", accountId)
            put("at", at)
        }

    /**
     * Null when [proof] is a v1 proof for [card]'s id, signed by its key;
     * else why not. The card itself must already have passed [checkCard].
     */
    fun checkProof(proof: JsonObject, card: JsonObject): String? {
        if (proof.int("v") != 1 || proof.str("type") != "proof") return "not a v1 proof"
        if (proof.str("service").isNullOrEmpty() || proof.str("account").isNullOrEmpty()) return "no account"
        if ((proof["accountId"] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull == null) return "no account id"
        if (proof.str("id") != card.str("id")) return "the proof is for another id"
        val key = card.str("key")?.let { runCatching { decode(it) }.getOrNull() } ?: return "no key"
        if (!verify(proof, key)) return "bad signature"
        return null
    }

    /**
     * A statement (ledger/plans/user-identity-trust.md §6), to be signed:
     * verify (level 0 or 1: I confirm [to]'s key is theirs) or rely
     * (level -1 distrust, 0 withdrawn, 1 limited, 2 full).
     */
    fun attestation(type: String, from: String, to: String, level: Int, scope: String, at: String): JsonObject =
        buildJsonObject {
            put("v", 1)
            put("type", type)
            put("from", from)
            put("to", to)
            put("level", level)
            put("scope", scope)
            put("at", at)
        }

    private val AT = Regex("""\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d\.\d{3}Z""")
    private val SCOPE = Regex("""\*|[a-z][a-z0-9-]{0,31}""")

    /** Null when [a] is a well-formed statement signed by [fromSpki], the key of its `from`; else why not. */
    fun checkAttestation(a: JsonObject, fromSpki: ByteArray): String? {
        if (a.int("v") != 1) return "not a v1 statement"
        val type = a.str("type")
        val level = a.int("level") ?: return "no level"
        when (type) {
            "verify" -> if (level !in 0..1) return "bad level"
            "rely" -> if (level !in -1..2) return "bad level"
            else -> return "not a statement"
        }
        val from = a.str("from") ?: return "no from"
        val to = a.str("to") ?: return "no to"
        if (!from.startsWith("SHA256:") || !to.startsWith("SHA256:") || from == to) return "bad from or to"
        if (a.str("scope")?.matches(SCOPE) != true) return "bad scope"
        if (a.str("at")?.matches(AT) != true) return "bad at"
        if (fingerprintOf(fromSpki) != from) return "the key is not from's"
        if (!verify(a, fromSpki)) return "bad signature"
        return null
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    private fun JsonObject.int(key: String) = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
}
