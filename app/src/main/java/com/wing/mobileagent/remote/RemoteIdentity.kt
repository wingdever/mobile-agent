package com.wing.mobileagent.remote

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.net.Socket
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import java.util.Date
import javax.net.ssl.X509KeyManager
import javax.security.auth.x500.X500Principal

/**
 * This phone's key for remote access (agent-specs `docs/v2/remote/auth.md`):
 * ECDSA P-256 in the Android Keystore, private key not exportable, with the
 * self-signed certificate the Keystore makes for it. The same key is shown to
 * every computer; the TLS handshake proves the phone holds it.
 */
object RemoteIdentity {
    private const val ALIAS = "remote_client"

    private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    @Synchronized
    fun ensure(): Pair<PrivateKey, X509Certificate> {
        val store = keyStore()
        if (!store.containsAlias(ALIAS)) {
            val now = Date()
            val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
                .setCertificateSubject(X500Principal("CN=mobile-agent"))
                .setCertificateSerialNumber(BigInteger.valueOf(now.time))
                .setCertificateNotBefore(Date(now.time - 60_000))
                .setCertificateNotAfter(Date(now.time + 20L * 365 * 24 * 3600 * 1000))
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
        }
        val key = store.getKey(ALIAS, null) as PrivateKey
        val cert = store.getCertificate(ALIAS) as X509Certificate
        return key to cert
    }

    fun fingerprint(): String = fingerprintOf(ensure().second.publicKey.encoded)

    /** Hands the Keystore key to TLS as the client certificate. */
    fun keyManager(): X509KeyManager {
        val (key, cert) = ensure()
        return object : X509KeyManager {
            override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
            override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
            override fun getCertificateChain(alias: String?) = arrayOf(cert)
            override fun getPrivateKey(alias: String?) = key
            override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
            override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
        }
    }
}

/** "SHA256:" + unpadded base64 of the SPKI's SHA-256, as agent and ssh show it. */
fun fingerprintOf(spki: ByteArray): String =
    "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(spki))
