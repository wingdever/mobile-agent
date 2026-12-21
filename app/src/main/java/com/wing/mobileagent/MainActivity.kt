package com.wing.mobileagent

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.wing.mobileagent.bridge.AgentBridge
import com.wing.mobileagent.config.DeviceLinkSettings
import com.wing.mobileagent.config.ServingSettings
import com.wing.mobileagent.devicelink.DeviceLinkTcpServer
import com.wing.mobileagent.devicelink.H5UiBridge
import com.wing.mobileagent.runtime.RuntimeHost
import java.io.File

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private lateinit var filePicker: ActivityResultLauncher<Intent>
    private var dirPickerCallback: ((Uri?) -> Unit)? = null
    private lateinit var dirPicker: ActivityResultLauncher<Intent>
    private var recordPermCallback: ((Boolean) -> Unit)? = null
    private lateinit var recordPermLauncher: ActivityResultLauncher<String>
    private var phonePermCallback: (() -> Unit)? = null
    private lateinit var phonePermLauncher: ActivityResultLauncher<Array<String>>
    private var exportCallback: ((Uri?) -> Unit)? = null
    private lateinit var exportLauncher: ActivityResultLauncher<String>
    private var scanCallback: ((String?) -> Unit)? = null
    private lateinit var scanLauncher: ActivityResultLauncher<com.journeyapps.barcodescanner.ScanOptions>
    private var keySaveCallback: ((Uri?) -> Unit)? = null
    private lateinit var keySaveLauncher: ActivityResultLauncher<String>
    private var confirmCallback: ((Boolean) -> Unit)? = null
    private lateinit var confirmLauncher: ActivityResultLauncher<Intent>
    private lateinit var runtime: RuntimeHost
    private var deviceLinkServer: DeviceLinkTcpServer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        filePicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uris = if (result.resultCode == RESULT_OK) {
                result.data?.clipData?.let { clip ->
                    (0 until clip.itemCount).map { clip.getItemAt(it).uri }.toTypedArray()
                } ?: result.data?.data?.let { arrayOf(it) }
            } else null
            filePathCallback?.onReceiveValue(uris)
            filePathCallback = null
        }

        dirPicker = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val uri = if (result.resultCode == RESULT_OK) result.data?.data else null
            dirPickerCallback?.invoke(uri)
            dirPickerCallback = null
        }

        phonePermLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
            phonePermCallback?.invoke()
            phonePermCallback = null
        }

        recordPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            recordPermCallback?.invoke(granted)
            recordPermCallback = null
        }

        exportLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
            exportCallback?.invoke(uri)
            exportCallback = null
        }

        scanLauncher = registerForActivityResult(com.journeyapps.barcodescanner.ScanContract()) { result ->
            scanCallback?.invoke(result.contents)
            scanCallback = null
        }

        keySaveLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-pem-file")) { uri ->
            keySaveCallback?.invoke(uri)
            keySaveCallback = null
        }

        confirmLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            confirmCallback?.invoke(result.resultCode == RESULT_OK)
            confirmCallback = null
        }

        runtime = (application as MobileAgentApp).runtime
        takeTalkIntent(intent)
        val servingSettings = ServingSettings(this)
        if (servingSettings.enabled && runtime.features.on(com.wing.mobileagent.config.Features.SERVING)) {
            startForegroundService(Intent(this, AgentService::class.java))
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
            }
        }

        webView = WebView(this).apply {
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                cacheMode = WebSettings.LOAD_NO_CACHE
                setSupportZoom(false)
                setBuiltInZoomControls(false)
                setDisplayZoomControls(false)
            }
            addJavascriptInterface(AgentBridge(context, runtime, this), "Agent")
            webChromeClient = object : WebChromeClient() {
                override fun onShowFileChooser(
                    view: WebView?,
                    callback: ValueCallback<Array<Uri>>?,
                    params: FileChooserParams?,
                ): Boolean {
                    filePathCallback?.onReceiveValue(null)
                    filePathCallback = callback
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                    }
                    filePicker.launch(intent)
                    return true
                }
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    // 只加载内置 H5，阻断跳转，避免 Bridge 暴露给外部页面。
                    return true
                }
            }
        }
        setContentView(webView)
        H5UiBridge.register(webView)
        webView.loadUrl("file:///android_asset/web/index.html")

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                webView.evaluateJavascript("window.__agentBack && window.__agentBack() === true") { result ->
                    if (result != "true") finish()
                }
            }
        })

        startDeviceLinkServer()
    }

    // device-link: 仅当用户在 ADB 面板打开过开关时，启动即在 loopback 监听，等待桌面经 adb forward 连入。
    private fun startDeviceLinkServer() {
        if (!DeviceLinkSettings(this).enabled || !runtime.features.on(com.wing.mobileagent.config.Features.ADB)) return
        deviceLinkServer = DeviceLinkTcpServer.ensureStarted(runtime, runtime.scope)
    }

    /**
     * Asks the user to confirm it is them: the screen lock or a strong
     * biometric, which unlocks Keystore keys bound to user authentication for
     * a short while (the identity seed). [done] gets false when cancelled.
     * A phone without a screen lock has nothing to ask, so it answers true.
     */
    fun confirmUser(title: String, done: (Boolean) -> Unit) {
        val keyguard = getSystemService(android.app.KeyguardManager::class.java)
        if (keyguard?.isDeviceSecure != true) { done(true); return }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val prompt = android.hardware.biometrics.BiometricPrompt.Builder(this)
                .setTitle(title)
                .setAllowedAuthenticators(
                    android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                        android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                )
                .build()
            prompt.authenticate(android.os.CancellationSignal(), mainExecutor,
                object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult?) = done(true)
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) = done(false)
                })
        } else {
            @Suppress("DEPRECATION")
            val intent = keyguard.createConfirmDeviceCredentialIntent(title, null)
            if (intent == null) { done(true); return }
            confirmCallback = done
            confirmLauncher.launch(intent)
        }
    }

    /** Scans one QR code (the pairing code a computer's agent shows); null when cancelled. */
    fun scanQr(prompt: String, callback: (String?) -> Unit) {
        scanCallback = callback
        scanLauncher.launch(com.journeyapps.barcodescanner.ScanOptions()
            .setDesiredBarcodeFormats(com.journeyapps.barcodescanner.ScanOptions.QR_CODE)
            .setPrompt(prompt)
            .setBeepEnabled(false)
            .setOrientationLocked(false))
    }

    fun pickStorageDir(callback: (Uri?) -> Unit) {
        dirPickerCallback = callback
        dirPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE))
    }

    fun requestRecordPermission(callback: (Boolean) -> Unit) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            callback(true)
            return
        }
        recordPermCallback = callback
        recordPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
    }

    /** Asks Android for [permissions] (Phone access); [done] runs once the user has answered. */
    fun requestPhonePermissions(permissions: List<String>, done: () -> Unit) {
        val missing = permissions.filter { checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return done()
        phonePermCallback = done
        phonePermLauncher.launch(missing.toTypedArray())
    }

    /** Asks where to save the identity key file; null when cancelled. */
    fun saveKeyFile(name: String, callback: (Uri?) -> Unit) {
        keySaveCallback = callback
        keySaveLauncher.launch(name)
    }

    fun exportVoice(file: File, name: String, callback: (Uri?) -> Unit) {
        exportCallback = callback
        exportLauncher.launch(name)
    }

    override fun onStart() {
        super.onStart()
        // In front: Talk in real time, no notifications (ledger/plans/relay.md §7.3).
        runtime.foreground = true
        if (runtime.features.on(com.wing.mobileagent.config.Features.PEOPLE)) runtime.relayWatch.start()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (takeTalkIntent(intent) && ::webView.isInitialized) {
            webView.evaluateJavascript("window.__talkOpenPending && window.__talkOpenPending()", null)
        }
    }

    /** A tapped Talk notification: the conversation to open once the page asks. */
    private fun takeTalkIntent(intent: Intent?): Boolean {
        if (intent?.action != com.wing.mobileagent.notify.TalkNotifier.ACTION_OPEN) return false
        val key = intent.getStringExtra(com.wing.mobileagent.notify.TalkNotifier.EXTRA_TALK) ?: return false
        val manage = intent.getBooleanExtra(com.wing.mobileagent.notify.TalkNotifier.EXTRA_MANAGE, false)
        runtime.pendingTalk = if (manage) "manage:$key" else key
        return true
    }

    override fun onStop() {
        runtime.foreground = false
        runtime.relayWatch.stop()
        if (runtime.audioRecorder.isRecording()) runtime.audioRecorder.cancel()
        runtime.audioPlayer.stop()
        super.onStop()
    }

    override fun onDestroy() {
        H5UiBridge.unregister(webView)
        deviceLinkServer?.stop()
        deviceLinkServer = null
        filePathCallback?.onReceiveValue(null)
        dirPickerCallback?.invoke(null)
        runtime.audioRecorder.cancel()
        runtime.audioPlayer.stop()
        super.onDestroy()
    }
}
