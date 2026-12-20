package com.wing.mobileagent.trust

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.bouncycastle.asn1.sec.SECNamedCurves
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.crypto.agreement.ECDHBasicAgreement
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import java.math.BigInteger
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encryption to a contact's card `encKey` (ledger/plans/relay.md §4), ECIES
 * style: a one-time P-256 key, ECDH with the recipient's encryption key,
 * HKDF-SHA256 to an AES-256 key, AES-256-GCM. [context] (the queue id, or
 * "offer") goes into the key derivation and the GCM additional data, so a
 * ciphertext cannot be moved to another queue.
 *
 *     {"v":1, "epk":"<SPKI b64>", "iv":"<12 bytes b64>", "ct":"<b64>"}
 */
object Envelope {
    private val curve = SECNamedCurves.getByName("secp256r1")
    private val domain = ECDomainParameters(curve.curve, curve.g, curve.n, curve.h)
    private val random = SecureRandom()

    fun seal(recipientSpki: ByteArray, context: String, plaintext: ByteArray): JsonObject {
        val point = publicPoint(recipientSpki)
        val e = IdentityKeys.newScalar(random)
        val epk = IdentityKeys.publicSpki(e)
        val key = derive(e, point, context, epk)
        val iv = ByteArray(12).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(context.toByteArray(Charsets.UTF_8))
        val ct = cipher.doFinal(plaintext)
        key.fill(0)
        return buildJsonObject {
            put("v", 1)
            put("epk", Signed.encode(epk))
            put("iv", Signed.encode(iv))
            put("ct", Signed.encode(ct))
        }
    }

    /** The plaintext; throws when [envelope] was not sealed to [encScalar] under [context] or was changed. */
    fun open(encScalar: BigInteger, context: String, envelope: JsonObject): ByteArray {
        fun field(k: String) = (envelope[k] as? JsonPrimitive)?.content?.let { runCatching { Signed.decode(it) }.getOrNull() }
            ?: throw IllegalArgumentException("envelope: no $k")
        if ((envelope["v"] as? JsonPrimitive)?.content != "1") throw IllegalArgumentException("envelope: not v1")
        val epk = field("epk")
        val iv = field("iv")
        if (iv.size != 12) throw IllegalArgumentException("envelope: bad iv")
        val key = derive(encScalar, publicPoint(epk), context, epk)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(context.toByteArray(Charsets.UTF_8))
        try {
            return cipher.doFinal(field("ct"))
        } catch (e: javax.crypto.AEADBadTagException) {
            throw IllegalArgumentException("envelope: cannot decrypt (not for this key, or changed)")
        } finally {
            key.fill(0)
        }
    }

    fun parse(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    /** AES key = HKDF(ECDH x, info = "mobile-agent/relay/v1\n" + context + "\n" + epk). */
    private fun derive(d: BigInteger, point: org.bouncycastle.math.ec.ECPoint, context: String, epk: ByteArray): ByteArray {
        val agreement = ECDHBasicAgreement().apply { init(ECPrivateKeyParameters(d, domain)) }
        val shared = IdentityKeys.bytes(agreement.calculateAgreement(ECPublicKeyParameters(point, domain)))
        val info = "mobile-agent/relay/v1\n$context\n".toByteArray(Charsets.UTF_8) + epk
        return IdentityKeys.hkdf(shared, info, 32).also { shared.fill(0) }
    }

    private fun publicPoint(spki: ByteArray): org.bouncycastle.math.ec.ECPoint {
        val info = runCatching { SubjectPublicKeyInfo.getInstance(spki) }.getOrNull()
            ?: throw IllegalArgumentException("not a public key")
        if (info.algorithm.parameters?.toString() != org.bouncycastle.asn1.sec.SECObjectIdentifiers.secp256r1.id) {
            throw IllegalArgumentException("not a P-256 key")
        }
        return curve.curve.decodePoint(info.publicKeyData.bytes).normalize().also {
            require(it.isValid) { "invalid point" }
        }
    }
}
