package com.wing.mobileagent.trust

import com.wing.mobileagent.config.tr
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.math.BigInteger
import java.net.URI
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * The relay API (network-relay; ledger/plans/relay.md §5). Fetches and
 * deletes carry a receiver signature, deliveries a sender credential; see
 * network-relay internal/relay/server.go for the exact strings signed.
 */
class RelayClient(
    private val http: Http = OkHttp(),
    private val clock: () -> Long = System::currentTimeMillis,
) {
    /** One HTTP exchange: status and body. Throws IOException without an answer. */
    fun interface Http {
        fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Pair<Int, String>
    }

    data class Message(val ref: Long, val at: Long, val body: ByteArray)

    /** The relay's policy (GET /v1/info). */
    fun info(relay: String): JsonObject = json(call("GET", base(relay) + "/v1/info", emptyMap(), null))

    data class Slot(val seq: Long, val at: Long, val body: ByteArray)

    /**
     * A new queue that [recvKey] reads and whoever holds [sendKey] can deliver
     * to; its id. [publicRead]: a public group's queue, read by anyone (§6.2).
     */
    fun create(relay: String, recvKey: BigInteger, sendKey: ByteArray, publicRead: Boolean = false): String {
        val body = buildJsonObject {
            put("recvKey", Signed.encode(IdentityKeys.publicSpki(recvKey)))
            put("sendKey", Signed.encode(sendKey))
            if (publicRead) put("publicRead", true)
        }.toString().toByteArray()
        val out = json(call("POST", base(relay) + "/v1/queues", JSON, body))
        return (out["queueId"] as? JsonPrimitive)?.content ?: throw IOException("relay: no queueId")
    }

    /** Delivers [body]; [senderId] names which of a group queue's send keys [sendKey] is (null: the queue's own). */
    fun deliver(relay: String, queueId: String, sendKey: ByteArray, body: ByteArray, senderId: String? = null): Long {
        val t = clock().toString()
        val mac = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(sendKey, "HmacSHA256")) }
            .doFinal("$queueId\n$t\n${hex(body)}".toByteArray())
        val headers = JSON + mapOf("X-Relay-Time" to t, "X-Relay-Auth" to Signed.encode(mac)) +
            (if (senderId != null) mapOf("X-Relay-Sender" to senderId) else emptyMap())
        val out = json(call("POST", base(relay) + "/v1/queues/$queueId/messages", headers, body))
        return (out["msgRef"] as? JsonPrimitive)?.content?.toLongOrNull() ?: throw IOException("relay: no msgRef")
    }

    /** Messages after [after], oldest first. */
    fun fetch(relay: String, queueId: String, recvKey: BigInteger, after: Long): List<Message> {
        val path = "/v1/queues/$queueId/messages" + if (after > 0) "?after=$after" else ""
        return messages(json(call("GET", base(relay) + path, signed("GET", path, recvKey), null)))
    }

    /** A public group's posts after [after], read without a signature. */
    fun fetchPublic(relay: String, queueId: String, after: Long): List<Message> {
        val path = "/v1/queues/$queueId/messages" + if (after > 0) "?after=$after" else ""
        return messages(json(call("GET", base(relay) + path, emptyMap(), null)))
    }

    fun deleteQueue(relay: String, queueId: String, recvKey: BigInteger) {
        val path = "/v1/queues/$queueId"
        call("DELETE", base(relay) + path, signed("DELETE", path, recvKey), null)
    }

    fun deleteMessage(relay: String, queueId: String, recvKey: BigInteger, ref: Long) {
        val path = "/v1/queues/$queueId/messages/$ref"
        call("DELETE", base(relay) + path, signed("DELETE", path, recvKey), null)
    }

    /** One more send key for a public group's queue; its sender id. */
    fun addSender(relay: String, queueId: String, recvKey: BigInteger, sendKey: ByteArray): String {
        val path = "/v1/queues/$queueId/senders"
        val body = buildJsonObject { put("sendKey", Signed.encode(sendKey)) }.toString().toByteArray()
        val out = json(call("POST", base(relay) + path, JSON + bodySigned("POST", path, body, recvKey), body))
        return (out["senderId"] as? JsonPrimitive)?.content ?: throw IOException("relay: no senderId")
    }

    fun removeSender(relay: String, queueId: String, recvKey: BigInteger, senderId: String) {
        val path = "/v1/queues/$queueId/senders/$senderId"
        call("DELETE", base(relay) + path, signed("DELETE", path, recvKey), null)
    }

    /** Writes public slot [slotId] (§6.1): [seq] must be above the stored one. */
    fun putSlot(relay: String, slotId: String, writeKey: BigInteger, seq: Long, doc: ByteArray) {
        val path = "/v1/slots/$slotId"
        val body = buildJsonObject {
            put("writeKey", Signed.encode(IdentityKeys.publicSpki(writeKey)))
            put("seq", seq)
            put("body", Signed.encode(doc))
        }.toString().toByteArray()
        call("PUT", base(relay) + path, JSON + bodySigned("PUT", path, body, writeKey), body)
    }

    /** Public slot [slotId], or null when the relay has none by that id. */
    fun getSlot(relay: String, slotId: String): Slot? {
        val out = try {
            json(call("GET", base(relay) + "/v1/slots/$slotId", emptyMap(), null))
        } catch (e: RelayError) {
            if (e.status == 404) return null else throw e
        }
        val seq = (out["seq"] as? JsonPrimitive)?.content?.toLongOrNull() ?: throw IOException("relay: no seq")
        val body = (out["body"] as? JsonPrimitive)?.content?.let { runCatching { Signed.decode(it) }.getOrNull() } ?: throw IOException("relay: no body")
        return Slot(seq, (out["at"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0, body)
    }

    fun deleteSlot(relay: String, slotId: String, writeKey: BigInteger) {
        val path = "/v1/slots/$slotId"
        call("DELETE", base(relay) + path, bodySigned("DELETE", path, ByteArray(0), writeKey), null)
    }

    private fun messages(out: JsonObject): List<Message> =
        (out["messages"] as? JsonArray).orEmpty().mapNotNull { e ->
            val m = e as? JsonObject ?: return@mapNotNull null
            val ref = (m["msgRef"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@mapNotNull null
            val body = (m["body"] as? JsonPrimitive)?.content?.let { runCatching { Signed.decode(it) }.getOrNull() } ?: return@mapNotNull null
            Message(ref, (m["at"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0, body)
        }

    /** A body signature: over method, path, time and the body's SHA-256, by [key]. */
    private fun bodySigned(method: String, path: String, body: ByteArray, key: BigInteger): Map<String, String> {
        val t = clock().toString()
        val sig = IdentityKeys.sign(key, "$method\n$path\n$t\n${hex(body)}".toByteArray())
        return mapOf("X-Relay-Time" to t, "X-Relay-Sig" to Signed.encode(sig))
    }

    private fun hex(body: ByteArray) = MessageDigest.getInstance("SHA-256").digest(body).joinToString("") { "%02x".format(it) }

    private fun signed(method: String, path: String, recvKey: BigInteger): Map<String, String> {
        val t = clock().toString()
        val sig = IdentityKeys.sign(recvKey, "$method\n$path\n$t".toByteArray())
        return mapOf("X-Relay-Time" to t, "X-Relay-Sig" to Signed.encode(sig))
    }

    private fun call(method: String, url: String, headers: Map<String, String>, body: ByteArray?): String {
        val (status, text) = http.send(method, url, headers, body)
        if (status in 200..299) return text
        val reason = runCatching { (Json.parseToJsonElement(text).jsonObject["error"] as JsonPrimitive).content }.getOrNull()
        throw RelayError(status, reason ?: "HTTP $status")
    }

    private fun json(text: String): JsonObject =
        if (text.isBlank()) JsonObject(emptyMap()) else runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
            ?: throw IOException("relay: unexpected answer")

    /** The relay answered with an error. */
    class RelayError(val status: Int, reason: String) : IOException(tr("中继拒绝：", "The relay refused: ") + reason)

    companion object {
        private val JSON = mapOf("Content-Type" to "application/json")

        /**
         * The relay's base URL, checked: https, or http only to this phone
         * itself (a relay reached through `adb reverse` or a local tunnel).
         */
        fun base(relay: String): String {
            val url = relay.trim().trimEnd('/')
            val uri = runCatching { URI(url) }.getOrNull()
            val ok = uri != null && uri.host != null && uri.rawQuery == null && uri.rawFragment == null && when (uri.scheme) {
                "https" -> true
                "http" -> uri.host == "127.0.0.1" || uri.host == "localhost"
                else -> false
            }
            if (!ok) throw IllegalArgumentException(tr("中继地址须为 https://…（http 只限本机 127.0.0.1）", "A relay address must be https://… (http only for this phone, 127.0.0.1)"))
            return url
        }
    }

    /** The real thing. */
    class OkHttp : Http {
        private val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()

        override fun send(method: String, url: String, headers: Map<String, String>, body: ByteArray?): Pair<Int, String> {
            val builder = Request.Builder().url(url)
            headers.forEach { (k, v) -> builder.header(k, v) }
            val requestBody = body?.toRequestBody("application/json".toMediaType())
                ?: if (method == "POST" || method == "PUT") ByteArray(0).toRequestBody(null) else null
            builder.method(method, requestBody)
            client.newCall(builder.build()).execute().use { response ->
                return response.code to (response.body?.string() ?: "")
            }
        }
    }
}
