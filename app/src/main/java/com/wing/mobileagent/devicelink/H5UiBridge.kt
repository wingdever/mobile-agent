package com.wing.mobileagent.devicelink

import android.webkit.WebView
import com.wing.mobileagent.config.JsonCodec
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonPrimitive
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicReference

/**
 * Bridge from device-link commands to the app's own H5 DOM. Calls JS functions
 * injected by device-ui.js via evaluateJavascript. No accessibility permission.
 */
object H5UiBridge {
    private val webViewRef = AtomicReference<WebView?>(null)

    fun register(webView: WebView) { webViewRef.set(webView) }
    fun unregister(webView: WebView) { webViewRef.compareAndSet(webView, null) }
    fun isReady(): Boolean = webViewRef.get() != null

    /** Push a fire-and-forget event to a global H5 subscriber. */
    fun emit(globalFn: String, payload: String) {
        val webView = webViewRef.get() ?: return
        webView.post {
            webView.evaluateJavascript("window.$globalFn && window.$globalFn($payload)", null)
        }
    }

    /** [allowProtected]: list actions on protected nodes too (device-link with the user's switch on). */
    suspend fun tree(bounds: Boolean = false, audit: Boolean = false, allowProtected: Boolean = false): String {
        val opts = JSONObject.quote(JSONObject().put("bounds", bounds).put("audit", audit).put("allowProtected", allowProtected).toString())
        val script = "window.__deviceUiTree ? window.__deviceUiTree($opts) : JSON.stringify({ui:{},enabled:false})"
        return eval(script)
    }

    /** [allowProtected]: device-link with the user's "press protected controls" switch on; never the in-app assistant. */
    suspend fun act(nodeId: String, action: String, value: String?, allowProtected: Boolean = false): String {
        val args = JSONObject().apply {
            put("nodeId", nodeId)
            put("action", action)
            if (value != null) put("value", value)
            put("allowProtected", allowProtected)
        }.toString()
        val script = "JSON.stringify((function(){try{" +
            "var a=${JSONObject.quote(args)}; var p=JSON.parse(a);" +
            "return JSON.parse(window.__deviceUiAct(p.nodeId,p.action,p.value,p.allowProtected===true));" +
            "}catch(e){return {error:String(e.message||e)};}})())"
        return eval(script)
    }

    /** One node's whole text (device.ui.text); `{error}` when refused. */
    suspend fun text(nodeId: String, maxChars: Int?): String {
        val args = JSONObject().apply {
            put("nodeId", nodeId)
            if (maxChars != null) put("maxChars", maxChars)
        }.toString()
        val script = "JSON.stringify((function(){try{" +
            "var p=JSON.parse(${JSONObject.quote(args)});" +
            "if(!window.__deviceUiText) return {error:'H5 page not ready'};" +
            "return JSON.parse(window.__deviceUiText(p.nodeId,p.maxChars));" +
            "}catch(e){return {error:String(e.message||e)};}})())"
        return eval(script)
    }

    /** The tree after an action: [settled] is false when the wait ran out first. */
    data class Settled(val settled: Boolean, val tree: String)

    /**
     * Run one semantic action, then wait for the UI to settle: not busy and two
     * consecutive samples identical, up to [waitMs]. Shared by device-link and
     * the in-app ui.* tools. A refused action throws with the page's message.
     */
    suspend fun actAndSettle(nodeId: String, action: String, value: String?, waitMs: Long, allowProtected: Boolean = false): Settled {
        val parsed = JsonCodec.json.parseToJsonElement(act(nodeId, action, value, allowProtected)) as? JsonObject
            ?: throw IllegalStateException("bad act reply")
        parsed["error"]?.let { throw IllegalStateException(it.jsonPrimitive.content) }
        val deadline = System.currentTimeMillis() + waitMs.coerceIn(0L, WAIT_MAX_MS)
        var previous: String? = null
        while (true) {
            delay(SAMPLE_MS)
            val latest = tree(false, allowProtected = allowProtected)
            val busy = ((JsonCodec.json.parseToJsonElement(latest) as? JsonObject)
                ?.get("screen") as? JsonObject)?.get("busy")?.jsonPrimitive?.booleanOrNull == true
            if (!busy && latest == previous) return Settled(true, latest)
            previous = latest
            if (System.currentTimeMillis() >= deadline) return Settled(false, latest)
        }
    }

    const val SAMPLE_MS = 150L
    const val WAIT_DEFAULT_MS = 2000L
    const val WAIT_MAX_MS = 60000L

    private suspend fun eval(script: String): String = withTimeout(5000) {
        val deferred = CompletableDeferred<String>()
        val webView = webViewRef.get() ?: throw IllegalStateException("H5 webview not ready")
        webView.post {
            webView.evaluateJavascript(script) { result -> deferred.complete(result ?: "null") }
        }
        val raw = deferred.await()
        unquote(raw)
    }

    // evaluateJavascript returns a JSON-encoded string (e.g. "\"{...}\"").
    private fun unquote(raw: String): String {
        if (raw == "null") return "{}"
        return try {
            val decoded = org.json.JSONTokener(raw).nextValue()
            if (decoded is String) decoded else raw
        } catch (_: Exception) { raw }
    }
}
