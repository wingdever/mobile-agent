package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.DERNull
import org.bouncycastle.asn1.DEROctetString
import org.bouncycastle.asn1.nist.NISTObjectIdentifiers
import org.bouncycastle.asn1.pkcs.EncryptedPrivateKeyInfo
import org.bouncycastle.asn1.pkcs.EncryptionScheme
import org.bouncycastle.asn1.pkcs.KeyDerivationFunc
import org.bouncycastle.asn1.pkcs.PBES2Parameters
import org.bouncycastle.asn1.pkcs.PBKDF2Params
import org.bouncycastle.asn1.pkcs.PKCSObjectIdentifiers
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.sec.ECPrivateKey
import org.bouncycastle.asn1.sec.SECObjectIdentifiers
import org.bouncycastle.asn1.x509.AlgorithmIdentifier
import org.bouncycastle.asn1.x9.X9ObjectIdentifiers
import org.bouncycastle.crypto.Digest
import org.bouncycastle.crypto.digests.SHA1Digest
import org.bouncycastle.crypto.digests.SHA256Digest
import org.bouncycastle.crypto.generators.PKCS5S2ParametersGenerator
import org.bouncycastle.crypto.params.KeyParameter
import java.math.BigInteger
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * The identity's private key as a file, the way an SSH key is kept: standard
 * PEM that openssl reads. Written as PKCS#8 ("PRIVATE KEY"), or with a
 * passphrase as PKCS#8 PBES2 ("ENCRYPTED PRIVATE KEY": PBKDF2-HMAC-SHA256,
 * AES-256-CBC). Read also as SEC1 ("EC PRIVATE KEY", what `ssh-keygen -m PEM`
 * and `openssl ecparam -genkey` write). P-256 only.
 */
object KeyFile {
    private const val ITERATIONS = 200_000

    fun export(d: BigInteger, passphrase: String?): String {
        val pkcs8 = pkcs8(d)
        if (passphrase.isNullOrEmpty()) return pem("PRIVATE KEY", pkcs8)
        val random = SecureRandom()
        val salt = ByteArray(16).also { random.nextBytes(it) }
        val iv = ByteArray(16).also { random.nextBytes(it) }
        val key = pbkdf2(passphrase, salt, ITERATIONS, 32, SHA256Digest())
        val encrypted = aesCbc(Cipher.ENCRYPT_MODE, key, iv, pkcs8)
        val params = PBES2Parameters(
            KeyDerivationFunc(
                PKCSObjectIdentifiers.id_PBKDF2,
                PBKDF2Params(salt, ITERATIONS, 32, AlgorithmIdentifier(PKCSObjectIdentifiers.id_hmacWithSHA256, DERNull.INSTANCE)),
            ),
            EncryptionScheme(NISTObjectIdentifiers.id_aes256_CBC, DEROctetString(iv)),
        )
        val info = EncryptedPrivateKeyInfo(AlgorithmIdentifier(PKCSObjectIdentifiers.id_PBES2, params), encrypted)
        return pem("ENCRYPTED PRIVATE KEY", info.encoded)
    }

    /** The private scalar from a key file's text. [passphrase] is needed only for an encrypted file. */
    fun import(text: String, passphrase: String?): BigInteger {
        val (label, der) = unpem(text)
        return when (label) {
            "PRIVATE KEY" -> fromPkcs8(der)
            "EC PRIVATE KEY" -> {
                require(!text.contains("Proc-Type: 4,ENCRYPTED")) {
                    tr("不支持这种加密格式，请导出为 PKCS#8（openssl pkcs8 -topk8）", "This encryption is not supported: convert to PKCS#8 (openssl pkcs8 -topk8)")
                }
                fromSec1(der)
            }
            "ENCRYPTED PRIVATE KEY" -> {
                require(!passphrase.isNullOrEmpty()) { tr("这个密钥文件有口令，请输入口令", "This key file has a passphrase: enter it") }
                fromPkcs8(decrypt(der, passphrase))
            }
            "OPENSSH PRIVATE KEY" -> throw IllegalArgumentException(tr(
                "OpenSSH 格式的密钥请先转换：ssh-keygen -p -m PEM -f <文件>（须是 ecdsa 256 位）",
                "Convert an OpenSSH-format key first: ssh-keygen -p -m PEM -f <file> (it must be ecdsa, 256 bits)",
            ))
            else -> throw IllegalArgumentException(tr("不是私钥文件", "Not a private key file"))
        }
    }

    private fun pkcs8(d: BigInteger): ByteArray {
        val publicPoint = org.bouncycastle.asn1.x509.SubjectPublicKeyInfo.getInstance(IdentityKeys.publicSpki(d)).publicKeyData
        val ec = ECPrivateKey(256, d, publicPoint, null)
        return PrivateKeyInfo(AlgorithmIdentifier(X9ObjectIdentifiers.id_ecPublicKey, SECObjectIdentifiers.secp256r1), ec).encoded
    }

    private fun fromPkcs8(der: ByteArray): BigInteger {
        val info = runCatching { PrivateKeyInfo.getInstance(der) }.getOrNull() ?: throw badFile()
        val alg = info.privateKeyAlgorithm
        require(alg.algorithm == X9ObjectIdentifiers.id_ecPublicKey && alg.parameters?.toASN1Primitive() == SECObjectIdentifiers.secp256r1) { onlyP256() }
        return checkScalar(ECPrivateKey.getInstance(info.parsePrivateKey()).key)
    }

    private fun fromSec1(der: ByteArray): BigInteger {
        val ec = runCatching { ECPrivateKey.getInstance(ASN1Primitive.fromByteArray(der)) }.getOrNull() ?: throw badFile()
        val curve = ec.parametersObject?.toASN1Primitive()
        require(curve == null || curve == SECObjectIdentifiers.secp256r1) { onlyP256() }
        return checkScalar(ec.key)
    }

    private fun decrypt(der: ByteArray, passphrase: String): ByteArray {
        val info = runCatching { EncryptedPrivateKeyInfo.getInstance(der) }.getOrNull() ?: throw badFile()
        val alg = info.encryptionAlgorithm
        require(alg.algorithm == PKCSObjectIdentifiers.id_PBES2) { unsupported() }
        val pbes2 = PBES2Parameters.getInstance(alg.parameters)
        require(pbes2.keyDerivationFunc.algorithm == PKCSObjectIdentifiers.id_PBKDF2) { unsupported() }
        val kdf = PBKDF2Params.getInstance(pbes2.keyDerivationFunc.parameters)
        val keyLength = when (pbes2.encryptionScheme.algorithm) {
            NISTObjectIdentifiers.id_aes256_CBC -> 32
            NISTObjectIdentifiers.id_aes128_CBC -> 16
            else -> throw IllegalArgumentException(unsupported())
        }
        val digest: Digest = when (kdf.prf.algorithm) {
            PKCSObjectIdentifiers.id_hmacWithSHA256 -> SHA256Digest()
            PKCSObjectIdentifiers.id_hmacWithSHA1 -> SHA1Digest()
            else -> throw IllegalArgumentException(unsupported())
        }
        val iterations = kdf.iterationCount.toInt()
        require(iterations in 1..10_000_000) { unsupported() }
        val iv = DEROctetString.getInstance(pbes2.encryptionScheme.parameters).octets
        val key = pbkdf2(passphrase, kdf.salt, iterations, keyLength, digest)
        return runCatching { aesCbc(Cipher.DECRYPT_MODE, key, iv, info.encryptedData) }
            .getOrElse { throw IllegalArgumentException(tr("口令不对", "Wrong passphrase")) }
    }

    private fun checkScalar(d: BigInteger): BigInteger {
        require(d.signum() > 0 && d.bitLength() <= 256) { badFile().message!! }
        return d
    }

    private fun pbkdf2(passphrase: String, salt: ByteArray, iterations: Int, length: Int, digest: Digest): ByteArray {
        val gen = PKCS5S2ParametersGenerator(digest)
        gen.init(passphrase.toByteArray(Charsets.UTF_8), salt, iterations)
        return (gen.generateDerivedParameters(length * 8) as KeyParameter).key
    }

    private fun aesCbc(mode: Int, key: ByteArray, iv: ByteArray, data: ByteArray): ByteArray =
        Cipher.getInstance("AES/CBC/PKCS5Padding").run {
            init(mode, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
            doFinal(data)
        }

    private fun pem(label: String, der: ByteArray): String =
        "-----BEGIN $label-----\n" + Base64.getMimeEncoder(64, "\n".toByteArray()).encodeToString(der) + "\n-----END $label-----\n"

    private fun unpem(text: String): Pair<String, ByteArray> {
        val m = Regex("-----BEGIN ([A-Z0-9 ]+)-----(.*?)-----END \\1-----", RegexOption.DOT_MATCHES_ALL).find(text)
            ?: throw IllegalArgumentException(tr("不是 PEM 格式的密钥文件", "Not a PEM key file"))
        val body = m.groupValues[2].lines().filter { !it.contains(':') }.joinToString("").replace(Regex("\\s"), "")
        val der = runCatching { Base64.getDecoder().decode(body) }.getOrNull() ?: throw badFile()
        return m.groupValues[1] to der
    }

    private fun badFile() = IllegalArgumentException(tr("密钥文件已损坏", "The key file is damaged"))
    private fun onlyP256() = tr("只支持 P-256（ecdsa 256 位）密钥", "Only P-256 (ecdsa 256-bit) keys are supported")
    private fun unsupported() = tr("不支持这种加密方式", "This encryption is not supported")
}
