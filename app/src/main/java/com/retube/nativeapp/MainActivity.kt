package com.retube.nativeapp

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var rootLayout: FrameLayout
    private lateinit var webView: WebView
    private var loginOverlay: LinearLayout? = null
    private var loginWebView: WebView? = null
    private var bridgePort: Int = 0

    inner class AndroidBridge {
        @JavascriptInterface
        fun openGoogleLogin() { runOnUiThread { openGoogleLoginOverlay() } }

        @JavascriptInterface
        fun openExternalUrl(url: String) {
            if (url.startsWith("http://") || url.startsWith("https://")) {
                runOnUiThread { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
            }
        }

        @JavascriptInterface
        fun updateMediaState(t: String, a: String, c: String, p: Boolean, d: Long, pos: Long) {}

        @JavascriptInterface
        fun exportLogs(text: String) {
            Thread {
                try {
                    val nativeLogs = LocalBridgeServer.dumpLogs()
                    val full = buildString {
                        append("=== RETUBE NATIVE LOGS ===\n")
                        append(nativeLogs)
                        if (text.isNotBlank()) {
                            append("\n\n=== WEBVIEW JS LOGS ===\n")
                            append(text)
                        }
                    }
                    val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val name = "retube_native_$ts.log"
                    val bytes = full.toByteArray(Charsets.UTF_8)
                    var savedUri: Uri? = null
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        val cv = ContentValues().apply {
                            put(MediaStore.Downloads.DISPLAY_NAME, name)
                            put(MediaStore.Downloads.MIME_TYPE, "text/plain")
                            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                        }
                        val uri = contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                        if (uri != null) {
                            contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                            savedUri = uri
                        }
                    } else {
                        val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                        dl.mkdirs()
                        val f = File(dl, name)
                        f.writeBytes(bytes)
                        savedUri = Uri.fromFile(f)
                    }
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Лог сохранён в Загрузки: $name", Toast.LENGTH_LONG).show()
                        if (savedUri != null) {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_STREAM, savedUri)
                                putExtra(Intent.EXTRA_SUBJECT, name)
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            runCatching { startActivity(Intent.createChooser(share, "Поделиться логом")) }
                        }
                    }
                } catch (e: Exception) {
                    runOnUiThread { Toast.makeText(this@MainActivity, "Ошибка лога: ${e.message}", Toast.LENGTH_LONG).show() }
                }
            }.start()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        bridgePort = LocalBridgeServer.ensureStarted(applicationContext)
        LocalBridgeServer.log("MainActivity started on port $bridgePort")

        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#0A246A"))
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false
                allowFileAccess = true
                allowContentAccess = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                setSupportZoom(false)
                builtInZoomControls = false
                displayZoomControls = false
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(AndroidBridge(), "AndroidBridge")
            setDownloadListener { url, _, _, _, _ ->
                if (url.contains("/api/debug/log")) AndroidBridge().exportLogs("")
                else runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onConsoleMessage(cm: ConsoleMessage?): Boolean {
                    if (cm != null && cm.messageLevel() == ConsoleMessage.MessageLevel.ERROR) {
                        LocalBridgeServer.log("JS ERR: ${cm.message()} (${cm.lineNumber()})")
                    }
                    return super.onConsoleMessage(cm)
                }
            }
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    super.onPageFinished(view, url)
                    view?.evaluateJavascript(
                        """
                        (function(){
                          if (!document.getElementById('rtAndroidAppCss')) {
                            var st = document.createElement('style');
                            st.id = 'rtAndroidAppCss';
                            st.textContent = 'html { overflow-y: auto; } body:not(.video-mode) { overflow-y: visible; } * { -webkit-tap-highlight-color: transparent; }';
                            document.head.appendChild(st);
                          }
                          window.pywebview = window.pywebview || {
                            api: {
                              open_google_login: function(){ AndroidBridge.openGoogleLogin(); return Promise.resolve({ok:true}); },
                              open_external_url: function(u){ AndroidBridge.openExternalUrl(String(u||'')); return Promise.resolve({ok:true}); },
                              export_logs: function(l){ AndroidBridge.exportLogs(Array.isArray(l)?l.join('\n'):String(l||'')); return Promise.resolve({ok:true, path:'Downloads'}); }
                            }
                          };
                        })();
                        """.trimIndent(), null
                    )
                }
            }
            loadUrl("http://127.0.0.1:$bridgePort/")
        }

        rootLayout.addView(webView)
        setContentView(rootLayout)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (loginOverlay != null) { closeGoogleLoginOverlay(); return }
                webView.evaluateJavascript("(function(){var el=document.getElementById('fullPlayerOverlay');if(el&&el.classList.contains('open')){el.classList.remove('open');return '1';}return '0';})()") { res ->
                    if (res == "\"1\"") return@evaluateJavascript
                    if (webView.canGoBack()) webView.goBack() else finish()
                }
            }
        })
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun openGoogleLoginOverlay() {
        if (loginOverlay != null) return
        var captured = false
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#1A1A22"))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 16, 16, 16)
            setBackgroundColor(Color.parseColor("#111118"))
        }
        topBar.addView(TextView(this).apply {
            text = "Sign in to Google / YouTube Music"
            setTextColor(Color.WHITE)
            textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBar.addView(Button(this).apply {
            text = "Close"
            setOnClickListener { closeGoogleLoginOverlay() }
        })
        val lWeb = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (captured || url == null) return
                    if (url.contains("music.youtube.com")) {
                        val c = CookieManager.getInstance().getCookie("https://music.youtube.com") ?: ""
                        if (c.contains("SAPISID=") || c.contains("__Secure-3PAPISID=")) {
                            captured = true
                            LocalBridgeServer.onGoogleCookie(c)
                            closeGoogleLoginOverlay()
                            webView.reload()
                        }
                    }
                }
            }
            loadUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com")
        }
        overlay.addView(topBar)
        overlay.addView(lWeb)
        rootLayout.addView(overlay)
        loginOverlay = overlay
        loginWebView = lWeb
    }

    private fun closeGoogleLoginOverlay() {
        loginWebView?.stopLoading()
        loginWebView?.destroy()
        loginWebView = null
        loginOverlay?.let { rootLayout.removeView(it) }
        loginOverlay = null
    }
}
