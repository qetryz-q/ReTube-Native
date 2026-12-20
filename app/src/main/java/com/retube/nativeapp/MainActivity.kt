package com.retube.nativeapp

import android.Manifest
import android.app.AlertDialog
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.ValueCallback
import android.widget.EditText
import androidx.activity.result.contract.ActivityResultContracts
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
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
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    private lateinit var rootLayout: FrameLayout
    private lateinit var topBarScrim: View
    private lateinit var bottomBarScrim: View
    private lateinit var webView: WebView
    private var loginOverlay: LinearLayout? = null
    private var loginWebView: WebView? = null
    private var customView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    @Volatile private var isVideoPlaying: Boolean = false
    private var bootSplashView: View? = null
    @Volatile private var splashAnimDone: Boolean = false
    @Volatile private var pageLoadedOnce: Boolean = false
    private var bridgePort: Int = 0
    private var fileChooserCallback: ValueCallback<Array<Uri>>? = null
    private val fileChooserLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val cb = fileChooserCallback
        fileChooserCallback = null
        if (cb == null) return@registerForActivityResult
        val uris = if (res.resultCode == RESULT_OK) {
            val d = res.data
            when {
                d?.clipData != null -> Array(d.clipData!!.itemCount) { i -> d.clipData!!.getItemAt(i).uri }
                d?.data != null -> arrayOf(d.data!!)
                else -> null
            }
        } else null
        cb.onReceiveValue(uris)
    }

    private fun isLightColor(c: Int): Boolean {
        val lum = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)) / 255.0
        return lum > 0.58
    }

    private fun applySystemBars(topHex: String, bottomHex: String) {
        val topCol = runCatching { Color.parseColor(topHex) }.getOrElse { Color.parseColor("#0A246A") }
        val botCol = runCatching { Color.parseColor(bottomHex) }.getOrElse { topCol }
        topBarScrim.setBackgroundColor(topCol)
        bottomBarScrim.setBackgroundColor(botCol)
        rootLayout.setBackgroundColor(botCol)
        val ctrl = WindowInsetsControllerCompat(window, window.decorView)
        ctrl.isAppearanceLightStatusBars = isLightColor(topCol)
        ctrl.isAppearanceLightNavigationBars = isLightColor(botCol)
    }

    inner class AndroidBridge {
        @JavascriptInterface
        fun openGoogleLogin() { runOnUiThread { openGoogleLoginOverlay() } }

        @JavascriptInterface
        fun setSystemBarsColor(topHex: String, bottomHex: String) {
            runOnUiThread { applySystemBars(topHex, bottomHex) }
        }

        @JavascriptInterface
        fun openExternalUrl(url: String) {
            if (url.startsWith("http://") || url.startsWith("https://")) {
                runOnUiThread { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
            }
        }

        @JavascriptInterface
        fun updateMediaState(t: String, a: String, c: String, p: Boolean, d: Long, pos: Long) {
            // Handled natively by Media3 PlayerService (MediaSessionService)
        }

        @JavascriptInterface
        fun hasNativeAudio(): Boolean = true

        @JavascriptInterface
        fun nativePlay(url: String, title: String, artist: String, artworkUrl: String) {
            PlayerService.onEvent = { ev ->
                runOnUiThread {
                    if (::webView.isInitialized) {
                        webView.evaluateJavascript("window.__rtNativeAudioEvent && window.__rtNativeAudioEvent('$ev');", null)
                    }
                }
            }
            PlayerService.ensureAndRun(applicationContext) { it.playUrl(url, title, artist, artworkUrl) }
        }

        @JavascriptInterface
        fun nativePause() {
            PlayerService.snapPlaying = false
            PlayerService.snapPaused = true
            PlayerService.runIfRunning { it.pausePlayback() }
        }

        @JavascriptInterface
        fun nativeResume() {
            PlayerService.runIfRunning { it.resumePlayback() }
        }

        @JavascriptInterface
        fun nativeStop() {
            PlayerService.snapPlaying = false
            PlayerService.snapPaused = true
            PlayerService.runIfRunning { it.stopPlayback() }
        }

        @JavascriptInterface
        fun nativeSeek(sec: Double) {
            PlayerService.snapPosSec = sec.coerceAtLeast(0.0)
            PlayerService.runIfRunning { it.seekSec(sec) }
        }

        @JavascriptInterface
        fun nativeSetVolume(vol: Float) {
            PlayerService.snapVolume = vol.coerceIn(0f, 1f)
            PlayerService.runIfRunning { it.setAudioVolume(vol) }
        }

        @JavascriptInterface
        fun nativeSetLoop(loop: Boolean) {
            PlayerService.snapLoop = loop
            PlayerService.runIfRunning { it.setLooping(loop) }
        }

        @JavascriptInterface
        fun nativeSetQueue(itemsJson: String, startIndex: Int) {
            PlayerService.onEvent = { ev ->
                runOnUiThread {
                    if (::webView.isInitialized) {
                        webView.evaluateJavascript("window.__rtNativeAudioEvent && window.__rtNativeAudioEvent('$ev');", null)
                    }
                }
            }
            PlayerService.onTrackChanged = { idx, vid ->
                val safeVid = vid.replace("'", "")
                runOnUiThread {
                    if (::webView.isInitialized) {
                        webView.evaluateJavascript("window.__rtNativeTrackChanged && window.__rtNativeTrackChanged($idx,'$safeVid');", null)
                    }
                }
            }
            PlayerService.ensureAndRun(applicationContext) { it.setQueueAndPlay(itemsJson, startIndex) }
        }

        @JavascriptInterface
        fun nativeNext() {
            PlayerService.runIfRunning { it.skipNext() }
        }

        @JavascriptInterface
        fun nativePrev() {
            PlayerService.runIfRunning { it.skipPrev() }
        }

        @JavascriptInterface
        fun nativeSetShuffle(enabled: Boolean) {
            PlayerService.snapShuffle = enabled
            PlayerService.runIfRunning { it.setShuffle(enabled) }
        }

        @JavascriptInterface
        fun nativeSetSpeed(speed: Float) {
            val s = speed.coerceIn(0.25f, 4.0f)
            PlayerService.snapSpeed = s
            PlayerService.runIfRunning { it.setSpeed(s) }
        }

        @JavascriptInterface
        fun nativeQueueAppend(itemsJson: String) {
            PlayerService.runIfRunning { it.queueAppend(itemsJson) }
        }

        @JavascriptInterface
        fun nativeQueueInsertNext(itemsJson: String) {
            PlayerService.runIfRunning { it.queueInsertNext(itemsJson) }
        }

        @JavascriptInterface
        fun nativeSetNormalizer(enabled: Boolean) {
            PlayerService.snapNormEnabled = enabled
            PlayerService.runIfRunning { it.setNormalizer(enabled) }
        }

        @JavascriptInterface
        fun nativeSetSkipSilence(enabled: Boolean) {
            PlayerService.snapSkipSilence = enabled
            PlayerService.runIfRunning { it.setSkipSilence(enabled) }
        }

        @JavascriptInterface
        fun nativeAudioState(): String = PlayerService.stateJson()

        @JavascriptInterface
        fun getPref(key: String): String {
            return getSharedPreferences("retube_ui_prefs", MODE_PRIVATE).getString(key, "") ?: ""
        }

        @JavascriptInterface
        fun setPref(key: String, value: String) {
            getSharedPreferences("retube_ui_prefs", MODE_PRIVATE).edit().putString(key, value).apply()
        }

        @JavascriptInterface
        fun setVideoPlaying(playing: Boolean) {
            isVideoPlaying = playing
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runOnUiThread {
                    runCatching {
                        val b = android.app.PictureInPictureParams.Builder()
                            .setAspectRatio(android.util.Rational(16, 9))
                            .setAutoEnterEnabled(playing)
                        setPictureInPictureParams(b.build())
                    }
                }
            }
        }

        @JavascriptInterface
        fun enterPipMode() {
            runOnUiThread {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    runCatching {
                        val b = android.app.PictureInPictureParams.Builder()
                            .setAspectRatio(android.util.Rational(16, 9))
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            b.setAutoEnterEnabled(isVideoPlaying)
                        }
                        enterPictureInPictureMode(b.build())
                    }
                }
            }
        }

        @JavascriptInterface
        fun exportLogs(text: String) {
            Thread {
                try {
                    val full = "=== RETUBE NATIVE LOGS ===\n" + LocalBridgeServer.dumpLogs() +
                        if (text.isNotBlank()) "\n\n=== WEBVIEW JS LOGS ===\n$text" else ""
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
                        if (uri != null) { contentResolver.openOutputStream(uri)?.use { it.write(bytes) }; savedUri = uri }
                    } else {
                        val dl = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS).apply { mkdirs() }
                        val f = File(dl, name); f.writeBytes(bytes); savedUri = Uri.fromFile(f)
                    }
                    runOnUiThread {
                        Toast.makeText(this@MainActivity, "Лог сохранён в Загрузки: $name", Toast.LENGTH_LONG).show()
                        if (savedUri != null) {
                            val share = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"; putExtra(Intent.EXTRA_STREAM, savedUri)
                                putExtra(Intent.EXTRA_SUBJECT, name); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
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
        activeInstance = this
        enableEdgeToEdge()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 101)
        }
        bridgePort = LocalBridgeServer.ensureStarted(applicationContext)
        LocalBridgeServer.log("MainActivity started on port $bridgePort")

        rootLayout = FrameLayout(this).apply {
            setBackgroundColor(Color.parseColor("#111118"))
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val mainCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        topBarScrim = View(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0) }
        bottomBarScrim = View(this).apply { layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0) }

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            topBarScrim.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bars.top)
            bottomBarScrim.layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, bars.bottom)
            insets
        }

        webView = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            isHorizontalScrollBarEnabled = false
            settings.apply {
                javaScriptEnabled = true; domStorageEnabled = true; databaseEnabled = true
                mediaPlaybackRequiresUserGesture = false; allowFileAccess = true; allowContentAccess = true
                mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
                setSupportZoom(false); builtInZoomControls = false; displayZoomControls = false
            }
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(AndroidBridge(), "AndroidBridge")
            setDownloadListener { url, _, _, _, _ ->
                if (url.contains("/api/debug/log")) AndroidBridge().exportLogs("")
                else runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            }
            webChromeClient = object : WebChromeClient() {
                override fun getDefaultVideoPoster(): android.graphics.Bitmap {
                    return android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
                }
                override fun onShowCustomView(view: View?, callback: CustomViewCallback?) {
                    if (view == null) return
                    if (customView != null) {
                        callback?.onCustomViewHidden()
                        return
                    }
                    customView = view
                    customViewCallback = callback
                    rootLayout.addView(view, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
                    ))
                    val ctrl = WindowInsetsControllerCompat(window, window.decorView)
                    ctrl.hide(WindowInsetsCompat.Type.systemBars())
                    ctrl.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
                override fun onHideCustomView() {
                    customView?.let { rootLayout.removeView(it) }
                    customView = null
                    customViewCallback?.onCustomViewHidden()
                    customViewCallback = null
                    WindowInsetsControllerCompat(window, window.decorView).show(WindowInsetsCompat.Type.systemBars())
                }
                override fun onShowFileChooser(vw: WebView?, cb: ValueCallback<Array<Uri>>?, params: FileChooserParams?): Boolean {
                    fileChooserCallback?.onReceiveValue(null)
                    fileChooserCallback = cb
                    val accepts = params?.acceptTypes?.filter { it.isNotBlank() } ?: emptyList()
                    val isImageOnly = accepts.isNotEmpty() && accepts.all { it.startsWith("image/") }
                    val intent = if (isImageOnly) {
                        runCatching { params?.createIntent() }.getOrNull() ?: Intent(Intent.ACTION_GET_CONTENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "image/*"
                        }
                    } else {
                        Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE); type = "*/*"
                        }
                    }
                    return try {
                        fileChooserLauncher.launch(Intent.createChooser(intent, "Select file"))
                        true
                    } catch (e: Exception) {
                        fileChooserCallback = null; false
                    }
                }
                override fun onJsAlert(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("ReTube").setMessage(message ?: "")
                        .setPositiveButton("OK") { _, _ -> result?.confirm() }
                        .setOnCancelListener { result?.cancel() }.show()
                    return true
                }
                override fun onJsConfirm(view: WebView?, url: String?, message: String?, result: JsResult?): Boolean {
                    AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("ReTube").setMessage(message ?: "")
                        .setPositiveButton("Yes") { _, _ -> result?.confirm() }
                        .setNegativeButton("Cancel") { _, _ -> result?.cancel() }
                        .setOnCancelListener { result?.cancel() }.show()
                    return true
                }
                override fun onJsPrompt(view: WebView?, url: String?, message: String?, defaultValue: String?, result: JsPromptResult?): Boolean {
                    val input = EditText(this@MainActivity).apply { setText(defaultValue ?: ""); setPadding(36, 24, 36, 24) }
                    AlertDialog.Builder(this@MainActivity, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                        .setTitle("ReTube").setMessage(message ?: "").setView(input)
                        .setPositiveButton("OK") { _, _ -> result?.confirm(input.text.toString()) }
                        .setNegativeButton("Cancel") { _, _ -> result?.cancel() }
                        .setOnCancelListener { result?.cancel() }.show()
                    return true
                }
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
                    view?.evaluateJavascript(INJECT_JS, null)
                    pageLoadedOnce = true
                    tryDismissBootSplash()
                }
            }
            loadUrl("http://127.0.0.1:$bridgePort/")
        }

        mainCol.addView(topBarScrim)
        mainCol.addView(webView)
        mainCol.addView(bottomBarScrim)
        rootLayout.addView(mainCol)
        setContentView(rootLayout)
        showRetroBootSplash()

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
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.parseColor("#1A1A22"))
            layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(24, 16, 16, 16); setBackgroundColor(Color.parseColor("#111118"))
        }
        topBar.addView(TextView(this).apply {
            text = "Sign in to Google / YouTube Music"; setTextColor(Color.WHITE); textSize = 15f
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        topBar.addView(Button(this).apply { text = "Close"; setOnClickListener { closeGoogleLoginOverlay() } })
        val lWeb = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.javaScriptEnabled = true; settings.domStorageEnabled = true
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView?, url: String?) {
                    if (captured || url == null) return
                    if (url.contains("music.youtube.com")) {
                        val c = CookieManager.getInstance().getCookie("https://music.youtube.com") ?: ""
                        if (c.contains("SAPISID=") || c.contains("__Secure-3PAPISID=")) {
                            captured = true; LocalBridgeServer.onGoogleCookie(c)
                            closeGoogleLoginOverlay(); webView.reload()
                        }
                    }
                }
            }
            loadUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com")
        }
        overlay.addView(topBar); overlay.addView(lWeb); rootLayout.addView(overlay)
        loginOverlay = overlay; loginWebView = lWeb
    }

    private fun closeGoogleLoginOverlay() {
        loginWebView?.stopLoading(); loginWebView?.destroy(); loginWebView = null
        loginOverlay?.let { rootLayout.removeView(it) }; loginOverlay = null
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (isVideoPlaying && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isInPictureInPictureMode) {
            runCatching {
                val params = android.app.PictureInPictureParams.Builder()
                    .setAspectRatio(android.util.Rational(16, 9))
                    .build()
                enterPictureInPictureMode(params)
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        topBarScrim.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        bottomBarScrim.visibility = if (isInPictureInPictureMode) View.GONE else View.VISIBLE
        runCatching {
            webView.evaluateJavascript("window.dispatchEvent(new CustomEvent('rt-pip-changed',{detail:{inPip:${isInPictureInPictureMode}}}));", null)
        }
    }

    private fun tryDismissBootSplash() {
        val v = bootSplashView ?: return
        if (!splashAnimDone || !pageLoadedOnce) return
        bootSplashView = null
        v.animate()
            .alpha(0f)
            .scaleX(1.06f)
            .scaleY(1.06f)
            .setDuration(180L)
            .withEndAction { runCatching { rootLayout.removeView(v) } }
            .start()
    }

    private fun showRetroBootSplash() {
        val dp = resources.displayMetrics.density
        val overlay = object : FrameLayout(this) {
            private val scanPaint = android.graphics.Paint().apply {
                color = Color.argb(26, 255, 255, 255)
                strokeWidth = dp.coerceAtLeast(1f)
            }
            override fun dispatchDraw(canvas: android.graphics.Canvas) {
                super.dispatchDraw(canvas)
                var y = 0f
                val step = 4f * dp
                while (y < height) {
                    canvas.drawLine(0f, y, width.toFloat(), y, scanPaint)
                    y += step
                }
            }
        }.apply {
            setBackgroundColor(Color.parseColor("#0B0D11"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
            isClickable = true
        }

        val crtBeam = View(this).apply {
            setBackgroundColor(Color.parseColor("#8CF7FF"))
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (3 * dp).toInt(), Gravity.CENTER
            )
            scaleX = 0.04f
            alpha = 0.95f
        }
        overlay.addView(crtBeam)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER
            )
            alpha = 0f
            scaleX = 0.86f
            scaleY = 0.86f
        }

        val iconFrame = FrameLayout(this).apply {
            val pad = (6 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#11161F"))
                setStroke((2 * dp).toInt(), Color.parseColor("#58F2C6"))
                cornerRadius = 18f * dp
            }
            layoutParams = LinearLayout.LayoutParams((92 * dp).toInt(), (92 * dp).toInt()).apply {
                bottomMargin = (14 * dp).toInt()
            }
        }
        val iconImg = android.widget.ImageView(this).apply {
            setImageResource(R.mipmap.ic_launcher)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            )
        }
        iconFrame.addView(iconImg)
        col.addView(iconFrame)

        val titleTv = TextView(this).apply {
            text = "RETUBE // OS"
            setTextColor(Color.parseColor("#E6F4FF"))
            textSize = 18f
            typeface = android.graphics.Typeface.MONOSPACE
            letterSpacing = 0.14f
            gravity = Gravity.CENTER
        }
        col.addView(titleTv)

        val subTv = TextView(this).apply {
            text = "> BOOT AUDIO CORE..."
            setTextColor(Color.parseColor("#58F2C6"))
            textSize = 11.5f
            typeface = android.graphics.Typeface.MONOSPACE
            gravity = Gravity.CENTER
            setPadding(0, (6 * dp).toInt(), 0, (12 * dp).toInt())
        }
        col.addView(subTv)

        val barFrame = FrameLayout(this).apply {
            val pad = (3 * dp).toInt()
            setPadding(pad, pad, pad, pad)
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#080A0E"))
                setStroke((1.5f * dp).toInt(), Color.parseColor("#3B4A5E"))
                cornerRadius = 4f * dp
            }
            layoutParams = LinearLayout.LayoutParams((184 * dp).toInt(), (14 * dp).toInt())
        }
        val barFill = View(this).apply {
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor("#58F2C6"))
                cornerRadius = 2f * dp
            }
            layoutParams = FrameLayout.LayoutParams(1, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        barFrame.addView(barFill)
        col.addView(barFrame)

        overlay.addView(col)
        rootLayout.addView(overlay)
        bootSplashView = overlay

        crtBeam.animate().scaleX(1f).setDuration(130L).withEndAction {
            crtBeam.animate().alpha(0f).scaleY(28f).setDuration(120L).start()
        }.start()

        col.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setStartDelay(100L)
            .setDuration(220L)
            .setInterpolator(android.view.animation.OvershootInterpolator(1.25f))
            .start()

        val maxBarW = (176 * dp).toInt()
        val anim = android.animation.ValueAnimator.ofInt(1, maxBarW).apply {
            startDelay = 180L
            duration = 520L
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { va ->
                val lp = barFill.layoutParams
                lp.width = va.animatedValue as Int
                barFill.layoutParams = lp
                if (va.animatedFraction > 0.72f) subTv.text = "> SYSTEM READY [OK]"
            }
        }
        anim.start()

        overlay.postDelayed({
            splashAnimDone = true
            tryDismissBootSplash()
        }, 820L)
        overlay.postDelayed({
            splashAnimDone = true
            pageLoadedOnce = true
            tryDismissBootSplash()
        }, 1500L)
    }

    override fun onDestroy() {
        if (activeInstance === this) activeInstance = null
        super.onDestroy()
    }

    companion object {
        @Volatile var activeInstance: MainActivity? = null

        fun dispatchMediaCommand(cmd: String, arg: Long = 0L) {
            val act = activeInstance ?: return
            val js = when (cmd) {
                "play" -> "if(typeof audio!=='undefined') audio.play().catch(function(){});"
                "pause" -> "if(typeof audio!=='undefined') audio.pause();"
                "toggle" -> "if(typeof togglePlay==='function') togglePlay(); else if(typeof audio!=='undefined'){ if(audio.paused) audio.play().catch(function(){}); else audio.pause(); }"
                "next" -> "if(typeof nextTrack==='function') nextTrack();"
                "prev" -> "if(typeof prevTrack==='function') prevTrack();"
                "seek" -> "if(typeof audio!=='undefined' && isFinite(audio.duration)){ audio.currentTime = " + (arg / 1000.0) + "; }"
                else -> return
            }
            act.runOnUiThread { runCatching { act.webView.evaluateJavascript(js, null) } }
        }

        private val INJECT_JS = """
            (function(){
              if (!document.getElementById('rtAndroidAppCss')) {
                var st = document.createElement('style');
                st.id = 'rtAndroidAppCss';
                st.textContent = [
                  'html { overflow-y: auto !important; overflow-x: clip !important; touch-action: pan-y; }',
                  'body:not(.video-mode) { overflow-y: visible !important; overflow-x: clip !important; }',
                  '#container, .box-white, .shelf-section { overflow-x: clip !important; overflow-y: visible !important; }',
                  '.h-scroll-row, #mobileLibBar { overflow-x: auto !important; touch-action: pan-x pan-y; }',
                  '* { -webkit-tap-highlight-color: transparent; }',
                  '.banner-np-bar { padding: 5px 8px; margin: 6px 0; font-size: 10px; border-radius: 6px; display: flex; justify-content: space-between; align-items: center; gap: 6px; }',
                  'body .card-banner-classic .badge-pill { background: #FFE066 !important; color: #000 !important; border: 1px solid #B8860B !important; border-radius: 3px !important; box-shadow: none !important; }',
                  'body .card-banner-classic .banner-np-bar { background: #0F1F0F !important; color: #66FF66 !important; border: 1px inset #5C7A5C !important; font-family: "Courier New", monospace !important; }',
                  'body .card-banner-aero .badge-pill { background: linear-gradient(180deg,#E8FAFF 0%,#AEE7FF 52%,#7AD4FA 100%) !important; color: #003355 !important; border: 1px solid #2A93C9 !important; border-radius: 12px !important; box-shadow: inset 0 1px 0 #FFF !important; }',
                  'body .card-banner-aero .banner-np-bar { background: rgba(232,250,255,0.84) !important; color: #00385E !important; border: 1px solid #48B2E8 !important; box-shadow: inset 0 1px 0 rgba(255,255,255,0.9) !important; }',
                  'body .card-banner-metro .badge-pill { background: #0078D7 !important; color: #FFF !important; border: none !important; border-radius: 0 !important; }',
                  'body .card-banner-metro .banner-np-bar { background: #1B1B1B !important; color: #FFF !important; border-left: 3px solid #00A4EF !important; border-radius: 0 !important; }',
                  'body .card-banner-fmetro .badge-pill { background: linear-gradient(180deg,#2C4A1A 0%,#15260C 100%) !important; color: #B8FF2E !important; border: 1px solid #8CE600 !important; border-radius: 10px !important; }',
                  'body .card-banner-fmetro .banner-np-bar { background: rgba(12,26,8,0.88) !important; color: #B8FF2E !important; border: 1px solid #76D600 !important; }',
                  'body .card-banner-emo .badge-pill { background: #2D0C24 !important; color: #FF77C8 !important; border: 1px solid #FF007F !important; border-radius: 2px !important; }',
                  'body .card-banner-emo .banner-np-bar { background: rgba(20,6,18,0.9) !important; color: #FF88D1 !important; border: 1px solid #FF007F !important; }',
                  'body .card-banner-squiddle .badge-pill { background: linear-gradient(180deg,#FFF0FA 0%,#F2B8E8 100%) !important; color: #4A0055 !important; border: 1.5px solid #B546A6 !important; border-radius: 12px !important; }',
                  'body .card-banner-squiddle .banner-np-bar { background: rgba(65,12,82,0.86) !important; color: #FFE0FA !important; border: 1.5px solid #F08CE0 !important; }',
                  'body .card-banner-roblox .badge-pill { background: #E3F0FF !important; color: #003399 !important; border: 1px solid #4A7EC7 !important; border-radius: 2px !important; }',
                  'body .card-banner-roblox .banner-np-bar { background: #F5F7FA !important; color: #111 !important; border: 1px solid #999 !important; border-radius: 2px !important; }',
                  'body .card-banner-myou .badge-pill { background: rgba(255,255,255,0.14) !important; color: #FFE4EE !important; border: 1px solid rgba(247,181,206,0.45) !important; border-radius: 14px !important; }',
                  'body .card-banner-myou .banner-np-bar { background: rgba(24,14,22,0.82) !important; color: #FFE4EE !important; border: 1px solid rgba(247,181,206,0.35) !important; border-radius: 10px !important; }',
                  '.banner-stage > div:not(.banner-stickers-layer) { position: relative !important; z-index: 3 !important; }',
                  'body .card-banner-aero > div:not(.banner-stickers-layer), body .card-banner-metro > div:not(.banner-stickers-layer), body .card-banner-classic > div:not(.banner-stickers-layer), body .card-banner-roblox > div:not(.banner-stickers-layer), body .card-banner-squiddle > div:not(.banner-stickers-layer) { text-shadow: 0 1px 2px rgba(255,255,255,0.92), 0 0 6px rgba(255,255,255,0.75); }',
                  'body .card-banner-emo > div:not(.banner-stickers-layer), body .card-banner-fmetro > div:not(.banner-stickers-layer), body .card-banner-myou > div:not(.banner-stickers-layer) { text-shadow: 0 1px 3px rgba(0,0,0,0.92), 0 0 6px rgba(0,0,0,0.75); }',
                  '#rtPlModal { position:fixed; inset:0; z-index:9999; background:rgba(0,0,0,0.62); display:none; align-items:center; justify-content:center; padding:16px; }',
                  '#rtPlModal.open { display:flex; }',
                  '#rtPlCard { width:100%; max-width:380px; max-height:80vh; display:flex; flex-direction:column; background:var(--bg-box); color:var(--text-main); border:2px solid var(--border-box); border-radius:14px; overflow:hidden; box-shadow:0 14px 40px rgba(0,0,0,0.55); }',
                  '#rtPlHead { padding:12px 14px; font-weight:800; font-size:14px; border-bottom:1px solid var(--border-main); display:flex; justify-content:space-between; align-items:center; background:var(--bg-alt); }',
                  '#rtPlList { padding:10px; overflow-y:auto; display:flex; flex-direction:column; gap:6px; }',
                  '.rt-pl-item { display:flex; align-items:center; gap:10px; padding:8px 10px; border-radius:10px; border:1px solid var(--border-main); background:var(--bg-alt); color:var(--text-main); cursor:pointer; text-align:left; font-family:inherit; font-size:13px; font-weight:700; }'
                ].join('\n');
                document.head.appendChild(st);
              }
              window.pywebview = window.pywebview || {
                api: {
                  open_google_login: function(){ AndroidBridge.openGoogleLogin(); return Promise.resolve({ok:true}); },
                  open_external_url: function(u){ AndroidBridge.openExternalUrl(String(u||'')); return Promise.resolve({ok:true}); },
                  export_logs: function(l){ AndroidBridge.exportLogs(Array.isArray(l)?l.join('\n'):String(l||'')); return Promise.resolve({ok:true, path:'Downloads'}); }
                }
              };
              function rgbToHex(s){
                var m = String(s||'').match(/rgba?\((\d+),\s*(\d+),\s*(\d+)(?:,\s*([\d.]+))?/);
                if (!m || (m[4] !== undefined && parseFloat(m[4]) === 0)) return null;
                return '#' + [1,2,3].map(function(i){ return ('0'+parseInt(m[i],10).toString(16)).slice(-2); }).join('');
              }
              function syncBars(){
                var cls = document.body.className || '';
                var map = {
                  'theme-xp': ['#0054E3','#ECE9D8'], 'theme-aero': ['#1D79B8','#DDF3FF'],
                  'theme-fmetro': ['#12260C','#12260C'], 'theme-winamp': ['#1E2229','#1E2229'],
                  'theme-squiddle': ['#B96EC8','#F7DDF4'], 'theme-emo': ['#1A0B18','#1A0B18'],
                  'theme-roblox': ['#1E5AA8','#E6E6E6'], 'theme-myou': ['#241720','#241720']
                };
                var topH = '#336699', botH = '#EEF2F7';
                Object.keys(map).forEach(function(k){ if (cls.indexOf(k) >= 0){ topH = map[k][0]; botH = map[k][1]; } });
                var tb = document.getElementById('mobileTopBar'), bn = document.getElementById('mobileBottomNav');
                var tRgb = tb ? rgbToHex(getComputedStyle(tb).backgroundColor) : null;
                var bRgb = bn ? rgbToHex(getComputedStyle(bn).backgroundColor) : null;
                AndroidBridge.setSystemBarsColor(tRgb || topH, bRgb || botH);
              }
              syncBars(); setTimeout(syncBars, 350);
              new MutationObserver(syncBars).observe(document.body, { attributes: true, attributeFilter: ['class', 'style'] });
              if (!document.getElementById('rtPlModal')) {
                var m = document.createElement('div'); m.id = 'rtPlModal';
                m.onclick = function(e){ if (e.target === m) m.classList.remove('open'); };
                m.innerHTML = '<div id="rtPlCard"><div id="rtPlHead"><span id="rtPlTitle">Add to Playlist</span><button id="rtPlClose" class="btn-classic">✕</button></div><div id="rtPlList"></div></div>'; m.querySelector('#rtPlClose').onclick = function(){ m.classList.remove('open'); };
                document.body.appendChild(m);
              }
              window.addToPlaylistPrompt = async function(idx){
                var track = (typeof currentTracks !== 'undefined') ? currentTracks[idx] : null;
                if (!track) return;
                var list = [];
                try { list = await (await fetch('/api/playlists')).json(); if (!Array.isArray(list)) list = []; } catch(e) { list = []; }
                var modal = document.getElementById('rtPlModal');
                var box = document.getElementById('rtPlList');
                document.getElementById('rtPlTitle').textContent = 'Add: ' + (track.title || 'Track').slice(0, 28);
                if (!list.length) {
                  box.innerHTML = '<div style="padding:14px;text-align:center;">No playlists yet. Create one in Library first!</div>';
                } else {
                  box.innerHTML = list.map(function(pl, i){
                    var th = (pl.thumbnails && pl.thumbnails.length) ? pl.thumbnails[pl.thumbnails.length-1].url : '';
                    return '<button class="rt-pl-item" data-i="'+i+'">' +
                      (th ? '<img src="'+th+'" style="width:36px;height:36px;border-radius:6px;object-fit:cover;">' : '') +
                      '<span style="flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;">'+(pl.title||'Playlist').replace(/</g,'&lt;')+'</span></button>';
                  }).join('');
                  box.querySelectorAll('.rt-pl-item').forEach(function(btn){
                    btn.onclick = async function(){
                      var pl = list[parseInt(btn.getAttribute('data-i'),10)];
                      btn.disabled = true; btn.style.opacity = '0.6';
                      try {
                        var r = await (await fetch('/api/playlists/add_track', { method:'POST', headers:{'Content-Type':'application/json'}, body:JSON.stringify({playlistId: pl.playlistId, track: track}) })).json();
                        modal.classList.remove('open');
                        alert(r.ok ? ('Added to "' + pl.title + '"!') : ('Error: ' + (r.error || 'Failed')));
                      } catch(e){ modal.classList.remove('open'); alert('Error adding track'); }
                    };
                  });
                }
                modal.classList.add('open');
              };
              var vBtn = document.getElementById('mobnav-video');
              if (vBtn) vBtn.addEventListener('click', function(){
                setTimeout(function(){
                  var fr = document.getElementById('mytubeFrame');
                  if (fr && (!fr.src || fr.src === 'about:blank')) fr.src = window.location.origin + '/video';
                }, 150);
              });
            })();
        """.trimIndent()
    }
}
