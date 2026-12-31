package com.wing.mobileagent.remote

import com.wing.mobileagent.config.CodebuddySettings
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.tr
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.URI
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/**
 * Trusts exactly the server certificate public key pinned at first connect.
 * With no expected pin it trusts anything only long enough to read the
 * fingerprint (connect probe); nothing carrying the token is sent unpinned.
 */
private class CodebuddyTrustManager(private val expected: String?) : X509TrustManager {
    @Volatile var seen: String? = null

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String?) {
        val fp = fingerprintOf(chain.first().publicKey.encoded)
        seen = fp
        if (expected != null && fp != expected) throw CertificateException("server key $fp is not the pinned one")
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

/**
 * HTTPS client for the remote codebuddy-service console API. The token is
 * stored sealed in [CodebuddySettings] and only ever sent over a connection
 * pinned to the remembered server certificate key.
 */
class CodebuddyClient(private val settings: CodebuddySettings) {
    private data class PinnedClient(val http: OkHttpClient, val trust: CodebuddyTrustManager)

    private val jsonType = "application/json; charset=utf-8".toMediaType()
    private val clients = ConcurrentHashMap<String, PinnedClient>()
    @Volatile private var subGeneration = 0
    @Volatile private var subCall: Call? = null
    @Volatile private var subThread: Thread? = null

    private fun newClient(expected: String?): PinnedClient {
        val trust = CodebuddyTrustManager(expected)
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        val http = OkHttpClient.Builder()
            .sslSocketFactory(ssl.socketFactory, trust)
            .hostnameVerifier { _, _ -> true } // identity is the pinned key, not a name
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(0, TimeUnit.SECONDS)
            .build()
        return PinnedClient(http, trust)
    }

    private fun pinned(expected: String): PinnedClient =
        clients.getOrPut(expected) { newClient(expected) }

    private fun normalize(url: String): String {
        val trimmed = url.trim().trimEnd('/')
        require(trimmed.isNotEmpty()) { tr("请填写服务地址", "Enter the service address") }
        val withScheme = if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
        require(withScheme.startsWith("https://")) { tr("只支持 HTTPS 服务地址", "Only HTTPS addresses are supported") }
        return withScheme
    }

    private fun failure(e: Throwable, trust: CodebuddyTrustManager, expected: String?): Exception {
        val seen = trust.seen
        return if (expected != null && seen != null && seen != expected) {
            IllegalStateException(tr("服务器证书已变化（$seen），需要重新连接", "The server certificate changed ($seen); connect again"))
        } else {
            IllegalStateException(tr("连不上 CodeBuddy 服务: ${e.message}", "Cannot reach CodeBuddy service: ${e.message}"))
        }
    }

    fun state(): JsonObject = buildJsonObject {
        put("configured", settings.configured)
        if (settings.url.isNotBlank()) put("url", settings.url)
        if (settings.fingerprint.isNotBlank()) put("fingerprint", settings.fingerprint)
    }

    /** Probe the certificate, verify the token against /api/status, then save. */
    fun connect(url: String, token: String): JsonObject {
        val base = normalize(url)
        val trimmedToken = token.trim()
        require(trimmedToken.isNotEmpty()) { tr("请填写服务令牌", "Enter the service token") }

        val probe = newClient(null)
        try {
            probe.http.newCall(Request.Builder().url("$base/api/auth").get().build()).execute().close()
        } catch (e: IOException) {
            throw failure(e, probe.trust, null)
        }
        val fp = probe.trust.seen ?: throw IllegalStateException(tr("没有读到服务器证书", "No server certificate seen"))
        val target = newClient(fp)
        val status = executeJson(base, fp, "GET", "/api/status", null, trimmedToken, target)
        settings.save(base, fp, trimmedToken)
        return buildJsonObject {
            put("url", base)
            put("fingerprint", fp)
            put("status", status)
        }
    }

    fun forget() {
        stopSubscription()
        settings.clear()
        clients.clear()
    }

    fun request(method: String, path: String, body: String?): String {
        require(settings.configured) { tr("尚未连接 CodeBuddy 服务", "CodeBuddy service is not connected") }
        require(path.startsWith("/")) { "path must start with /" }
        val token = settings.token() ?: throw IllegalStateException(tr("服务令牌不可用", "Token unavailable"))
        val base = settings.url
        val expected = settings.fingerprint
        return try {
            val (http, trust) = pinned(expected)
            val call = http.newCall(buildRequest(base + path, method, body, token, false))
            call.execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = runCatching {
                        JsonCodec.json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    throw IllegalStateException(message ?: "HTTP ${response.code}")
                }
                text
            }
        } catch (e: IOException) {
            throw failure(e, pinned(expected).trust, expected)
        }
    }

    private fun buildRequest(url: String, method: String, body: String?, token: String?, sse: Boolean): Request {
        val builder = Request.Builder().url(url)
        token?.let { builder.header("Authorization", "Bearer $it") }
        builder.header("Accept", if (sse) "text/event-stream" else "application/json")
        val methodName = method.uppercase()
        when (methodName) {
            "GET" -> builder.get()
            "DELETE" -> builder.delete()
            else -> builder.method(methodName, (body ?: "").toRequestBody(jsonType))
        }
        return builder.build()
    }

    private fun executeJson(
        base: String, expected: String, method: String, path: String, body: String?, token: String, client: PinnedClient,
    ): kotlinx.serialization.json.JsonElement {
        val request = buildRequest(base + path, method, body, token, false)
        try {
            client.http.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    val message = runCatching {
                        JsonCodec.json.parseToJsonElement(text).jsonObject["error"]?.jsonPrimitive?.contentOrNull
                    }.getOrNull()
                    throw IllegalStateException(
                        if (response.code == 401) tr("服务令牌不正确", "Service token is wrong")
                        else message ?: "HTTP ${response.code}",
                    )
                }
                return JsonCodec.json.parseToJsonElement(if (text.isBlank()) "null" else text)
            }
        } catch (e: IOException) {
            throw failure(e, client.trust, expected)
        }
    }

    /** Open the report/chat SSE stream; frames are pushed through [onFrame] until stopped. */
    fun subscribe(since: Int, onFrame: (JsonObject) -> Unit) {
        stopSubscription()
        if (!settings.configured) return
        val generation = ++subGeneration
        var cursor = since
        val thread = Thread {
            while (generation == subGeneration && !Thread.currentThread().isInterrupted) {
                val base = settings.url
                val expected = settings.fingerprint
                val token = settings.token() ?: break
                val client = pinned(expected)
                val call = client.http.newCall(
                    buildRequest("$base/assignments/subscribe?since=$cursor", "GET", null, token, true),
                )
                subCall = call
                try {
                    call.execute().use { response ->
                        if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
                        onFrame(buildJsonObject { put("type", "sse_state"); put("state", "connected") })
                        val source = response.body?.source() ?: return@use
                        while (generation == subGeneration && !Thread.currentThread().isInterrupted) {
                            val line = source.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val raw = line.removePrefix("data:").trim()
                            if (raw.isEmpty() || raw == "[DONE]") continue
                            val frame = runCatching { JsonCodec.json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: continue
                            val type = frame["type"]?.jsonPrimitive?.contentOrNull
                            val seq = frame["seq"]?.jsonPrimitive?.intOrNull
                            if (type == "report" && seq != null && seq > cursor) cursor = seq
                            onFrame(frame)
                        }
                    }
                } catch (e: Exception) {
                    if (generation != subGeneration || Thread.currentThread().isInterrupted) break
                    onFrame(buildJsonObject {
                        put("type", "sse_state")
                        put("state", "offline")
                        put("error", e.message ?: "error")
                    })
                    if (client.trust.seen != null && client.trust.seen != expected) break
                    try { Thread.sleep(2000) } catch (_: InterruptedException) { break }
                }
            }
        }
        thread.isDaemon = true
        subThread = thread
        thread.start()
    }

    fun stopSubscription() {
        subGeneration++
        subCall?.cancel()
        subCall = null
        subThread?.interrupt()
        subThread = null
    }

    /** Base URL for display; kept for callers that only have the client. */
    fun baseUrl(): String = settings.url
}
