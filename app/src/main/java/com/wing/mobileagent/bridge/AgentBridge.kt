package com.wing.mobileagent.bridge

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.WebView
import com.wing.mobileagent.AgentService
import com.wing.mobileagent.config.AppConfig
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.ServingSettings
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.rpc.RpcRequest
import com.wing.mobileagent.runtime.RuntimeHost
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AgentBridge(private val context: Context, private val host: RuntimeHost, private val webView: WebView) {
    private val json = JsonCodec.json
    private val appContext = context.applicationContext

    @JavascriptInterface
    fun call(requestJson: String, callbackId: String) {
        val request = runCatching { json.decodeFromString<RpcRequest>(requestJson) }
            .getOrElse {
                emit(callbackId, RpcEvent("error", buildJsonObject { put("error", it.message ?: "invalid request") }))
                return
            }
        host.scope.launch {
            try {
                val result = host.handle(request) { emit(callbackId, it) }
                emit(callbackId, RpcEvent("result", buildJsonObject { put("result", result) }))
            } catch (e: Exception) {
                Log.e("AgentBridge", "call failed: ${request.fn}", e)
                emit(callbackId, RpcEvent("error", buildJsonObject {
                    put("error", e.message ?: e::class.java.simpleName)
                }))
            }
        }
    }

    @JavascriptInterface
    fun config(): String = buildJsonObject { put("mode", "local") }.toString()

    @JavascriptInterface
    fun servingConfig(): String {
        val settings = ServingSettings(appContext)
        return buildJsonObject {
            put("enabled", settings.enabled)
            put("token", settings.token)
            put("baseUrl", AppConfig.BASE_URL)
        }.toString()
    }

    @JavascriptInterface
    fun setServing(enabled: Boolean, callbackId: String) {
        ServingSettings(appContext).setEnabled(enabled)
        val intent = Intent(appContext, AgentService::class.java)
        if (enabled) {
            appContext.startForegroundService(intent)
            if (context is Activity && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED
            ) {
                Handler(Looper.getMainLooper()).post {
                    context.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
                }
            }
        } else {
            appContext.stopService(intent)
        }
        emit(callbackId, RpcEvent("result", buildJsonObject { put("result", buildJsonObject { put("ok", true) }) }))
    }

    @JavascriptInterface
    fun pickStorageDir(callbackId: String) {
        val activity = context as? com.wing.mobileagent.MainActivity
        if (activity == null) {
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", "无法打开目录选择器") }))
            return
        }
        activity.pickStorageDir { uri ->
            if (uri != null) host.externalStorage.authorize(uri)
            emit(callbackId, RpcEvent("result", buildJsonObject {
                put("result", buildJsonObject { put("ok", uri != null) })
            }))
        }
    }

    @JavascriptInterface
    fun openManageStorageSettings(callbackId: String) {
        val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION).apply {
                data = Uri.parse("package:$appContext.packageName")
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$appContext.packageName")
            }
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { appContext.startActivity(intent) }.isSuccess
        emit(callbackId, RpcEvent("result", buildJsonObject {
            put("result", buildJsonObject {
                put("ok", opened)
                put("authorized", host.deviceStorage.isAuthorized())
            })
        }))
    }

    @JavascriptInterface
    fun importFile(name: String, base64: String, callbackId: String) {
        host.scope.launch {
            val result = runCatching {
                host.importFile(name, Base64.decode(base64, Base64.DEFAULT))
            }
            val event = result.fold(
                onSuccess = {
                    RpcEvent("result", buildJsonObject { put("result", buildJsonObject { put("ok", true) }) })
                },
                onFailure = {
                    RpcEvent("error", buildJsonObject { put("error", it.message ?: "import failed") })
                },
            )
            emit(callbackId, event)
        }
    }

    private fun emit(callbackId: String, event: RpcEvent) {
        val script = "window.__agentEmit(${org.json.JSONObject.quote(callbackId)}, ${event.toJsonObject()})"
        webView.post { webView.evaluateJavascript(script, null) }
    }
}
