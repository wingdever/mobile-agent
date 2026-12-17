package com.wing.mobileagent.devicelink

import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeout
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

    suspend fun tree(): String {
        val script = "__deviceUiTreeResult = window.__deviceUiTree ? window.__deviceUiTree() : JSON.stringify({ui:{},enabled:false}); __deviceUiTreeResult;"
        return eval(script)
    }

    suspend fun act(nodeId: String, action: String, value: String?): String {
        val args = JSONObject().apply {
            put("nodeId", nodeId)
            put("action", action)
            if (value != null) put("value", value)
        }.toString()
        val script = "JSON.stringify((function(){try{" +
            "var a=${JSONObject.quote(args)}; var p=JSON.parse(a);" +
            "return JSON.parse(window.__deviceUiAct(p.nodeId,p.action,p.value));" +
            "}catch(e){return {error:String(e.message||e)};}})())"
        return eval(script)
    }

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
