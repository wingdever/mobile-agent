package com.wing.mobileagent.bridge

import android.Manifest
import android.app.Activity
import android.content.ClipboardManager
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
import com.wing.mobileagent.config.DeviceLinkSettings
import com.wing.mobileagent.config.JsonCodec
import com.wing.mobileagent.config.ServingSettings
import com.wing.mobileagent.config.SshSettings
import com.wing.mobileagent.config.tr
import com.wing.mobileagent.data.VoiceExporter
import com.wing.mobileagent.devicelink.DeviceLinkTcpServer
import com.wing.mobileagent.devicelink.AndroidPhoneDevice
import com.wing.mobileagent.devicelink.PhoneCommands
import com.wing.mobileagent.rpc.RpcErrorCode
import com.wing.mobileagent.rpc.RpcEvent
import com.wing.mobileagent.rpc.RpcException
import com.wing.mobileagent.rpc.errorPayload
import com.wing.mobileagent.rpc.RpcRequest
import com.wing.mobileagent.rpc.errorCode
import com.wing.mobileagent.remote.RemoteErrorCode
import com.wing.mobileagent.remote.RemoteIdentity
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import com.wing.mobileagent.runtime.RuntimeHost
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import com.wing.mobileagent.core.string
import com.wing.mobileagent.core.int
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

class AgentBridge(private val context: Context, private val host: RuntimeHost, private val webView: WebView) {
    private val json = JsonCodec.json
    private val appContext = context.applicationContext

    @JavascriptInterface
    fun call(requestJson: String, callbackId: String) {
        val request = runCatching { json.decodeFromString<RpcRequest>(requestJson) }
            .getOrElse {
                emit(callbackId, RpcEvent("error", errorPayload(RpcException(RpcErrorCode.INVALID_PARAMS, it.message ?: "invalid request"))))
                return
            }
        host.scope.launch {
            try {
                val result = host.handle(request) { emit(callbackId, it) }
                emit(callbackId, RpcEvent("result", buildJsonObject { put("result", result) }))
            } catch (e: Exception) {
                Log.e("AgentBridge", "call failed: ${request.fn}", e)
                emit(callbackId, RpcEvent("error", errorPayload(e, e::class.java.simpleName)))
            }
        }
    }

    @JavascriptInterface
    fun config(): String = buildJsonObject { put("mode", "local") }.toString()

    @JavascriptInterface
    fun deviceLinkStatus(): String = DeviceLinkTcpServer.status().toString()

    @JavascriptInterface
    fun setDeviceLink(enabled: Boolean, callbackId: String) {
        DeviceLinkSettings(appContext).setEnabled(enabled)
        if (enabled) DeviceLinkTcpServer.ensureStarted(host, host.scope)
        else DeviceLinkTcpServer.current()?.stop()
        emit(callbackId, RpcEvent("result", buildJsonObject {
            put("result", DeviceLinkTcpServer.status())
        }))
    }

    /** Phone access (Settings › ADB): each capability's switch and Android permission. */
    @JavascriptInterface
    fun phoneAccess(): String = host.phone.status().toString()

    /**
     * Turns a phone capability on or off for a desktop agent. Turning one on asks
     * Android for what it needs; the switch stays on either way, and commands
     * are refused until the permission is granted.
     */
    @JavascriptInterface
    fun setPhoneAccess(capability: String, on: Boolean, callbackId: String) {
        val reply = { emit(callbackId, RpcEvent("result", buildJsonObject { put("result", host.phone.status()) })) }
        if (capability !in PhoneCommands.CAPABILITIES) {
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", "unknown capability: $capability") }))
            return
        }
        host.phoneAccess.set(capability, on)
        val needed = AndroidPhoneDevice.PERMISSIONS[capability].orEmpty()
        val activity = context as? com.wing.mobileagent.MainActivity
        if (on && needed.isNotEmpty() && activity != null) {
            Handler(Looper.getMainLooper()).post { activity.requestPhonePermissions(needed) { reply() } }
        } else {
            reply()
        }
    }

    /*
     * Remote: a paired computer's agent as the runtime (ledger/plans/remote-agent.md).
     * The page decides which calls go there (remoteCall) and which stay on the
     * phone (call); the phone's key and the paired list never reach the page
     * beyond names, addresses and fingerprints.
     */
    private fun remoteStateJson(): JsonObject {
        val s = host.remoteHosts.state()
        return buildJsonObject {
            put("deviceName", s.deviceName)
            put("fingerprint", runCatching { RemoteIdentity.fingerprint() }.getOrDefault(""))
            put("current", s.current ?: "")
            put("hosts", buildJsonArray {
                s.hosts.forEach { h ->
                    add(buildJsonObject {
                        put("fingerprint", h.fingerprint)
                        put("name", h.name)
                        put("url", h.url)
                        put("lastSeenAt", h.lastSeenAt)
                    })
                }
            })
        }
    }

    private fun remoteJob(callbackId: String, block: suspend () -> JsonElement) {
        host.scope.launch {
            val event = runCatching { withContext(Dispatchers.IO) { block() } }.fold(
                onSuccess = { RpcEvent("result", buildJsonObject { put("result", it) }) },
                onFailure = { RpcEvent("error", errorPayload(it, it::class.java.simpleName)) },
            )
            emit(callbackId, event)
        }
    }

    @JavascriptInterface
    fun remoteState(): String = remoteStateJson().toString()

    /** One RPC call to the current computer; events stream back like [call]. */
    @JavascriptInterface
    fun remoteCall(requestJson: String, callbackId: String) {
        val request = runCatching { json.decodeFromString<RpcRequest>(requestJson) }.getOrElse {
            emit(callbackId, RpcEvent("error", errorPayload(RpcException(RpcErrorCode.INVALID_PARAMS, it.message ?: "invalid request"))))
            return
        }
        remoteJob(callbackId) {
            val target = host.remoteHosts.current()
                ?: throw RpcException(RemoteErrorCode.OFFLINE, tr("没有选中的电脑", "No computer is selected"))
            host.remote.call(target, request.fn, request.params, request.callId) { emit(callbackId, it) }
        }
    }

    @JavascriptInterface
    fun remoteCancel(callId: String) = host.remote.cancel(callId)

    /** The fingerprint a computer shows, for the user to compare before pairing by hand. */
    @JavascriptInterface
    fun remoteProbe(url: String, callbackId: String) = remoteJob(callbackId) {
        buildJsonObject { put("fingerprint", host.remote.probe(url)) }
    }

    /** remote.pair: [code] from the QR code, or empty to wait for "Allow" on the computer. */
    @JavascriptInterface
    fun remotePair(url: String, hostFingerprint: String, code: String, callbackId: String) = remoteJob(callbackId) {
        val paired = host.remote.pair(url, hostFingerprint, code.ifBlank { null })
        buildJsonObject {
            put("fingerprint", paired.fingerprint)
            put("name", paired.name)
            put("state", remoteStateJson())
        }
    }

    /** Makes a computer (by fingerprint) or, with "", this phone the runtime. */
    @JavascriptInterface
    fun remoteUse(fingerprint: String, callbackId: String) = remoteJob(callbackId) {
        require(fingerprint.isBlank() || host.remoteHosts.find(fingerprint) != null) { tr("没有这台电脑", "No such computer") }
        host.remoteHosts.update { it.copy(current = fingerprint.ifBlank { null }) }
        remoteStateJson()
    }

    /** Asks the computer to drop this phone's key (when reachable), then forgets it here. */
    @JavascriptInterface
    fun remoteForget(fingerprint: String, callbackId: String) = remoteJob(callbackId) {
        val target = host.remoteHosts.find(fingerprint)
        val revoked = target != null && runCatching {
            host.remote.call(target, "remote.revoke", buildJsonObject {
                put("payload", buildJsonObject { put("fingerprint", RemoteIdentity.fingerprint()) })
            }, null) {}
        }.isSuccess
        host.remoteHosts.remove(fingerprint)
        buildJsonObject {
            put("revoked", revoked)
            put("state", remoteStateJson())
        }
    }

    @JavascriptInterface
    fun remoteRename(fingerprint: String, name: String, callbackId: String) = remoteJob(callbackId) {
        val clean = name.trim().take(80)
        require(clean.isNotEmpty()) { tr("名称不能为空", "The name cannot be empty") }
        host.remoteHosts.update { s -> s.copy(hosts = s.hosts.map { if (it.fingerprint == fingerprint) it.copy(name = clean) else it }) }
        remoteStateJson()
    }

    /** The name this phone gives computers when pairing. */
    @JavascriptInterface
    fun remoteSetDeviceName(name: String, callbackId: String) = remoteJob(callbackId) {
        val clean = name.trim().take(80)
        require(clean.isNotEmpty()) { tr("名称不能为空", "The name cannot be empty") }
        host.remoteHosts.update { it.copy(deviceName = clean) }
        remoteStateJson()
    }

    /** Whether a computer answers right now: {online, code?}. */
    @JavascriptInterface
    fun remotePing(fingerprint: String, callbackId: String) = remoteJob(callbackId) {
        val target = host.remoteHosts.find(fingerprint) ?: throw IllegalArgumentException(tr("没有这台电脑", "No such computer"))
        runCatching {
            host.remote.call(target, "control.catalog", buildJsonObject { put("domain", "remote") }, null) {}
        }.fold(
            onSuccess = { buildJsonObject { put("online", true) } },
            onFailure = { buildJsonObject { put("online", false); put("code", errorCode(it)); put("error", it.message ?: "") } },
        )
    }

    /** Scans a QR code with the camera: {text} (empty when cancelled). */
    @JavascriptInterface
    fun remoteScan(callbackId: String) {
        val activity = context as? com.wing.mobileagent.MainActivity
        if (activity == null) {
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", tr("无法打开相机", "Cannot open the camera")) }))
            return
        }
        Handler(Looper.getMainLooper()).post {
            activity.scanQr(tr("扫描电脑上显示的配对二维码", "Scan the pairing code shown on the computer")) { text ->
                emit(callbackId, RpcEvent("result", buildJsonObject { put("result", buildJsonObject { put("text", text.orEmpty()) }) }))
            }
        }
    }

    /*
     * Settings › SSH. On the bridge only (not RPC), like phone access: the HTTP
     * runtime and device-link cannot read the host settings or run commands
     * without the approval the ssh_* tools ask for. Secrets never go back to the page.
     */
    @JavascriptInterface
    fun sshConfig(): String = sshStatus().toString()

    private fun sshStatus(): JsonObject {
        val settings = host.ssh.settings
        val h = settings.host
        return buildJsonObject {
            put("host", h.host)
            put("port", h.port)
            put("user", h.user)
            put("auth", h.auth)
            put("configured", settings.configured)
            put("hasPassword", settings.hasPassword)
            put("publicKey", settings.publicKey ?: "")
            put("fingerprint", host.ssh.fingerprint() ?: "")
        }
    }

    /** {host, port, user, auth, password?}: a missing password keeps the saved one. */
    @JavascriptInterface
    fun saveSsh(configJson: String, callbackId: String) = sshCall(callbackId) {
        val o = json.parseToJsonElement(configJson).jsonObject
        host.ssh.settings.save(
            SshSettings.Host(
                host = o.string("host").orEmpty(),
                port = o.int("port") ?: 22,
                user = o.string("user").orEmpty(),
                auth = o.string("auth") ?: SshSettings.AUTH_KEY,
            ),
            o.string("password"),
        )
        host.ssh.disconnect()
        sshStatus()
    }

    @JavascriptInterface
    fun sshGenerateKey(callbackId: String) = sshCall(callbackId) {
        host.ssh.generateKey()
        sshStatus()
    }

    @JavascriptInterface
    fun sshForgetHostKey(callbackId: String) = sshCall(callbackId) {
        host.ssh.forgetHostKey()
        sshStatus()
    }

    @JavascriptInterface
    fun sshTest(callbackId: String) = sshCall(callbackId) {
        val message = host.ssh.test()
        buildJsonObject {
            put("message", message)
            put("status", sshStatus())
        }
    }

    /** Pasted private key (OpenSSH or PEM, no passphrase): used instead of the generated one. */
    @JavascriptInterface
    fun sshImportKey(privateKey: String, callbackId: String) = sshCall(callbackId) {
        host.ssh.importKey(privateKey)
        sshStatus()
    }

    /*
     * The SSH chat's terminal: one shell kept open in SshClient. Output is
     * pushed to window.__sshShellOutput(text), and __sshShellOutput(null)
     * when the shell ends.
     */
    @JavascriptInterface
    fun sshShellAttach(cols: Int, rows: Int, callbackId: String) = sshCall(callbackId) {
        host.ssh.shellListener = { text ->
            com.wing.mobileagent.devicelink.H5UiBridge.emit(
                "__sshShellOutput", if (text == null) "null" else org.json.JSONObject.quote(text),
            )
        }
        val replay = host.ssh.shellAttach(cols.coerceIn(10, 500), rows.coerceIn(4, 200))
        buildJsonObject {
            put("replay", replay)
            put("target", host.ssh.target())
        }
    }

    @JavascriptInterface
    fun sshShellWrite(data: String) = host.ssh.shellWrite(data)

    @JavascriptInterface
    fun sshShellResize(cols: Int, rows: Int) = host.ssh.shellResize(cols.coerceIn(10, 500), rows.coerceIn(4, 200))

    @JavascriptInterface
    fun sshShellClose() = host.ssh.shellClose()

    private fun sshCall(callbackId: String, block: suspend () -> JsonObject) {
        host.scope.launch {
            val event = runCatching { withContext(Dispatchers.IO) { block() } }.fold(
                onSuccess = { RpcEvent("result", buildJsonObject { put("result", it) }) },
                onFailure = { RpcEvent("error", buildJsonObject { put("error", it.message ?: it::class.java.simpleName) }) },
            )
            emit(callbackId, event)
        }
    }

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
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", tr("无法打开目录选择器", "Cannot open the folder picker")) }))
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
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        }.apply {
            data = Uri.parse("package:${appContext.packageName}")
        }
        val opened = runCatching {
            if (context is Activity) context.startActivity(intent)
            else appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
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

    @JavascriptInterface
    fun recordPermission(): Boolean =
        androidx.core.content.ContextCompat.checkSelfPermission(appContext, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    @JavascriptInterface
    fun startRecording(callbackId: String) {
        val activity = context as? com.wing.mobileagent.MainActivity
        if (activity == null) {
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", tr("无法启动录音", "Cannot start recording")) }))
            return
        }
        activity.requestRecordPermission { granted ->
            if (!granted) {
                emit(callbackId, RpcEvent("error", buildJsonObject {
                    put("error", "permission_denied")
                }))
                return@requestRecordPermission
            }
            val result = runCatching {
                val file = host.voiceStore.newAudioFile()
                pendingAudioPath = file.name
                host.audioRecorder.start(file)
            }
            result.fold(
                onSuccess = { emit(callbackId, RpcEvent("result", buildJsonObject { put("result", buildJsonObject { put("ok", true) }) })) },
                onFailure = { emit(callbackId, RpcEvent("error", buildJsonObject { put("error", it.message ?: tr("启动录音失败", "Recording failed to start")) })) },
            )
        }
    }

    @JavascriptInterface
    fun stopRecording(callbackId: String) {
        val result = host.audioRecorder.stop()
        if (result == null || pendingAudioPath == null) {
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", tr("未在录音", "Not recording")) }))
            return
        }
        emit(callbackId, RpcEvent("result", buildJsonObject {
            put("result", buildJsonObject {
                put("audioPath", pendingAudioPath)
                put("audioMime", result.mime)
                put("durationMs", result.durationMs)
            })
        }))
        pendingAudioPath = null
    }

    /** Hold-to-talk released over "cancel": stop and throw the audio away. */
    @JavascriptInterface
    fun cancelRecording() {
        host.audioRecorder.stop()
        pendingAudioPath?.let { name -> runCatching { host.voiceStore.resolveAudio(name).delete() } }
        pendingAudioPath = null
    }

    @JavascriptInterface
    fun openAppSettings(callbackId: String) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.parse("package:${appContext.packageName}")
        }
        val opened = runCatching {
            if (context is Activity) context.startActivity(intent)
            else appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        emit(callbackId, RpcEvent("result", buildJsonObject {
            put("result", buildJsonObject { put("ok", opened) })
        }))
    }

    /** Settings › About: the installed version. */
    @JavascriptInterface
    fun appInfo(): String {
        val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
        return buildJsonObject {
            put("versionName", info.versionName ?: "")
            put("versionCode", if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong())
        }.toString()
    }

    /** Settings › About: the user guide, in the app's language. */
    @JavascriptInterface
    fun guide(): String {
        val file = tr("docs/app-guide.zh.md", "docs/app-guide.md")
        return appContext.assets.open(file).use { it.readBytes().toString(Charsets.UTF_8) }
    }

    /** Opens an https link in the browser (the WebView itself never navigates away). */
    @JavascriptInterface
    fun openUrl(url: String, callbackId: String) {
        val uri = Uri.parse(url)
        val opened = uri.scheme == "https" && runCatching {
            val intent = Intent(Intent.ACTION_VIEW, uri)
            if (context is Activity) context.startActivity(intent)
            else appContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }.isSuccess
        emit(callbackId, RpcEvent("result", buildJsonObject {
            put("result", buildJsonObject { put("ok", opened) })
        }))
    }

    /** Settings › Font size: scales the page's text (percent of normal). */
    @JavascriptInterface
    fun setTextZoom(percent: Int) {
        webView.post { webView.settings.textZoom = percent.coerceIn(80, 150) }
    }

    @JavascriptInterface
    fun playAudio(audioPath: String, callbackId: String) {
        val result = runCatching {
            val file = host.voiceStore.resolveAudio(audioPath)
            require(file.exists()) { tr("音频文件不存在", "Audio file not found") }
            host.audioPlayer.play(file) { emit(callbackId, RpcEvent("result", buildJsonObject { put("result", buildJsonObject { put("ok", true) }) })) }
        }
        result.onFailure {
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", it.message ?: tr("播放失败", "Playback failed")) }))
        }
    }

    @JavascriptInterface
    fun stopAudio() {
        host.audioPlayer.stop()
    }

    @JavascriptInterface
    fun getClipboard(callbackId: String) {
        Handler(Looper.getMainLooper()).post {
            val text = runCatching {
                val manager = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                manager?.primaryClip?.let { clip ->
                    if (clip.itemCount > 0) clip.getItemAt(0).text?.toString() else null
                }
            }.getOrNull()
            if (text == null) {
                emit(callbackId, RpcEvent("result", buildJsonObject { put("result", buildJsonObject { put("ok", false) }) }))
            } else {
                emit(callbackId, RpcEvent("result", buildJsonObject {
                    put("result", buildJsonObject { put("ok", true); put("text", text) })
                }))
            }
        }
    }

    @JavascriptInterface
    fun exportVoice(idsJson: String, callbackId: String) {
        val activity = context as? com.wing.mobileagent.MainActivity
        if (activity == null) {
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", tr("无法导出", "Cannot export")) }))
            return
        }
        host.scope.launch {
            val ids = runCatching {
                val array = org.json.JSONArray(idsJson)
                (0 until array.length()).map { array.getLong(it) }
            }.getOrDefault(emptyList())
            val result = runCatching { host.voiceExporter.export(ids) }
            result.fold(
                onSuccess = { export ->
                    activity.exportVoice(export.file, export.name) { uri ->
                        if (uri == null) {
                            emit(callbackId, RpcEvent("result", buildJsonObject {
                                put("result", buildJsonObject { put("ok", false); put("cancelled", true) })
                            }))
                        } else {
                            val written = runCatching {
                                appContext.contentResolver.openOutputStream(uri)?.use { out ->
                                    export.file.inputStream().use { it.copyTo(out) }
                                } != null
                            }.getOrDefault(false)
                            export.file.delete()
                            if (written) {
                                emit(callbackId, RpcEvent("result", buildJsonObject {
                                    put("result", buildJsonObject { put("ok", true); put("name", export.name) })
                                }))
                            } else {
                                emit(callbackId, RpcEvent("error", buildJsonObject { put("error", tr("写入导出文件失败", "Writing the export failed")) }))
                            }
                        }
                    }
                },
                onFailure = { emit(callbackId, RpcEvent("error", buildJsonObject { put("error", it.message ?: tr("生成导出文件失败", "Creating the export failed")) })) },
            )
        }
    }

    private var pendingAudioPath: String? = null

    private fun emit(callbackId: String, event: RpcEvent) {
        val script = "window.__agentEmit(${org.json.JSONObject.quote(callbackId)}, ${event.toJsonObject()})"
        webView.post { webView.evaluateJavascript(script, null) }
    }
}
