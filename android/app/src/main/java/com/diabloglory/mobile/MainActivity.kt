package com.diabloglory.mobile

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.http.SslError
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.webkit.SslErrorHandler
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.net.HttpURLConnection
import java.security.MessageDigest
import java.net.URL
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private inner class DeviceIdentityBridge {
        @JavascriptInterface
        fun getDeviceId(): String {
            val androidId = Settings.Secure.getString(contentResolver, Settings.Secure.ANDROID_ID) ?: "unknown-device"
            val digest = MessageDigest.getInstance("SHA-256").digest(androidId.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
    private lateinit var webView: WebView
    private lateinit var status: TextView
    private lateinit var progress: ProgressBar
    private val handler = Handler(Looper.getMainLooper())
    private val probeExecutor = Executors.newSingleThreadExecutor()
    private var pageLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildScreen()
        requestNotificationPermission()
        startBackend()
        waitForBackend()
    }

    private fun buildScreen() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF09070F.toInt())
        }
        status = TextView(this).apply {
            text = "DIABLO GLORY  •  STARTING PHONE BACKEND"
            setTextColor(0xFFE9DDFB.toInt())
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(16, 20, 16, 12)
        }
        progress = ProgressBar(this).apply { isIndeterminate = true }
        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadsImagesAutomatically = true
            settings.useWideViewPort = true
            settings.loadWithOverviewMode = false
            settings.setSupportZoom(false)
            settings.builtInZoomControls = false
            settings.displayZoomControls = false
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.setSupportMultipleWindows(false)
            isVerticalScrollBarEnabled = true
            isHorizontalScrollBarEnabled = false
            isNestedScrollingEnabled = true
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            addJavascriptInterface(DeviceIdentityBridge(), "DiabloDevice")
            setOnTouchListener { view, event ->
                if (event.action == android.view.MotionEvent.ACTION_DOWN ||
                    event.action == android.view.MotionEvent.ACTION_MOVE) {
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                }
                false
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: android.webkit.WebResourceRequest?): Boolean {
                    val uri = request?.url ?: return false
                    if (uri.scheme == "http" && uri.host == "127.0.0.1") return false
                    return try {
                        startActivity(Intent(Intent.ACTION_VIEW, uri))
                        true
                    } catch (_: Exception) {
                        true
                    }
                }

                override fun onReceivedSslError(view: WebView?, errorHandler: SslErrorHandler?, error: SslError?) {
                    errorHandler?.cancel()
                }
            }
            webChromeClient = WebChromeClient()
        }
        root.addView(status, LinearLayout.LayoutParams(-1, -2))
        root.addView(progress, LinearLayout.LayoutParams(-1, 5))
        root.addView(webView, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 88)
        }
    }

    private fun startBackend() {
        val intent = Intent(this, BackendService::class.java)
        ContextCompat.startForegroundService(this, intent)
    }

    private fun waitForBackend() {
        probeExecutor.execute {
            var ready = false
            repeat(90) {
                if (ready) return@execute
                try {
                    val connection = URL("http://127.0.0.1:20000/api/ping").openConnection() as HttpURLConnection
                    connection.connectTimeout = 1200
                    connection.readTimeout = 1200
                    connection.requestMethod = "GET"
                    ready = connection.responseCode in 200..499
                    connection.disconnect()
                } catch (_: Exception) {
                    Thread.sleep(1000)
                }
            }
            runOnUiThread {
                progress.visibility = View.GONE
                if (ready) {
                    status.visibility = View.GONE
                    if (!pageLoaded) {
                        pageLoaded = true
                        webView.loadUrl("http://127.0.0.1:20000/")
                    }
                } else {
                    status.text = "Backend did not start. Check the app build/logs and try again."
                }
            }
        }
    }

    override fun onBackPressed() {
        if (::webView.isInitialized && webView.canGoBack()) {
            webView.goBack()
        } else {
            super.onBackPressed()
        }
    }

    override fun onDestroy() {
        probeExecutor.shutdownNow()
        super.onDestroy()
    }
}
