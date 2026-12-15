package au.tenon.owner.ui

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import au.tenon.owner.Admin
import au.tenon.owner.St

/**
 * The full portal, inside the app. It gets a short-lived cookie rather than the phone's key, can't
 * leave the portal's own address, and keeps nothing on the phone once it is closed.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable fun AdminPage(admin: Admin, base: String, close: () -> Unit) {
    var attempt by remember { mutableIntStateOf(0) }
    var cookie by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<WebView?>(null) }
    LaunchedEffect(attempt) {
        failed = false
        cookie = null
        cookie = admin.load { webCookie() }
        if (cookie == null) failed = true
    }
    BackHandler { web?.takeIf { it.canGoBack() }?.goBack() ?: close() }
    Column(Modifier.fillMaxSize().imePadding()) {
        TopBar("Admin page", "Full portal, inside the app", close = true, onBack = close)
        val c = cookie
        if (failed) Box(Modifier.padding(12.dp)) { Banner(St.Warn, "That didn’t load", "Check this phone is on your home Wi-Fi or Tailscale.", "Try again") { attempt++ } }
        else if (c == null) Small("Loading…", Modifier.padding(16.dp))
        else AndroidView(
            modifier = Modifier.fillMaxSize().navigationBarsPadding(),
            factory = { context ->
                WebView(context).apply {
                    web = this
                    settings.javaScriptEnabled = true
                    settings.cacheMode = WebSettings.LOAD_NO_CACHE
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = !request.url.toString().startsWith("$base/app/portal/")
                        override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) { if (request.isForMainFrame) failed = true }
                    }
                    CookieManager.getInstance().setCookie("$base/app/", c) { loadUrl("$base/app/portal/") }
                }
            },
            onRelease = {
                web = null
                it.clearCache(true)
                it.destroy()
                CookieManager.getInstance().removeAllCookies(null)
            },
        )
    }
}
