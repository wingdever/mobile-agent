package com.wing.mobileagent.trust

import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x509.SubjectPublicKeyInfo
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.ec.CustomNamedCurves
import org.bouncycastle.crypto.generators.HKDFBytesGenerator
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPrivateKeyParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.crypto.params.HKDFParameters
import org.bouncycastle.crypto.signers.ECDSASigner
import org.bouncycastle.crypto.signers.HMacDSAKCalculator
import java.math.BigInteger
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * The identity key (ledger/plans/user-identity-trust.md §2): one P-256 key
 * pair, like an SSH key, and ECDSA-SHA256 with it. Signatures are DER with k
 * from RFC 6979, so the same key and message always give the same bytes.
 * Public keys travel as SPKI DER, the form Android Keystore and the remote
 * fingerprints use. Keys for other purposes (encryption) are derived from the
 * private key with HKDF, so the key file alone carries everything.
 */
object IdentityKeys {
    fun infoEnc(version: Int) = "mobile-agent/enc/v$version"

    private val curve = CustomNamedCurves.getByName("secp256r1")
    private val domain = ECDomainParameters(curve.curve, curve.g, curve.n, curve.h)

    /** HKDF-SHA256(seed, info), [length] bytes, no salt. */
    fun hkdf(seed: ByteArray, info: String, length: Int = 32): ByteArray = hkdf(seed, info.toByteArray(), length)

    /** HKDF-SHA256(seed, info), [length] bytes, no salt. */
    fun hkdf(seed: ByteArray, info: ByteArray, length: Int = 32): ByteArray {
        val out = ByteArray(length)
        HKDFBytesGenerator(SHA256Digest()).apply { init(HKDFParameters(seed, null, info)) }
            .generateBytes(out, 0, length)
        return out
    }

    /** A new random private key. */
    fun newScalar(random: SecureRandom = SecureRandom()): BigInteger {
        while (true) {
            val d = BigInteger(256, random)
            if (d.signum() > 0 && d < domain.n) return d
        }
    }

    /** The private key as 32 big-endian bytes: the input for deriving other keys from it. */
    fun bytes(d: BigInteger): ByteArray = org.bouncycastle.util.BigIntegers.asUnsignedByteArray(32, d)

    /** A private scalar in [1, n): HKDF output, retried with "/1", "/2"… in the info when out of range. */
    fun scalar(seed: ByteArray, info: String): BigInteger {
        var counter = 0
        while (true) {
            val d = BigInteger(1, hkdf(seed, if (counter == 0) info else "$info/$counter"))
            if (d.signum() > 0 && d < domain.n) return d
            counter++
        }
    }

    fun publicSpki(d: BigInteger): ByteArray {
        val q = domain.g.multiply(d).normalize()
        return SubjectPublicKeyInfo(
            AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, SECObjectIdentifiers.secp256r1),
            q.getEncoded(false),
        ).encoded
    }

    fun sign(d: BigInteger, message: ByteArray): ByteArray {
        val signer = ECDSASigner(HMacDSAKCalculator(SHA256Digest()))
        signer.init(true, ECPrivateKeyParameters(d, domain))
        val (r, s) = signer.generateSignature(sha256(message))
        // Low S, as most verifiers prefer; both are valid ECDSA.
        val low = if (s > domain.n.shiftRight(1)) domain.n - s else s
        return DERSequence(arrayOf(ASN1Integer(r), ASN1Integer(low))).encoded
    }

    /** Verifies a DER ECDSA-SHA256 signature against a P-256 SPKI; false on anything malformed. */
    fun verify(spki: ByteArray, message: ByteArray, signature: ByteArray): Boolean = runCatching {
        val info = SubjectPublicKeyInfo.getInstance(spki)
        val alg = info.algorithm
        if (alg.algorithm != X9ObjectIdentifiers.id_ecPublicKey || alg.parameters?.toASN1Primitive() != SECObjectIdentifiers.secp256r1) {
            return false
        }
        val q = curve.curve.decodePoint(info.publicKeyData.bytes)
        val seq = ASN1Sequence.getInstance(signature)
        if (seq.size() != 2) return false
        val r = ASN1Integer.getInstance(seq.getObjectAt(0)).positiveValue
        val s = ASN1Integer.getInstance(seq.getObjectAt(1)).positiveValue
        val verifier = ECDSASigner()
        verifier.init(false, ECPublicKeyParameters(q, domain))
        verifier.verifySignature(sha256(message), r, s)
    }.getOrDefault(false)

    private fun sha256(b: ByteArray) = MessageDigest.getInstance("SHA-256").digest(b)
}
