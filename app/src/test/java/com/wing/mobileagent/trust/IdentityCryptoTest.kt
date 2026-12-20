package com.wing.mobileagent.trust

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.remote.fingerprintOf
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec

class IdentityCryptoTest {
    @Test fun canonicalJsonSortsKeysAndEscapesLikeJcs() {
        val obj = JsonCodec.json.parseToJsonElement("""{"b":1,"a":[true,null,"x\n\u0001é\"\\"],"A":{"z":-2,"y":"t"}}""")
        assertEquals("""{"A":{"y":"t","z":-2},"a":[true,null,"x\n\u0001é\"\\"],"b":1}""", CanonicalJson.encode(obj))
    }

    @Test fun canonicalJsonRefusesFractions() {
        assertThrows(IllegalArgumentException::class.java) {
            CanonicalJson.encode(JsonCodec.json.parseToJsonElement("""{"a":1.5}"""))
        }
    }

    /** HKDF-SHA256 matches RFC 5869 test case 3 (no salt, no info). */
    @Test fun hkdfMatchesRfc5869() {
        val okm = IdentityKeys.hkdf(ByteArray(22) { 0x0b }, "", 42)
        assertEquals(
            "8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8",
            okm.joinToString("") { "%02x".format(it) },
        )
    }

    @Test fun signaturesVerifyAndCatchTampering() {
        val d = IdentityKeys.newScalar()
        val spki = IdentityKeys.publicSpki(d)
        val sig = IdentityKeys.sign(d, "hello".toByteArray())
        assertArrayEquals(sig, IdentityKeys.sign(d, "hello".toByteArray())) // RFC 6979
        assertTrue(IdentityKeys.verify(spki, "hello".toByteArray(), sig))
        assertFalse(IdentityKeys.verify(spki, "hellp".toByteArray(), sig))
        assertFalse(IdentityKeys.verify(spki, "hello".toByteArray(), byteArrayOf(1, 2, 3)))
        assertEquals(91, spki.size) // P-256 SPKI DER
    }

    /** Our signatures verify with the platform's ECDSA, and the platform's with ours. */
    @Test fun signaturesInteroperateWithJca() {
        val d = IdentityKeys.newScalar()
        val pub = java.security.KeyFactory.getInstance("EC").generatePublic(java.security.spec.X509EncodedKeySpec(IdentityKeys.publicSpki(d)))
        val ours = IdentityKeys.sign(d, "m".toByteArray())
        assertTrue(Signature.getInstance("SHA256withECDSA").run { initVerify(pub); update("m".toByteArray()); verify(ours) })

        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val theirs = Signature.getInstance("SHA256withECDSA").run { initSign(pair.private); update("m".toByteArray()); sign() }
        assertTrue(IdentityKeys.verify(pair.public.encoded, "m".toByteArray(), theirs))
    }

    @Test fun keyFileRoundTripsPlainAndWithPassphrase() {
        val d = IdentityKeys.newScalar()
        val plain = KeyFile.export(d, null)
        assertTrue(plain.startsWith("-----BEGIN PRIVATE KEY-----"))
        assertEquals(d, KeyFile.import(plain, null))

        val locked = KeyFile.export(d, "correct horse")
        assertTrue(locked.startsWith("-----BEGIN ENCRYPTED PRIVATE KEY-----"))
        assertEquals(d, KeyFile.import(locked, "correct horse"))
        assertThrows(IllegalArgumentException::class.java) { KeyFile.import(locked, "wrong") }
        assertThrows(IllegalArgumentException::class.java) { KeyFile.import(locked, null) }
    }

    /** Key files made by openssl: SEC1 (ecparam -genkey) and encrypted PKCS#8 (pkcs8 -topk8 -v2 aes-256-cbc). */
    @Test fun keyFilesFromOpensslImport() {
        val fromSec1 = KeyFile.import(SEC1, null)
        assertEquals(OPENSSL_SPKI, Signed.encode(IdentityKeys.publicSpki(fromSec1)))
        assertEquals(fromSec1, KeyFile.import(ENCRYPTED, "test-pass"))
    }

    @Test fun keyFileRejectsOtherInput() {
        assertThrows(IllegalArgumentException::class.java) { KeyFile.import("hello", null) }
        assertThrows(IllegalArgumentException::class.java) {
            KeyFile.import("-----BEGIN OPENSSH PRIVATE KEY-----\nb3BlbnNzaA==\n-----END OPENSSH PRIVATE KEY-----", null)
        }
        val rsa = KeyPairGenerator.getInstance("RSA").apply { initialize(1024) }.generateKeyPair()
        val rsaPem = "-----BEGIN PRIVATE KEY-----\n" + java.util.Base64.getMimeEncoder().encodeToString(rsa.private.encoded) + "\n-----END PRIVATE KEY-----"
        assertThrows(IllegalArgumentException::class.java) { KeyFile.import(rsaPem, null) }
    }

    @Test fun cardChecksOut() {
        val d = IdentityKeys.newScalar()
        val spki = IdentityKeys.publicSpki(d)
        val at = Signed.now(0)
        assertEquals("1970-01-01T00:00:00.000Z", at)
        val encSpki = IdentityKeys.publicSpki(IdentityKeys.scalar(IdentityKeys.bytes(d), IdentityKeys.infoEnc(1)))
        val card = Signed.sign(Signed.card(spki, "wing", encSpki, 1, at)) { IdentityKeys.sign(d, it) }
        assertNull(Signed.checkCard(card))
        assertEquals(fingerprintOf(spki), (card["id"] as JsonPrimitive).content)
        // Survives a round trip through text, as it does in a QR code.
        assertNull(Signed.checkCard(JsonCodec.json.parseToJsonElement(CanonicalJson.encode(card)).jsonObject))

        assertEquals("bad signature", Signed.checkCard(JsonObject(card + ("nickname" to JsonPrimitive("mallory")))))
        val other = Signed.encode(IdentityKeys.publicSpki(IdentityKeys.newScalar()))
        assertEquals("the key is not this id", Signed.checkCard(JsonObject(card + ("key" to JsonPrimitive(other)))))
        assertTrue(QrSvg.of(CanonicalJson.encode(card)).startsWith("<svg"))
    }

    private companion object {
        const val SEC1 =
        "-----BEGIN EC PRIVATE KEY-----\n" +
        "MHcCAQEEIAMKWpGE3CwtVWftsaAqh+x5faMXXXz3W/HQ+niiOeZaoAoGCCqGSM49\n" +
        "AwEHoUQDQgAEdFgw4VPijgwDDHVQCB6iJsomae1aNsjScGAON5WMTUK4nQYmXy45\n" +
        "GIQz5WLM948wBCadG+wl1BmITnS7YdHPTg==\n" +
        "-----END EC PRIVATE KEY-----\n"
        const val ENCRYPTED =
        "-----BEGIN ENCRYPTED PRIVATE KEY-----\n" +
        "MIH0MF8GCSqGSIb3DQEFDTBSMDEGCSqGSIb3DQEFDDAkBBDJ+Llg/aya2GLBZ69q\n" +
        "uNcvAgIIADAMBggqhkiG9w0CCQUAMB0GCWCGSAFlAwQBKgQQIdq3pYO8gbYYRwnI\n" +
        "OgsM4gSBkNRh7vBNFDGt+UQ2BHRNAmPQwqVmhP9kvGJGqirg5rec2kQ94OWCKRjw\n" +
        "Z9Ur8MjEctmhLTJpMy8rDRmEHnC9PfCoxrqe7i8suPfNNsewH918q+El7agrDZ1K\n" +
        "Or6AFJBiIDgiijIJyV8mpJTyCBncOWoM5S89u2eK7ZxU1sOV8Yjk05kx55Oe4geo\n" +
        "IB6u2EIGIQ==\n" +
        "-----END ENCRYPTED PRIVATE KEY-----\n"
        const val OPENSSL_SPKI = "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEdFgw4VPijgwDDHVQCB6iJsomae1aNsjScGAON5WMTUK4nQYmXy45GIQz5WLM948wBCadG+wl1BmITnS7YdHPTg=="
    }
}
