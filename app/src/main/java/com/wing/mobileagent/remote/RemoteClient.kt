package com.wing.mobileagent.remote

import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.rpc.RpcException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** Error codes the phone adds for its side of the connection. */
object RemoteErrorCode {
    /** The computer cannot be reached. */
    const val OFFLINE = "offline"
    /** The computer showed a different host key than the one paired. */
    const val HOST_CHANGED = "host_changed"
}

/**
 * Trusts exactly one host key: the fingerprint remembered at pairing (or read
 * from the QR code). With no expected fingerprint it trusts nothing but
 * records what it saw, which is how the manual flow shows the user the
 * computer's fingerprint to compare.
 */
private class PinningTrustManager(private val expected: String?) : X509TrustManager {
    @Volatile var seen: String? = null

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?) {
        val fp = fingerprintOf(chain.first().publicKey.encoded)
        seen = fp
        if (fp != expected) throw CertificateException("host key $fp is not the paired one")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("client certificates are not accepted here")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/**
 * The phone's side of remote access: HTTPS with this phone's Keystore
 * certificate, pinned to one computer's host key, speaking the same
 * `/api/call` as the local runtime (JSON, or SSE for streaming commands).
 */
class RemoteClient(private val hosts: RemoteHosts) {
    private data class PinnedClient(val http: OkHttpClient, val trust: PinningTrustManager)

    private val uiId = UUID.randomUUID().toString()
    private val calls = ConcurrentHashMap<String, Call>()
    /** One TLS client per pinned host key, reusing TCP connections and TLS sessions. */
    private val clients = ConcurrentHashMap<String, PinnedClient>()
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    private fun client(expected: String?): PinnedClient =
        if (expected == null) newClient(null)
        else clients.getOrPut(expected) { newClient(expected) }

    private fun newClient(expected: String?): PinnedClient {
        val trust = PinningTrustManager(expected)
        val ssl = SSLContext.getInstance("TLS").apply { init(arrayOf(RemoteIdentity.keyManager()), arrayOf(trust), null) }
        val http = OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trust)
            .hostnameVerifier { _, _ -> true } // identity is the pinned key, not a name
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)  // turns and pairing approval can take long
            .build()
        return PinnedClient(http, trust)
    }

    private fun failure(e: IOException, trust: PinningTrustManager, expected: String?): Exception {
        val seen = trust.seen
        if (expected != null && seen != null && seen != expected) {
            return RpcException(RemoteErrorCode.HOST_CHANGED, tr("电脑的身份已改变（$seen），需要重新配对", "The computer's identity has changed ($seen); pair again"))
        }
        return RpcException(RemoteErrorCode.OFFLINE, tr("连不上电脑: ${e.message}", "Cannot reach the computer: ${e.message}"))
    }

    /** Connects without trusting anything, to read the computer's host key fingerprint. */
    fun probe(url: String): String {
        val (http, trust) = client(null)
        val request = Request.Builder().url(base(url) + "/api/call").post("{}".toRequestBody(jsonType)).build()
        try { http.newCall(request).execute().close() } catch (_: IOException) {}
        return trust.seen ?: throw RpcException(RemoteErrorCode.OFFLINE, tr("连不上 $url", "Cannot reach $url"))
    }

    /** remote.pair; on success the computer is remembered (not made current). */
    fun pair(url: String, hostFingerprint: String, code: String?): RemoteHost {
        val params = buildJsonObject {
            put("name", hosts.state().deviceName)
            if (!code.isNullOrBlank()) put("code", code)
        }
        val result = post(base(url), hostFingerprint, "remote.pair", params, null).jsonObject
        val name = result["host"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull ?: url
        val host = RemoteHost(hostFingerprint, name, base(url), System.currentTimeMillis())
        hosts.save(host)
        return host
    }

    /**
     * One RPC call to [host]. Streaming results are passed to [emit] frame by
     * frame; the return value is the final result. [callId] lets [cancel] close it.
     */
    fun call(host: RemoteHost, fn: String, params: JsonObject, callId: String?, emit: (RpcEvent) -> Unit): JsonElement {
        val result = post(host.url, host.fingerprint, fn, params, callId, emit)
        hosts.update { s -> s.copy(hosts = s.hosts.map { if (it.fingerprint == host.fingerprint) it.copy(lastSeenAt = System.currentTimeMillis()) else it }) }
        return result
    }

    /** Closing the connection is how agent stops a turn. */
    fun cancel(callId: String) {
        calls.remove(callId)?.cancel()
    }

    private fun post(
        url: String, expected: String, fn: String, params: JsonObject, callId: String?,
        emit: (RpcEvent) -> Unit = {},
    ): JsonElement {
        val (http, trust) = client(expected)
        val body = buildJsonObject {
            put("fn", fn)
            put("params", params)
            callId?.let { put("callId", it) }
            put("uiId", uiId)
        }.toString()
        val call = http.newCall(Request.Builder().url("$url/api/call").post(body.toRequestBody(jsonType)).build())
        callId?.let { calls[it] = call }
        try {
            call.execute().use { response ->
                val type = response.header("Content-Type").orEmpty()
                val source = response.body?.source() ?: throw IOException("empty response")
                if (type.startsWith("text/event-stream")) {
                    var result: JsonElement = JsonNull
                    while (true) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data.isEmpty() || data == "[DONE]") continue
                        val frame = runCatching { JsonCodec.json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                        when (val kind = frame["type"]?.jsonPrimitive?.contentOrNull) {
                            "result" -> result = frame["result"] ?: JsonNull
                            "error" -> throw remoteError(frame)
                            null -> {}
                            else -> emit(RpcEvent(kind, JsonObject(frame - "type" - "callId")))
                        }
                    }
                    return result
                }
                val text = source.readUtf8()
                val value = runCatching { JsonCodec.json.parseToJsonElement(text) }.getOrElse { JsonNull }
                if (!response.isSuccessful) {
                    throw if (value is JsonObject) remoteError(value)
                    else RpcException("internal", "HTTP ${response.code}")
                }
                return value
            }
        } catch (e: IOException) {
            if (call.isCanceled()) throw RpcException("cancelled", tr("已停止", "Stopped"))
            throw failure(e, trust, expected)
        } finally {
            callId?.let { calls.remove(it, call) }
        }
    }

    private fun remoteError(frame: JsonObject) = RpcException(
        frame["code"]?.jsonPrimitive?.contentOrNull ?: "internal",
        frame["error"]?.jsonPrimitive?.contentOrNull ?: "error",
    )

    private fun base(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        return if (trimmed.startsWith("https://")) trimmed else "https://" + trimmed.removePrefix("http://")
    }
}
