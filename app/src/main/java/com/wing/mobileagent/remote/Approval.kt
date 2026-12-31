package com.wing.mobileagent.remote

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.trust.CanonicalJson
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64

/**
 * Device approval signature (agent-specs `docs/v2/identity/approval.md`):
 * the phone signs a high-risk proposal decision (approve / reject) with the
 * remote-access device key — the same ECDSA P-256 key in the Android Keystore
 * that RemoteIdentity uses for TLS client auth.
 *
 * The signed text binds proposal id, action, canonical args hash, choice,
 * expiry and the device fingerprint; the host's execution point verifies it
 * against the authorized device public keys and records single use.
 */
object Approval {
    /** SHA-256 of the canonical JSON of the args object, lowercase hex. */
    fun argsHash(args: JsonObject): String =
        MessageDigest.getInstance("SHA-256")
            .digest(CanonicalJson.encode(args).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    /** The exact UTF-8 text covered by the signature (LF separated, no trailing newline). */
    fun payload(
        proposalId: Long,
        action: String,
        hash: String,
        choice: String,
        expires: Long,
        device: String,
    ): String = listOf(
        "sysmgr-approval/v1",
        "proposal: $proposalId",
        "action: $action",
        "args: $hash",
        "choice: $choice",
        "expires: $expires",
        "device: $device",
    ).joinToString("\n")

    /**
     * Sign a decision for a proposal. Returns the approval object to hand back
     * to the host (over any channel). `expires` is Unix epoch milliseconds.
     */
    fun sign(
        proposalId: Long,
        action: String,
        args: JsonObject,
        choice: String,
        expires: Long,
        device: String? = null,
    ): JsonObject {
        require(choice == "approve" || choice == "reject") { "choice must be approve or reject" }
        val fp = device ?: RemoteIdentity.fingerprint()
        val hash = argsHash(args)
        val text = payload(proposalId, action, hash, choice, expires, fp)
        val (key, _) = RemoteIdentity.ensure()
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(key)
            update(text.toByteArray(Charsets.UTF_8))
            sign()
        }
        val signatureB64 = Base64.getEncoder().encodeToString(signature)
        return buildJsonObject {
            put("proposalId", proposalId)
            put("action", action)
            put("argsHash", hash)
            put("choice", choice)
            put("expires", expires)
            put("device", fp)
            put("signature", signatureB64)
        }
    }

    /** Convenience: args supplied as a JSON object string. */
    fun signWithArgsJson(
        proposalId: Long,
        action: String,
        argsJson: String,
        choice: String,
        expires: Long,
    ): JsonObject = sign(
        proposalId = proposalId,
        action = action,
        args = JsonCodec.json.parseToJsonElement(argsJson).jsonObject,
        choice = choice,
        expires = expires,
    )
}
