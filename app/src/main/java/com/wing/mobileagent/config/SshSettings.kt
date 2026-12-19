package com.wing.mobileagent.config

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The one SSH host (Settings › SSH). Kept in private SharedPreferences, so it
 * is not under filesDir (Files › App storage, device-link's app root). The
 * password and private key are encrypted with a key that stays in Android
 * Keystore.
 */
class SshSettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("ssh", Context.MODE_PRIVATE)

    data class Host(
        val host: String,
        val port: Int,
        val user: String,
        /** "key" (the phone's generated key) or "password". */
        val auth: String,
    )

    val host: Host
        get() = Host(
            host = prefs.getString("host", "").orEmpty(),
            port = prefs.getInt("port", 22),
            user = prefs.getString("user", "").orEmpty(),
            auth = prefs.getString("auth", AUTH_KEY) ?: AUTH_KEY,
        )

    val configured: Boolean get() = host.let { it.host.isNotBlank() && it.user.isNotBlank() }

    /** Saves the host; a different address forgets the remembered host key. [password] null keeps the stored one. */
    fun save(next: Host, password: String?) {
        require(next.port in 1..65535) { tr("端口须在 1–65535 之间", "Port must be 1–65535") }
        require(next.auth == AUTH_KEY || next.auth == AUTH_PASSWORD) { "unknown auth: ${next.auth}" }
        val before = host
        prefs.edit().apply {
            putString("host", next.host.trim())
            putInt("port", next.port)
            putString("user", next.user.trim())
            putString("auth", next.auth)
            if (password != null) putString("password", if (password.isEmpty()) null else SecretBox.seal(password))
            if (before.host != next.host.trim() || before.port != next.port) remove("hostKey")
        }.apply()
    }

    val hasPassword: Boolean get() = prefs.getString("password", null) != null

    fun password(): String? = prefs.getString("password", null)?.let { SecretBox.open(it) }

    /** OpenSSH private key text of the phone's key pair, or null before one is generated. */
    fun privateKey(): ByteArray? = prefs.getString("privateKey", null)?.let { SecretBox.open(it).toByteArray() }

    /** The `authorized_keys` line of the phone's key. */
    val publicKey: String? get() = prefs.getString("publicKey", null)

    fun saveKeyPair(privateKey: ByteArray, publicKey: String) {
        prefs.edit()
            .putString("privateKey", SecretBox.seal(String(privateKey)))
            .putString("publicKey", publicKey)
            .apply()
    }

    /** The server's host key blob (base64), remembered on first connect. */
    var hostKey: String?
        get() = prefs.getString("hostKey", null)
        set(value) { prefs.edit().putString("hostKey", value).apply() }

    companion object {
        const val AUTH_KEY = "key"
        const val AUTH_PASSWORD = "password"
    }
}

/** AES-GCM with a non-exportable key in Android Keystore. */
private object SecretBox {
    private const val ALIAS = "ssh-secrets"
    private const val TRANSFORM = "AES/GCM/NoPadding"

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    fun seal(text: String): String {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val sealed = cipher.iv + cipher.doFinal(text.toByteArray())
        return Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    fun open(value: String): String {
        val bytes = Base64.decode(value, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(cipher.doFinal(bytes, 12, bytes.size - 12))
    }
}
