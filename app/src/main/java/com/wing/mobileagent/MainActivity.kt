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
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.wing.mobileagent.bridge.AgentBridge
import com.wing.mobileagent.config.ServingSettings

class MainActivity : AppCompatActivity() {
    private lateinit var webView: WebView
    private var filePathCallback: ValueCallback<Array<Uri>>? = null
    private lateinit var filePicker: ActivityResultLauncher<Intent>
    private var dirPickerCallback: ((Uri?) -> Unit)? = null
    private lateinit var dirPicker: ActivityResultLauncher<Intent>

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

        val runtime = (application as MobileAgentApp).runtime
        val servingSettings = ServingSettings(this)
        if (servingSettings.enabled) {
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
        webView.loadUrl("file:///android_asset/web/index.html")
    }

    fun pickStorageDir(callback: (Uri?) -> Unit) {
        dirPickerCallback = callback
        dirPicker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE))
    }

    override fun onDestroy() {
        filePathCallback?.onReceiveValue(null)
        dirPickerCallback?.invoke(null)
        super.onDestroy()
    }
}
