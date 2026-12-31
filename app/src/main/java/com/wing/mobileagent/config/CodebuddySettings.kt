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
 * The remote codebuddy-service endpoint (Settings › CodeBuddy). Kept in private
 * SharedPreferences, outside filesDir, so device-link and the page never see
 * it. The service token is encrypted with a non-exportable Android Keystore
 * key; the certificate fingerprint pins the HTTPS server key.
 */
class CodebuddySettings(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("codebuddy", Context.MODE_PRIVATE)

    val url: String get() = prefs.getString("url", "").orEmpty()
    val fingerprint: String get() = prefs.getString("fingerprint", "").orEmpty()
    val configured: Boolean get() = url.isNotBlank() && fingerprint.isNotBlank() && token() != null

    fun token(): String? = prefs.getString("token", null)?.let {
        runCatching { CodebuddySecretBox.open(it) }.getOrNull()
    }

    fun save(url: String, fingerprint: String, token: String) {
        prefs.edit()
            .putString("url", url.trim().trimEnd('/'))
            .putString("fingerprint", fingerprint.trim())
            .putString("token", CodebuddySecretBox.seal(token))
            .apply()
    }

    fun clear() {
        prefs.edit().clear().apply()
    }
}

/** AES-GCM with a non-exportable key in Android Keystore. */
private object CodebuddySecretBox {
    private const val ALIAS = "codebuddy-secrets"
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
