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
import com.wing.mobileagent.remote.Approval
import com.wing.mobileagent.remote.RemoteErrorCode
import com.wing.mobileagent.remote.RemoteIdentity
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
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

    init {
        // Talk in real time (RelayWatch): tell the page which conversation changed.
        host.talkListener = { key ->
            val script = "window.__talkChanged && window.__talkChanged(${org.json.JSONObject.quote(key)})"
            webView.post { webView.evaluateJavascript(script, null) }
        }
    }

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
    fun deviceLinkStatus(): String = deviceLinkStatusJson().toString()

    /* Features (Settings › Features): what the user turned off is hidden and idle. */

    /** {remote, people, ssh, adb, serving, files}: which optional features are on. */
    @JavascriptInterface
    fun featuresGet(): String = host.features.json().toString()

    /**
     * Turns features on or off ([json]: some of the names, as booleans) and
     * starts or stops what runs for them; the new state.
     */
    @JavascriptInterface
    fun featuresSet(json: String, callbackId: String) = identityJob(callbackId) {
        val changed = host.features.update(Json.parseToJsonElement(json).jsonObject)
        val f = com.wing.mobileagent.config.Features
        for (name in changed) {
            val on = host.features.on(name)
            when (name) {
                f.PEOPLE -> if (on) {
                    if (host.foreground) host.relayWatch.start()
                    if (host.notifySettings.enabled) com.wing.mobileagent.notify.TalkJobService.schedule(appContext)
                } else {
                    host.relayWatch.stop()
                    com.wing.mobileagent.notify.TalkJobService.cancel(appContext)
                }
                f.ADB -> if (on) {
                    if (host.deviceLinkSettings.enabled) DeviceLinkTcpServer.ensureStarted(host, host.scope)
                } else {
                    DeviceLinkTcpServer.current()?.stop()
                }
                f.SERVING -> {
                    val intent = Intent(appContext, AgentService::class.java)
                    if (on && ServingSettings(appContext).enabled) appContext.startForegroundService(intent)
                    if (!on) appContext.stopService(intent)
                }
                // Back to this phone, so no chat keeps going to a computer the user hid.
                f.REMOTE -> if (!on) host.remoteHosts.update { it.copy(current = null) }
            }
        }
        host.features.json()
    }

    private fun deviceLinkStatusJson() =
        JsonObject(DeviceLinkTcpServer.status() + ("pressProtected" to JsonPrimitive(host.deviceLinkSettings.pressProtected)))

    /** Lets (or stops) a desktop on device-link press protected controls; only while device-link is on. */
    @JavascriptInterface
    fun setDeviceLinkPressProtected(enabled: Boolean, callbackId: String) {
        host.deviceLinkSettings.setPressProtected(enabled)
        emit(callbackId, RpcEvent("result", buildJsonObject { put("result", deviceLinkStatusJson()) }))
    }

    @JavascriptInterface
    fun setDeviceLink(enabled: Boolean, callbackId: String) {
        host.deviceLinkSettings.setEnabled(enabled)
        if (enabled) DeviceLinkTcpServer.ensureStarted(host, host.scope)
        else DeviceLinkTcpServer.current()?.stop()
        emit(callbackId, RpcEvent("result", buildJsonObject {
            put("result", deviceLinkStatusJson())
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

    /** One RPC call to the conversation's computer; events stream back like [call]. */
    @JavascriptInterface
    fun remoteCall(requestJson: String, callbackId: String) = remoteCallOn(requestJson, "", callbackId)

    /** One RPC call to [fingerprint], or the current computer when blank. */
    @JavascriptInterface
    fun remoteCallOn(requestJson: String, fingerprint: String, callbackId: String) {
        val request = runCatching { json.decodeFromString<RpcRequest>(requestJson) }.getOrElse {
            emit(callbackId, RpcEvent("error", errorPayload(RpcException(RpcErrorCode.INVALID_PARAMS, it.message ?: "invalid request"))))
            return
        }
        remoteJob(callbackId) {
            val target = (if (fingerprint.isBlank()) host.remoteHosts.current() else host.remoteHosts.find(fingerprint))
                ?: throw RpcException(RemoteErrorCode.OFFLINE, if (fingerprint.isBlank()) tr("没有选中的电脑", "No computer is selected") else tr("没有这台电脑", "No such computer"))
            host.remote.call(target, request.fn, request.params, request.callId) { emit(callbackId, it) }
        }
    }

    @JavascriptInterface
    fun remoteCancel(callId: String) = host.remote.cancel(callId)

    /* ---- Settings › CodeBuddy: remote codebuddy-service console ---- */

    @JavascriptInterface
    fun codebuddyState(): String = host.codebuddy.state().toString()

    @JavascriptInterface
    fun codebuddyConnect(url: String, token: String, callbackId: String) = codebuddyJob(callbackId) {
        host.codebuddy.connect(url, token)
    }

    @JavascriptInterface
    fun codebuddyForget(callbackId: String) = codebuddyJob(callbackId) {
        host.codebuddy.forget()
        buildJsonObject { put("ok", true) }
    }

    @JavascriptInterface
    fun codebuddyRequest(path: String, method: String, body: String, callbackId: String) = codebuddyJob(callbackId) {
        val text = host.codebuddy.request(method.ifBlank { "GET" }, path, body.takeIf { it.isNotBlank() })
        if (text.isBlank()) JsonNull else JsonCodec.json.parseToJsonElement(text)
    }

    /** Sign a sysmgr proposal decision (approve / reject) with the remote-access device key. */
    @JavascriptInterface
    fun approvalSign(
        proposalId: String,
        action: String,
        argsJson: String,
        choice: String,
        expires: String,
        callbackId: String,
    ) = codebuddyJob(callbackId) {
        val id = proposalId.toLongOrNull() ?: throw IllegalArgumentException("bad proposal id")
        val exp = expires.toLongOrNull() ?: throw IllegalArgumentException("bad expires")
        Approval.signWithArgsJson(id, action, argsJson.ifBlank { "{}" }, choice, exp)
    }

    @JavascriptInterface
    fun codebuddySubscribe(since: Int) {
        host.codebuddy.subscribe(since) { frame ->
            val script = "window.__codebuddyEvent && window.__codebuddyEvent(${org.json.JSONObject.quote(frame.toString())})"
            webView.post { webView.evaluateJavascript(script, null) }
        }
    }

    @JavascriptInterface
    fun codebuddyUnsubscribe() = host.codebuddy.stopSubscription()

    private fun codebuddyJob(callbackId: String, block: suspend () -> JsonElement) {
        host.scope.launch {
            val event = runCatching { withContext(Dispatchers.IO) { block() } }.fold(
                onSuccess = { RpcEvent("result", buildJsonObject { put("result", it) }) },
                onFailure = { RpcEvent("error", buildJsonObject { put("error", it.message ?: it::class.java.simpleName) }) },
            )
            emit(callbackId, event)
        }
    }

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

    /*
     * Settings › Identity (ledger/plans/user-identity-trust.md §2). On the
     * bridge only, like SSH: the HTTP runtime, device-link and the agents
     * cannot create, sign with, export or remove the identity. The private key
     * leaves the app only as the key file the user saves.
     */
    @JavascriptInterface
    fun identityState(): String = identityStateJson().toString()

    private fun identityStateJson(): JsonObject {
        val store = host.identity
        val card = runCatching { store.card }.getOrNull()
        return buildJsonObject {
            put("exists", card != null)
            put("secureLock", store.secureLock)
            if (card == null) return@buildJsonObject
            put("id", store.id.orEmpty())
            put("nickname", store.nickname.orEmpty())
            put("protected", store.protected)
            put("keyLost", store.keyLost)
            val cardText = com.wing.mobileagent.trust.CanonicalJson.encode(card)
            put("card", cardText)
            put("qr", runCatching { com.wing.mobileagent.trust.QrSvg.of(cardText) }.getOrDefault(""))
            put("proofs", JsonArray(store.proofs))
        }
    }

    /*
     * GitHub account proofs (ledger/plans/user-identity-trust.md §5). Manual
     * publishing: the app signs the proof, the user pastes it into a public
     * gist and gives back the link, which is checked before it is kept.
     */
    private val github by lazy { com.wing.mobileagent.trust.GithubProof() }

    /** Looks up [account] on GitHub and signs a proof for it: {text, account, accountId}. */
    @JavascriptInterface
    fun identityProofDraft(account: String, callbackId: String) = identityJob(callbackId) {
        val (login, accountId) = github.user(account)
        val text = host.identity.draftProof(login, accountId)
        buildJsonObject {
            put("text", text)
            put("account", login)
            put("accountId", accountId)
        }
    }

    /** Checks the gist at [url] holds my proof, then keeps it. */
    @JavascriptInterface
    fun identityProofCheck(url: String, callbackId: String) = identityJob(callbackId) {
        val found = github.gist(url)
        host.identity.addProof(found)
        buildJsonObject {
            put("account", found.account)
            put("state", identityStateJson())
        }
    }

    @JavascriptInterface
    fun identityProofRemove(accountId: String, callbackId: String) = identityJob(callbackId) {
        host.identity.removeProof(accountId.toLong())
        buildJsonObject { put("state", identityStateJson()) }
    }

    @JavascriptInterface
    fun identityCreate(nickname: String, callbackId: String) = identityJob(callbackId) {
        host.identity.create(nickname)
        buildJsonObject { put("state", identityStateJson()) }
    }

    /** The identity from a key file's text ([passphrase] empty when it has none). */
    @JavascriptInterface
    fun identityImport(keyFile: String, passphrase: String, nickname: String, callbackId: String) = identityJob(callbackId) {
        host.identity.import(keyFile, passphrase.ifEmpty { null }, nickname)
        buildJsonObject { put("state", identityStateJson()) }
    }

    @JavascriptInterface
    fun identityRename(nickname: String, callbackId: String) = identityJob(callbackId) {
        host.identity.rename(nickname)
        buildJsonObject { put("state", identityStateJson()) }
    }

    /** Saves the key file where the user picks ([passphrase] empty for none): {saved, name}. */
    @JavascriptInterface
    fun identityExport(passphrase: String, callbackId: String) {
        val activity = context as? com.wing.mobileagent.MainActivity
        if (activity == null) {
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", tr("无法保存文件", "Cannot save the file")) }))
            return
        }
        identityJob(callbackId) {
            val text = host.identity.exportKey(passphrase.ifEmpty { null })
            val name = "identity-" + (host.identity.nickname ?: "key").replace(Regex("[^\\p{L}\\p{N}_-]+"), "_").take(30) + ".pem"
            val uri = kotlinx.coroutines.suspendCancellableCoroutine<android.net.Uri?> { cont ->
                Handler(Looper.getMainLooper()).post { activity.saveKeyFile(name) { if (cont.isActive) cont.resumeWith(Result.success(it)) } }
            }
            if (uri != null) {
                appContext.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                    ?: error(tr("写入文件失败", "Writing the file failed"))
            }
            buildJsonObject {
                put("saved", uri != null)
                put("name", name)
            }
        }
    }

    @JavascriptInterface
    fun identityRemove(callbackId: String) = identityJob(callbackId) {
        host.trust.forgetMine() // before the id is gone
        host.directChat.forgetAll()
        host.groups.forgetAll()
        host.publicProfile.forgetAll()
        host.relayPrefs.edit().remove("public").commit()
        host.relay.forgetAll()
        host.identity.remove()
        buildJsonObject { put("state", identityStateJson()) }
    }

    /*
     * Contacts (ledger/plans/user-identity-trust.md §4). On the bridge only,
     * like the identity: who you know and whom you marked verified is not for
     * the HTTP runtime, device-link or the agents to read or change.
     */
    @JavascriptInterface
    fun contactList(callbackId: String) = identityJob(callbackId) {
        buildJsonObject { put("contacts", JsonArray(host.contacts.list().map { contactJson(it, false) })) }
    }

    @JavascriptInterface
    fun contactGet(id: String, callbackId: String) = identityJob(callbackId) {
        val contact = host.contacts.get(id) ?: throw IllegalArgumentException(tr("没有这个联系人", "No such contact"))
        buildJsonObject { put("contact", contactJson(contact, true)) }
    }

    /** Signs my trust in contact [id] (§6): level -1, 0 (withdraw), 1 or 2. */
    @JavascriptInterface
    fun contactRely(id: String, level: Int, callbackId: String) = identityJob(callbackId) {
        if (level !in -1..2) throw IllegalArgumentException("level: $level")
        host.contacts.get(id) ?: throw IllegalArgumentException(tr("没有这个联系人", "No such contact"))
        host.trust.sign("rely", id, level)
        buildJsonObject { put("contact", contactJson(host.contacts.get(id)!!, true)) }
    }

    /** My own note about why I trust contact [id]; only on this phone. */
    @JavascriptInterface
    fun contactTrustNote(id: String, note: String, callbackId: String) = identityJob(callbackId) {
        host.trust.setNote("rely", id, note) ?: throw IllegalArgumentException(tr("先选择信赖程度", "Choose a trust level first"))
        buildJsonObject { put("contact", contactJson(host.contacts.get(id)!!, true)) }
    }

    /** A card's or a statement bundle's text, pasted: the sender is taken as not verified. */
    @JavascriptInterface
    fun contactAdd(cardText: String, callbackId: String) = identityJob(callbackId) {
        when {
            host.relay.isSealed(cardText) -> host.relay.accept(cardText).let { accepted ->
                contactAdded(accepted.added).let { JsonObject(it + ("connected" to JsonPrimitive(true)) + ("replied" to JsonPrimitive(accepted.replied))) }
            }
            com.wing.mobileagent.trust.Bundle.isBundle(cardText) -> bundleImported(host.exchange.import(cardText))
            com.wing.mobileagent.trust.PublicDoc.parseAddress(cardText) != null -> {
                val address = com.wing.mobileagent.trust.PublicDoc.parseAddress(cardText)!!
                if (address.type == com.wing.mobileagent.trust.PublicDoc.GROUP_ADDRESS) {
                    buildJsonObject { put("group", groupJson(host.groups.follow(address))) }.also { watchChanged() }
                } else {
                    bundleImported(host.publicProfile.follow(address))
                }
            }
            else -> contactAdded(host.contacts.add(cardText, "none"))
        }
    }

    /*
     * Relay (ledger/plans/relay.md). On the bridge only: queue keys and who
     * is connected are not for the HTTP runtime, device-link or the agents.
     */
    @JavascriptInterface
    fun relayGet(): String = buildJsonObject { host.relayPrefs.getString("url", null)?.let { put("url", it) } }.toString()

    /** My relay's /v1/info now: {url, info}; {} without a relay. */
    @JavascriptInterface
    fun relayInfo(callbackId: String) = identityJob(callbackId) {
        val base = host.relayPrefs.getString("url", null) ?: return@identityJob buildJsonObject { }
        val info = com.wing.mobileagent.trust.RelayClient().info(base)
        keepDefaultGroup(info)
        buildJsonObject {
            put("url", base)
            put("info", info)
        }
    }

    /** Checks [url] answers as a relay, then keeps it ("" clears it): {url, info}. */
    @JavascriptInterface
    fun relaySet(url: String, callbackId: String) = identityJob(callbackId) {
        if (url.isBlank()) {
            host.relayPrefs.edit().remove("url").commit()
            return@identityJob buildJsonObject { }
        }
        val base = com.wing.mobileagent.trust.RelayClient.base(url)
        val info = com.wing.mobileagent.trust.RelayClient().info(base)
        if (info["version"] == null) throw IllegalArgumentException(tr("这个地址不像中继", "That address does not look like a relay"))
        host.relayPrefs.edit().putString("url", base).commit()
        keepDefaultGroup(info)
        watchChanged()
        buildJsonObject {
            put("url", base)
            put("info", info)
        }
    }

    /** A sealed connection offer for contact [id]: {text}. */
    @JavascriptInterface
    fun contactConnect(id: String, callbackId: String) = identityJob(callbackId) {
        val text = host.relay.offer(id)
        buildJsonObject {
            put("text", text)
            put("contact", contactJson(host.contacts.get(id)!!, true))
        }
    }

    /** Fetches from the relay and sends my bundle where it changed: {received, sent, failed, errors}. */
    @JavascriptInterface
    fun relaySync(callbackId: String) = identityJob(callbackId) {
        val r = host.relay.sync()
        val errors = r.errors.toMutableList()
        var sent = r.sent
        if (host.relayPrefs.getBoolean("public", false)) {
            runCatching { if (host.publicProfile.publish()) sent++ }.onFailure { errors += tr("公开资料：", "Public profile: ") + it.message }
        }
        val profiles = host.publicProfile.refresh(errors)
        buildJsonObject {
            put("received", r.received + profiles)
            put("sent", sent)
            put("failed", r.failed)
            put("errors", JsonArray(errors.take(5).map { JsonPrimitive(it) }))
        }
    }

    /* Public profile (ledger/plans/relay.md §6.1). */

    /** {on, address?}: whether my profile is published, and the address to share. */
    @JavascriptInterface
    fun publicGet(callbackId: String) = identityJob(callbackId) {
        buildJsonObject {
            put("on", host.relayPrefs.getBoolean("public", false))
            host.publicProfile.address()?.let { put("address", it.text()) }
        }
    }

    /** Publishes my card and shared statements in a public slot on my relay, or takes them down. */
    @JavascriptInterface
    fun publicSet(on: Boolean, callbackId: String) = identityJob(callbackId) {
        if (on) {
            host.publicProfile.publish(force = true)
            host.relayPrefs.edit().putBoolean("public", true).commit()
        } else {
            host.relayPrefs.edit().putBoolean("public", false).commit()
            host.publicProfile.unpublish()
        }
        buildJsonObject {
            put("on", on)
            host.publicProfile.address()?.let { put("address", it.text()) }
        }
    }

    /* Public groups (§6.2). */

    @JavascriptInterface
    fun groupList(callbackId: String) = identityJob(callbackId) {
        buildJsonObject { put("groups", JsonArray(host.groups.list().map { groupJson(it) })) }
    }

    /** A group with its latest posts, and for the owner its members and requests; marks it read. */
    @JavascriptInterface
    fun groupGet(slotId: String, callbackId: String) = identityJob(callbackId) {
        val g = host.groups.get(slotId)
        host.groups.markRead(slotId)
        host.talkNotifier.cancel("group:$slotId")
        groupFull(g)
    }

    @JavascriptInterface
    fun groupCreate(name: String, about: String, open: Boolean, callbackId: String) = identityJob(callbackId) {
        groupFull(host.groups.create(name, about, open)).also { watchChanged() }
    }

    /** The relay's default group (§6.2.1), followed: {group}, or {} when my relay has none. */
    @JavascriptInterface
    fun groupDefault(callbackId: String) = identityJob(callbackId) {
        val url = host.relayPrefs.getString("url", null) ?: throw IllegalStateException(tr("先在设置 › 中继填写你的中继地址", "Set your relay first in Settings › Relay"))
        val info = com.wing.mobileagent.trust.RelayClient().info(url)
        val slotId = ((info["defaultGroup"] as? JsonObject)?.get("slotId") as? JsonPrimitive)?.content
            ?: return@identityJob buildJsonObject { }
        val g = host.groups.follow(com.wing.mobileagent.trust.PublicDoc.Address(com.wing.mobileagent.trust.PublicDoc.GROUP_ADDRESS, url, slotId))
        runCatching { host.groups.refresh(g.slotId) }
        watchChanged()
        buildJsonObject { put("group", groupJson(host.groups.get(g.slotId))) }
    }

    /** Fetches new posts ([slotId] empty: every group), after a relay sync so join answers arrive: {received, errors}. */
    @JavascriptInterface
    fun groupRefresh(slotId: String, callbackId: String) = identityJob(callbackId) {
        val errors = mutableListOf<String>()
        if (host.relayPrefs.getString("url", null) != null) runCatching { errors += host.relay.sync().errors }
        val n = if (slotId.isEmpty()) host.groups.refreshAll(errors) else host.groups.refresh(slotId)
        buildJsonObject {
            put("received", n)
            put("errors", JsonArray(errors.take(5).map { JsonPrimitive(it) }))
        }
    }

    @JavascriptInterface
    fun groupPost(slotId: String, text: String, callbackId: String) = identityJob(callbackId) {
        host.groups.post(slotId, text)
        runCatching { host.groups.refresh(slotId) }
        groupFull(host.groups.get(slotId))
    }

    @JavascriptInterface
    fun groupJoin(slotId: String, note: String, callbackId: String) = identityJob(callbackId) {
        host.groups.requestJoin(slotId, note)
        buildJsonObject { put("sent", true) }
    }

    /** Owner: [action] is approve, decline or remove, for [memberId]. */
    @JavascriptInterface
    fun groupMember(slotId: String, memberId: String, action: String, callbackId: String) = identityJob(callbackId) {
        when (action) {
            "approve" -> host.groups.approve(slotId, memberId)
            "decline" -> host.groups.decline(slotId, memberId)
            "remove" -> host.groups.remove(slotId, memberId)
            else -> throw IllegalArgumentException("action: $action")
        }
        groupFull(host.groups.get(slotId))
    }

    @JavascriptInterface
    fun groupSetOpen(slotId: String, open: Boolean, callbackId: String) = identityJob(callbackId) {
        host.groups.setOpen(slotId, open)
        groupFull(host.groups.get(slotId))
    }

    @JavascriptInterface
    fun groupDeletePost(slotId: String, ref: Long, callbackId: String) = identityJob(callbackId) {
        host.groups.deletePost(slotId, ref)
        groupFull(host.groups.get(slotId))
    }

    /** Stops reading the group; my own group is deleted from the relay. */
    @JavascriptInterface
    fun groupLeave(slotId: String, callbackId: String) = identityJob(callbackId) {
        host.groups.leave(slotId)
        watchChanged()
        buildJsonObject { put("left", true) }
    }

    /*
     * Talk (ledger/plans/relay.md §7.2): groups and direct chats in one list.
     * Conversations are "group:<slotId>" or "dm:<contactId>".
     */

    /** Remembers my relay's default group (§6.2.1) from its /v1/info, to suggest it in Talk. */
    private fun keepDefaultGroup(info: JsonObject) {
        val slotId = ((info["defaultGroup"] as? JsonObject)?.get("slotId") as? JsonPrimitive)?.content
        host.relayPrefs.edit().apply { if (slotId != null) putString("defaultGroup", slotId) else remove("defaultGroup") }.commit()
    }

    /** {conversations, suggestDefault, unread, hasRelay, canSign}: newest first, my relay's default group pinned. */
    @JavascriptInterface
    fun talkList(callbackId: String) = identityJob(callbackId) { talkListJson() }

    /** Fetches everything new (private queues, then groups, then the relay's default group); then the list. */
    @JavascriptInterface
    fun talkRefresh(callbackId: String) = identityJob(callbackId) {
        val errors = mutableListOf<String>()
        val url = host.relayPrefs.getString("url", null)
        var received = 0
        if (url != null) {
            runCatching { host.relay.sync() }.onSuccess { received += it.received; errors += it.errors }.onFailure { errors += it.message.orEmpty() }
            runCatching { keepDefaultGroup(com.wing.mobileagent.trust.RelayClient().info(url)) }
        }
        received += host.groups.refreshAll(errors)
        JsonObject(talkListJson() + ("received" to JsonPrimitive(received)) + ("errors" to JsonArray(errors.take(5).map { JsonPrimitive(it) })))
    }

    /** Total unread, for the sidebar badge: {unread}. */
    @JavascriptInterface
    fun talkUnread(callbackId: String) = identityJob(callbackId) {
        var n = host.groups.list().sumOf { it.unread }
        for (id in host.directChat.contactIds()) n += host.directChat.unread(id)
        buildJsonObject { put("unread", n) }
    }

    /** A direct chat with contact [id]: {contact, connected, messages}; marks it read. */
    @JavascriptInterface
    fun talkDirect(id: String, callbackId: String) = identityJob(callbackId) {
        host.directChat.markRead(id)
        host.talkNotifier.cancel("dm:$id")
        directJson(id)
    }

    /** Sends [text] to contact [id]; the chat as it stands. */
    @JavascriptInterface
    fun talkDirectSend(id: String, text: String, callbackId: String) = identityJob(callbackId) {
        host.directChat.send(id, text)
        directJson(id)
    }

    /** Opens my relay's default group (follows it, read only): {group}. */
    @JavascriptInterface
    fun talkOpenDefault(callbackId: String) = identityJob(callbackId) {
        val url = host.relayPrefs.getString("url", null) ?: throw IllegalStateException(tr("先在设置 › 中继填写你的中继地址", "Set your relay first in Settings › Relay"))
        val slotId = host.relayPrefs.getString("defaultGroup", null)
            ?: throw IllegalStateException(tr("你的中继没有默认群组", "Your relay has no default group"))
        val g = host.groups.follow(com.wing.mobileagent.trust.PublicDoc.Address(com.wing.mobileagent.trust.PublicDoc.GROUP_ADDRESS, url, slotId))
        runCatching { host.groups.refresh(g.slotId) }
        watchChanged()
        buildJsonObject { put("group", groupJson(host.groups.get(g.slotId))) }
    }

    private suspend fun directJson(id: String): JsonObject {
        val contact = host.contacts.get(id) ?: throw IllegalArgumentException(tr("没有这个联系人", "No such contact"))
        return buildJsonObject {
            put("contact", buildJsonObject {
                put("id", contact.id)
                put("name", contact.petname ?: contact.nickname)
            })
            put("connected", host.relay.connected(id))
            put("hasRelay", host.relayPrefs.getString("url", null) != null)
            put("messages", JsonArray(host.directChat.messages(id).map { m ->
                buildJsonObject {
                    put("id", m.msgId)
                    put("mine", m.mine)
                    put("text", m.text)
                    put("at", m.at)
                }
            }))
        }
    }

    /** A conversation to open from a tapped notification ("" when none); taken once. */
    @JavascriptInterface
    fun talkPendingOpen(): String = (host.pendingTalk ?: "").also { host.pendingTalk = null }

    /* Notifications (ledger/plans/relay.md §7.3). */

    @JavascriptInterface
    fun notifyGet(callbackId: String) = identityJob(callbackId) { notifyJson() }

    /** Takes the switches in [json] ({enabled, direct, groups, readOnlyGroups, requests, hideText}); asks for the permission when turned on. */
    @JavascriptInterface
    fun notifySet(json: String, callbackId: String) = identityJob(callbackId) {
        val o = Json.parseToJsonElement(json).jsonObject
        host.notifySettings.update(o)
        if (host.notifySettings.enabled) {
            com.wing.mobileagent.notify.TalkJobService.schedule(appContext)
            askNotificationPermission()
        } else {
            com.wing.mobileagent.notify.TalkJobService.cancel(appContext)
        }
        notifyJson()
    }

    /** Mutes or unmutes notifications of group [slotId]. */
    @JavascriptInterface
    fun groupMute(slotId: String, muted: Boolean, callbackId: String) = identityJob(callbackId) {
        host.notifySettings.setMuted(slotId, muted)
        groupFull(host.groups.get(slotId))
    }

    private fun notifyJson() = JsonObject(host.notifySettings.json() + ("permitted" to JsonPrimitive(host.talkNotifier.allowed())))

    private fun askNotificationPermission() {
        if (context is Activity && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Handler(Looper.getMainLooper()).post { context.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001) }
        }
    }

    /** What to watch changed (a group joined or left, a relay set): subscribe now, not at the next check. */
    private suspend fun watchChanged() {
        runCatching { host.relayWatch.update() }
    }

    private suspend fun talkListJson(): JsonObject {
        watchChanged() // a contact connected since: watch it too
        val defaultSlot = host.relayPrefs.getString("defaultGroup", null)
        val rows = mutableListOf<Pair<Long, JsonObject>>()
        for (g in host.groups.list()) {
            val last = host.groups.posts(g.slotId, 1).lastOrNull()
            val pinned = g.slotId == defaultSlot
            rows += (if (pinned) Long.MAX_VALUE else (last?.receivedAt ?: g.addedAt)) to buildJsonObject {
                put("key", "group:" + g.slotId)
                put("kind", "group")
                put("id", g.slotId)
                put("name", g.name)
                put("unread", g.unread)
                put("pinned", pinned)
                put("role", g.role)
                last?.let { put("last", it.authorName + ": " + it.text.take(80)); put("at", it.at) }
            }
        }
        // Direct chats: contacts with messages, and connected contacts without any yet.
        val ids = (host.directChat.contactIds() + host.relay.connectedIds()).distinct()
        for (id in ids) {
            val c = host.contacts.get(id) ?: continue
            val last = host.directChat.last(id)
            rows += (last?.receivedAt ?: 0L) to buildJsonObject {
                put("key", "dm:" + id)
                put("kind", "dm")
                put("id", id)
                put("name", c.petname ?: c.nickname)
                put("bot", com.wing.mobileagent.trust.ContactStore.isBot(c.cardJson))
                put("unread", host.directChat.unread(id))
                put("pinned", false)
                last?.let { put("last", (if (it.mine) tr("我：", "Me: ") else "") + it.text.take(80)); put("at", it.at) }
            }
        }
        val list = rows.sortedByDescending { it.first }.map { it.second }
        return buildJsonObject {
            put("conversations", JsonArray(list))
            put("unread", list.sumOf { (it["unread"] as JsonPrimitive).content.toInt() })
            put("hasRelay", host.relayPrefs.getString("url", null) != null)
            put("canSign", host.identity.canSign)
            if (defaultSlot != null && host.groups.list().none { it.slotId == defaultSlot }) put("suggestDefault", true)
        }
    }

    private suspend fun groupJson(g: com.wing.mobileagent.data.GroupEntity) = buildJsonObject {
        val doc = com.wing.mobileagent.trust.Groups.Doc.of(
            runCatching { Json.parseToJsonElement(g.docJson).jsonObject["payload"] as JsonObject }.getOrDefault(JsonObject(emptyMap())),
        )
        put("id", g.slotId)
        put("name", g.name)
        put("about", doc.about)
        put("open", doc.open)
        put("role", g.role)
        put("unread", g.unread)
        put("ownerId", g.ownerId)
        put("ownerName", host.contacts.get(g.ownerId)?.let { it.petname ?: it.nickname }
            ?: (Json.parseToJsonElement(g.docJson).jsonObject["payload"] as? JsonObject)?.let { (it["card"] as? JsonObject)?.get("nickname") as? JsonPrimitive }?.content
            ?: g.ownerId.take(16))
        put("ownerBot", (Json.parseToJsonElement(g.docJson).jsonObject["payload"] as? JsonObject)?.let { it["card"] as? JsonObject }
            ?.let { com.wing.mobileagent.trust.ContactStore.isBot(it) } ?: false)
        put("relay", g.relay)
        put("address", host.groups.address(g).text())
        put("canPost", g.sendKey != null || (doc.open && doc.openKey != null && host.identity.id !in doc.banned))
        put("muted", host.notifySettings.isMuted(g.slotId))
        put("members", doc.members.size)
    }

    private suspend fun groupFull(g: com.wing.mobileagent.data.GroupEntity): JsonObject {
        val names = host.contacts.list().associate { it.id to (it.petname ?: it.nickname) }
        return buildJsonObject {
            put("group", groupJson(g))
            put("posts", JsonArray(host.groups.posts(g.slotId).map { p ->
                buildJsonObject {
                    put("id", p.msgId)
                    put("ref", p.ref)
                    put("from", p.fromId)
                    put("name", names[p.fromId] ?: p.authorName)
                    put("contact", names.containsKey(p.fromId))
                    put("mine", p.fromId == host.identity.id)
                    put("bot", p.authorBot)
                    put("text", p.text)
                    put("at", p.at)
                }
            }))
            if (g.role == com.wing.mobileagent.trust.Groups.OWNER) {
                put("people", JsonArray(host.groups.members(g.slotId).map { m ->
                    buildJsonObject {
                        put("id", m.memberId)
                        put("name", names[m.memberId] ?: m.memberId.take(16))
                        put("state", m.state)
                        put("note", m.note)
                    }
                }))
            }
        }
    }

    /** My statement bundle: {text, count}; sharing needs no private key, the statements are signed already. */
    @JavascriptInterface
    fun contactBundle(callbackId: String) = identityJob(callbackId) {
        val card = host.identity.card ?: throw IllegalStateException(tr("这台手机还没有身份", "This phone has no identity yet"))
        val (text, count) = host.exchange.bundle(card)
        buildJsonObject {
            put("text", text)
            put("count", count)
        }
    }

    /** Whether my statements about contact [id] go in my bundle: self or contacts. */
    @JavascriptInterface
    fun contactShare(id: String, share: String, callbackId: String) = identityJob(callbackId) {
        host.trust.setShare(id, share)
        buildJsonObject { put("contact", contactJson(host.contacts.get(id)!!, true)) }
    }

    private suspend fun bundleImported(imported: com.wing.mobileagent.trust.Exchange.Imported) = buildJsonObject {
        put("result", imported.added.result)
        put("kept", imported.kept)
        put("skipped", imported.skipped)
        put("contact", contactJson(imported.added.contact, true))
    }

    /** Opens the system share sheet with [text]. */
    @JavascriptInterface
    fun shareText(text: String, title: String, callbackId: String) {
        val activity = context as? Activity
        val ok = activity != null && runCatching {
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
            Handler(Looper.getMainLooper()).post { activity.startActivity(Intent.createChooser(send, title)) }
        }.isSuccess
        emit(callbackId, RpcEvent("result", buildJsonObject { put("result", buildJsonObject { put("ok", ok) }) }))
    }

    /** Scans a card's QR code face to face: taken as verified in person. {cancelled} when the scan was. */
    @JavascriptInterface
    fun contactScan(callbackId: String) {
        val activity = context as? com.wing.mobileagent.MainActivity
        if (activity == null) {
            emit(callbackId, RpcEvent("error", buildJsonObject { put("error", tr("无法打开相机", "Cannot open the camera")) }))
            return
        }
        Handler(Looper.getMainLooper()).post {
            activity.scanQr(tr("扫描对方的名片二维码", "Scan the other person's card QR code")) { text ->
                identityJob(callbackId) {
                    if (text.isNullOrEmpty()) buildJsonObject { put("cancelled", true) }
                    else host.contacts.add(text, "inperson").also { signVerify(it.contact) }.let { contactAdded(it) }
                }
            }
        }
    }

    /** Finds [account]'s proof on GitHub and takes its card as a contact (not verified; the proof shows on its own). */
    @JavascriptInterface
    fun contactFindGithub(account: String, callbackId: String) = identityJob(callbackId) {
        contactAdded(host.contacts.addProven(github.find(account)))
    }

    /** Re-checks contact [id]'s GitHub proof by its account's numeric id. */
    @JavascriptInterface
    fun contactProofRefresh(id: String, callbackId: String) = identityJob(callbackId) {
        val contact = host.contacts.get(id) ?: throw IllegalArgumentException(tr("没有这个联系人", "No such contact"))
        val accountId = contact.proofAccountId ?: throw IllegalArgumentException(tr("这个联系人没有账户证明", "This contact has no account proof"))
        val found = try {
            github.findById(accountId)
        } catch (e: com.wing.mobileagent.trust.GithubProof.NoProof) {
            null
        }
        buildJsonObject { put("contact", contactJson(host.contacts.proofChecked(id, found), true)) }
    }

    @JavascriptInterface
    fun contactPetname(id: String, petname: String, callbackId: String) = identityJob(callbackId) {
        buildJsonObject { put("contact", contactJson(host.contacts.setPetname(id, petname), true)) }
    }

    /** [verified]: none, fingerprint or inperson. */
    @JavascriptInterface
    fun contactVerify(id: String, verified: String, callbackId: String) = identityJob(callbackId) {
        val contact = host.contacts.setVerified(id, verified)
        signVerify(contact)
        buildJsonObject { put("contact", contactJson(contact, true)) }
    }

    /**
     * Keeps my signed verify statement (§6) in step with how I verified
     * [contact]: level 1 when verified, 0 when not. Nothing without an identity.
     */
    private suspend fun signVerify(contact: com.wing.mobileagent.data.ContactEntity) {
        if (!host.identity.canSign) return
        val level = if (contact.verified == "none") 0 else 1
        val old = host.trust.mine("verify", contact.id)
        if ((old?.level ?: 0) == level) return
        host.trust.sign("verify", contact.id, level, note = contact.verified)
    }

    @JavascriptInterface
    fun contactRemove(id: String, callbackId: String) = identityJob(callbackId) {
        host.relay.forget(id)
        host.publicProfile.unfollow(id)
        host.directChat.forget(id)
        host.contacts.remove(id)
        host.trust.forgetFrom(id)
        buildJsonObject { put("removed", true) }
    }

    private suspend fun contactAdded(added: com.wing.mobileagent.trust.ContactStore.Added) = buildJsonObject {
        put("result", added.result)
        put("contact", contactJson(added.contact, true))
    }

    /** Trust in [id] as JSON, with names for everyone on the path. */
    private suspend fun trustJson(id: String): JsonObject? {
        val result = host.trust.explain(id) ?: return null
        val names = host.contacts.list().associate { it.id to (it.petname ?: it.nickname) }
        fun person(pid: String) = buildJsonObject {
            put("id", pid)
            names[pid]?.let { put("name", it) }
        }
        return buildJsonObject {
            result.direct?.let { put("direct", it) }
            put("value", result.value)
            put("tier", result.tier)
            put("path", JsonArray(result.path.map { step ->
                buildJsonObject {
                    put("id", step.id)
                    names[step.id]?.let { put("name", it) }
                    put("level", step.level)
                }
            }))
            put("distrustedBy", JsonArray(result.distrustedBy.map { person(it) }))
            put("vouchedBy", JsonArray(result.vouchedBy.map { person(it) }))
            host.trust.mine("rely", id)?.note?.let { put("note", it) }
            put("share", host.trust.shareFor(id))
            put("hasStatements", host.trust.mine("rely", id) != null || host.trust.mine("verify", id) != null)
            put("received", host.trust.countFrom(id))
        }
    }

    private suspend fun contactJson(c: com.wing.mobileagent.data.ContactEntity, full: Boolean) = buildJsonObject {
        put("id", c.id)
        put("nickname", c.nickname)
        c.petname?.let { put("petname", it) }
        put("verified", c.verified)
        put("cardAt", c.cardAt)
        put("addedAt", c.addedAt)
        c.proofAccount?.let { put("proofAccount", it) }
        c.proofUrl?.let { put("proofUrl", it) }
        c.proofState?.let { put("proofState", it) }
        c.proofCheckedAt?.let { put("proofCheckedAt", it) }
        val card = runCatching { Json.parseToJsonElement(c.cardJson).jsonObject }.getOrNull()
        if (card != null && com.wing.mobileagent.trust.ContactStore.isBot(card)) {
            put("bot", true)
            (card["about"] as? JsonPrimitive)?.takeIf { it.isString }?.let { put("about", it.content) }
        }
        if (full) {
            put("card", c.cardJson)
            put("canSign", host.identity.canSign)
            put("relay", host.relay.state(c.id))
            put("hasRelay", host.relayPrefs.getString("url", null) != null)
            trustJson(c.id)?.let { put("trust", it) }
        }
    }

    /**
     * Runs [block]; when the sealing key wants a fresh screen-lock
     * confirmation, asks for it once and runs [block] again.
     */
    private fun identityJob(callbackId: String, block: suspend () -> JsonObject) {
        host.scope.launch {
            val event = runCatching {
                withContext(Dispatchers.IO) {
                    try {
                        block()
                    } catch (e: Exception) {
                        if (!needsUser(e)) throw e
                        if (!confirmUser(tr("确认是你本人", "Confirm it's you"))) throw IllegalStateException(tr("已取消", "Cancelled"))
                        block()
                    }
                }
            }.fold(
                onSuccess = { RpcEvent("result", buildJsonObject { put("result", it) }) },
                onFailure = { RpcEvent("error", buildJsonObject { put("error", it.message ?: it::class.java.simpleName) }) },
            )
            emit(callbackId, event)
        }
    }

    private fun needsUser(e: Throwable?): Boolean =
        e != null && (e is android.security.keystore.UserNotAuthenticatedException || needsUser(e.cause))

    private suspend fun confirmUser(title: String): Boolean {
        val activity = context as? com.wing.mobileagent.MainActivity ?: return false
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            Handler(Looper.getMainLooper()).post {
                activity.confirmUser(title) { ok -> if (cont.isActive) cont.resumeWith(Result.success(ok)) }
            }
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
