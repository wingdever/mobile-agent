package com.wing.mobileagent.trust

import android.app.KeyguardManager
import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.remote.fingerprintOf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.math.BigInteger
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The user's identity on this phone (ledger/plans/user-identity-trust.md §2):
 * one P-256 key pair, like an SSH key. The id is its public key's fingerprint;
 * the key file (export / import) is the backup and the way to use the same
 * identity on another device.
 *
 * Kept in private SharedPreferences, not under filesDir, so neither the files
 * page nor device-link's app root can read it. The private key is sealed with
 * an AES key in Android Keystore that needs the screen lock (or a strong
 * biometric) within the last [AUTH_SECONDS]; a phone without a screen lock
 * gets an unbound key and the page says so.
 *
 * Methods that open the private key throw
 * [android.security.keystore.UserNotAuthenticatedException] when the user has
 * not confirmed recently: the caller asks and retries.
 */
class IdentityStore(context: Context) {
    private val app = context.applicationContext

    /** Seals the private key; needs the screen lock when the phone has one. */
    private val Sealer = SealingKey("user_identity_key")

    /**
     * Seals the encryption key (derived from the private key) without the
     * screen lock, so incoming relay messages can be opened without asking:
     * it reads messages, it cannot sign as the user.
     */
    private val EncSealer = SealingKey("user_identity_enc_key")
    private val prefs = app.getSharedPreferences("identity", Context.MODE_PRIVATE)
    private val json = JsonCodec.json

    /** Whether Android has a screen lock, so the sealing key can require it. */
    val secureLock: Boolean get() = app.getSystemService(KeyguardManager::class.java)?.isDeviceSecure == true

    val exists: Boolean get() = prefs.getString("card", null) != null

    val card: JsonObject? get() = prefs.getString("card", null)?.let { json.parseToJsonElement(it).jsonObject }

    val id: String? get() = card?.get("id")?.jsonPrimitive?.content

    val nickname: String? get() = card?.get("nickname")?.jsonPrimitive?.content

    /** The private key is sealed under a key that needs the screen lock. */
    val protected: Boolean get() = prefs.getBoolean("protected", false)

    /** The sealing key was wiped (the screen lock was removed): only the key file brings signing back. */
    val keyLost: Boolean get() = prefs.getBoolean("keyLost", false)

    /** A new identity with a fresh key. */
    fun create(nickname: String) = save(IdentityKeys.newScalar(), nickname)

    /**
     * The identity from a key file. Replaces an identity only when its sealing
     * key was lost; otherwise one must be removed first.
     */
    fun import(keyFile: String, passphrase: String?, nickname: String) {
        val d = KeyFile.import(keyFile, passphrase)
        if (exists && keyLost) remove()
        save(d, nickname)
    }

    /** Re-signs the card with a new nickname. Opens the private key. */
    fun rename(nickname: String) {
        val d = openKey()
        prefs.edit().putString("card", signCard(d, cleanNickname(nickname)).toString()).write()
    }

    /** The key file text; with a passphrase, encrypted. Opens the private key. */
    fun exportKey(passphrase: String?): String = KeyFile.export(openKey(), passphrase)

    /** The encryption private key (card `encKey`), for opening relay messages; no screen lock needed. */
    fun encKey(): BigInteger {
        check(exists) { tr("这台手机还没有身份", "This phone has no identity yet") }
        val sealed = prefs.getString("enc", null) ?: error(lostMessage())
        val bytes = EncSealer.open(sealed)
        return BigInteger(1, bytes).also { bytes.fill(0) }
    }

    /** Signs [obj] (a statement) with the private key. Opens the private key. */
    fun sign(obj: JsonObject): JsonObject {
        val d = openKey()
        return Signed.sign(obj) { IdentityKeys.sign(d, it) }
    }

    /** Whether this phone can sign: an identity whose private key is still here. */
    val canSign: Boolean get() = exists && !keyLost

    /** My published account proofs (§5): [{service, account, accountId, url, at}]. */
    val proofs: List<JsonObject>
        get() = prefs.getString("proofs", null)?.let { s -> json.parseToJsonElement(s).jsonArray.map { it.jsonObject } }.orEmpty()

    /**
     * The text for a new proof gist: a proof that this identity is GitHub
     * account [account] (numeric id [accountId]), and the card. Opens the private key.
     */
    fun draftProof(account: String, accountId: Long): String {
        val d = openKey()
        val proof = Signed.sign(Signed.proof(id!!, GithubProof.SERVICE, account, accountId, Signed.now())) { IdentityKeys.sign(d, it) }
        return GithubProof.content(proof, card!!)
    }

    /** Keeps a published proof once the gist checked out; it must be for this identity. */
    fun addProof(found: GithubProof.Found) {
        require(found.id == id) { tr("这个 gist 里的证明不是你的身份", "The proof in this gist is not for your identity") }
        val entry = buildJsonObject {
            put("service", GithubProof.SERVICE)
            put("account", found.account)
            put("accountId", found.accountId)
            put("url", found.url)
            put("at", (found.proof["at"] as? JsonPrimitive)?.content.orEmpty())
        }
        saveProofs(proofs.filter { it["accountId"]?.jsonPrimitive?.longOrNull != found.accountId } + entry)
    }

    /** Forgets a proof here; the gist itself is the user's to delete. */
    fun removeProof(accountId: Long) =
        saveProofs(proofs.filter { it["accountId"]?.jsonPrimitive?.longOrNull != accountId })

    private fun saveProofs(list: List<JsonObject>) {
        prefs.edit().putString("proofs", JsonArray(list).toString()).write()
    }

    /** Forgets the identity on this phone: the private key and the card. */
    fun remove() {
        prefs.edit().clear().write()
        Sealer.delete()
        EncSealer.delete()
    }

    private fun save(d: BigInteger, nickname: String) {
        check(!exists) { tr("这台手机已有身份", "This phone already has an identity") }
        val name = cleanNickname(nickname)
        val protect = secureLock
        Sealer.reset(protect)
        val sealed = Sealer.seal(IdentityKeys.bytes(d))
        EncSealer.reset(false)
        val enc = IdentityKeys.scalar(IdentityKeys.bytes(d), IdentityKeys.infoEnc(ENC_VERSION))
        prefs.edit()
            .putString("key", sealed)
            .putString("enc", EncSealer.seal(IdentityKeys.bytes(enc)))
            .putBoolean("protected", protect)
            .putBoolean("keyLost", false)
            .putString("card", signCard(d, name).toString())
            .write()
    }

    private fun signCard(d: BigInteger, nickname: String): JsonObject {
        val encVer = ENC_VERSION
        val encSpki = IdentityKeys.publicSpki(IdentityKeys.scalar(IdentityKeys.bytes(d), IdentityKeys.infoEnc(encVer)))
        val unsigned = Signed.card(IdentityKeys.publicSpki(d), nickname, encSpki, encVer, Signed.now())
        return Signed.sign(unsigned) { IdentityKeys.sign(d, it) }
    }

    private fun openKey(): BigInteger {
        check(exists) { tr("这台手机还没有身份", "This phone has no identity yet") }
        check(!keyLost) { lostMessage() }
        val sealed = prefs.getString("key", null) ?: error(lostMessage())
        val bytes = try {
            Sealer.open(sealed)
        } catch (e: KeyPermanentlyInvalidatedException) {
            prefs.edit().putBoolean("keyLost", true).write()
            throw IllegalStateException(lostMessage(), e)
        }
        return BigInteger(1, bytes).also {
            bytes.fill(0)
            check(id == fingerprintOf(IdentityKeys.publicSpki(it))) { tr("私钥与名片不符", "The private key does not match the card") }
        }
    }

    /**
     * Writes now, not in the background: a created or removed private key
     * must not come back (or go missing) when the app is killed right after.
     */
    private fun android.content.SharedPreferences.Editor.write() {
        check(commit()) { tr("保存身份失败", "Could not save the identity") }
    }

    private fun lostMessage() = tr(
        "屏幕锁被移除后，Android 已清除这台手机上的私钥。导入你的密钥文件即可恢复。",
        "Android wiped the private key on this phone when the screen lock was removed. Import your key file to restore it.",
    )

    private fun cleanNickname(nickname: String): String {
        val name = nickname.trim()
        require(name.isNotEmpty()) { tr("昵称不能为空", "The nickname cannot be empty") }
        require(name.length <= 40) { tr("昵称最多 40 个字符", "The nickname can be at most 40 characters") }
        require(ContactStore.plainText(name)) { tr("昵称不能含控制字符", "The nickname cannot contain control characters") }
        return name
    }

    companion object {
        const val AUTH_SECONDS = 30
        const val ENC_VERSION = 1

        private fun keyStore(): KeyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    }

    /** AES-GCM under a Keystore key that, when [reset] was told to protect, needs a recent screen-lock confirmation. */
    /** An AES-GCM key in Android Keystore under [ALIAS]. */
    private class SealingKey(private val ALIAS: String) {
        private val TRANSFORM = "AES/GCM/NoPadding"

        fun reset(protect: Boolean) {
            delete()
            val builder = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
            if (protect) {
                builder.setUserAuthenticationRequired(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    builder.setUserAuthenticationParameters(
                        AUTH_SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL,
                    )
                } else {
                    @Suppress("DEPRECATION")
                    builder.setUserAuthenticationValidityDurationSeconds(AUTH_SECONDS)
                }
            }
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(builder.build()) }.generateKey()
        }

        fun delete() {
            keyStore().let { if (it.containsAlias(ALIAS)) it.deleteEntry(ALIAS) }
        }

        private fun key(): SecretKey = keyStore().getKey(ALIAS, null) as? SecretKey
            ?: throw KeyPermanentlyInvalidatedException("the sealing key is gone")

        fun seal(secret: ByteArray): String {
            val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
            return Signed.encode(cipher.iv + cipher.doFinal(secret))
        }

        fun open(sealed: String): ByteArray {
            val bytes = Signed.decode(sealed)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            return cipher.doFinal(bytes, 12, bytes.size - 12)
        }
    }
}
