package com.retube.nativeapp

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val port = LocalBridgeServer.ensureStarted(applicationContext)
        setContent { ReTubeHybridHost(port) }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ReTubeHybridHost(port: Int) {
    val ctx = LocalContext.current
    var showGoogleLogin by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    BackHandler(enabled = true) {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) wv.goBack()
    }

    Box(Modifier.fillMaxSize().background(Color(0xFF0A246A)).statusBarsPadding().navigationBarsPadding()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { context ->
                WebView(context).apply {
                    webViewRef = this
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.mediaPlaybackRequiresUserGesture = false
                    settings.allowFileAccess = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webChromeClient = WebChromeClient()

                    addJavascriptInterface(object {
                        @JavascriptInterface
                        fun openGoogleLogin() { post { showGoogleLogin = true } }
                        @JavascriptInterface
                        fun openExternalUrl(u: String) {
                            runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u))) }
                        }
                        @JavascriptInterface
                        fun updateMediaState(t: String, a: String, c: String, p: Boolean, d: Long, pos: Long) {}
                        @JavascriptInterface
                        fun exportLogs(txt: String) {}
                    }, "AndroidBridge")

                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            view?.evaluateJavascript(
                                """
                                (function(){
                                  window.pywebview = window.pywebview || {
                                    api: {
                                      open_google_login: function(){ AndroidBridge.openGoogleLogin(); return Promise.resolve({ok:true}); },
                                      open_external_url: function(u){ AndroidBridge.openExternalUrl(String(u||'')); return Promise.resolve({ok:true}); },
                                      export_logs: function(l){ AndroidBridge.exportLogs(String(l||'')); return Promise.resolve({ok:true}); }
                                    }
                                  };
                                })();
                                """.trimIndent(), null
                            )
                        }
                    }
                    loadUrl("http://127.0.0.1:$port/")
                }
            }
        )
    }

    if (showGoogleLogin) {
        GoogleLoginDialog(
            onDismiss = { showGoogleLogin = false },
            onCookie = { cookie ->
                showGoogleLogin = false
                LocalBridgeServer.onGoogleCookie(cookie)
                webViewRef?.reload()
            }
        )
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GoogleLoginDialog(onDismiss: () -> Unit, onCookie: (String) -> Unit) {
    var captured by remember { mutableStateOf(false) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(topBar = {
            Row(Modifier.fillMaxWidth().background(Color(0xFF1A1A22)).statusBarsPadding().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("Sign in to Google / YouTube Music", color = Color.White, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Close", color = Color.White) }
            }
        }) { pad ->
            AndroidView(modifier = Modifier.fillMaxSize().padding(pad), factory = { ctx ->
                WebView(ctx).apply {
                    settings.javaScriptEnabled = true; settings.domStorageEnabled = true
                    CookieManager.getInstance().setAcceptCookie(true)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                    webViewClient = object : WebViewClient() {
                        override fun onPageFinished(view: WebView?, url: String?) {
                            if (captured || url == null) return
                            if (url.contains("music.youtube.com")) {
                                val c = CookieManager.getInstance().getCookie("https://music.youtube.com") ?: ""
                                if (c.contains("SAPISID=") || c.contains("__Secure-3PAPISID=")) { captured = true; onCookie(c) }
                            }
                        }
                    }
                    loadUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com")
                }
            })
        }
    }
}
