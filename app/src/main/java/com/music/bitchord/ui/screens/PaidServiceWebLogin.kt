package com.music.bitchord.ui.screens

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Message
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.music.bitchord.R
import com.music.bitchord.data.sources.SourceKind
import com.music.bitchord.data.sources.paid.PaidAccountStore
import com.music.bitchord.data.sources.paid.deezer.DeezerAuth
import com.music.bitchord.data.sources.paid.qobuz.QobuzAuth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.URI
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Full-screen in-app WebView login for [SourceKind.QOBUZ] and [SourceKind.DEEZER].
 *
 * Hosted directly in `MainActivity` (outside `hazeSource`) with `FLAG_SECURE` enabled.
 * Cookie safety: on close, ONLY `*.qobuz.com` or `*.deezer.com` cookies are expired —
 * global `WebStorage.deleteAllData()` and `CookieManager.removeAllCookies()` are NEVER called,
 * so YouTube Music and Spotify sessions in BitChord remain untouched.
 */
@Composable
fun PaidServiceWebLoginScreen(
    kind: SourceKind,
    onSignedIn: () -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var loading by remember { mutableStateOf(true) }
    var verifying by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    BackHandler { onClose() }

    // Protect credentials from screenshots / recents while the login WebView is visible.
    DisposableEffect(context) {
        val activity = context.findActivity()
        val window = activity?.window
        val hadSecure = window != null && (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose {
            if (!hadSecure) window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        }
    }

    fun handleCaptured(secret: String) {
        if (verifying) return
        verifying = true
        errorMessage = null
        scope.launch {
            val meta = withContext(Dispatchers.IO) {
                runCatching {
                    when (kind) {
                        SourceKind.QOBUZ -> QobuzAuth.verify(secret)
                        SourceKind.DEEZER -> DeezerAuth.verify(secret)
                        else -> null
                    }
                }.getOrNull()
            }
            if (meta != null) {
                when (kind) {
                    SourceKind.QOBUZ -> PaidAccountStore.signInQobuz(secret, null, meta)
                    SourceKind.DEEZER -> PaidAccountStore.signInDeezer(secret, meta)
                    else -> Unit
                }
                onSignedIn()
            } else {
                verifying = false
                errorMessage = context.getString(R.string.paid_invalid_credentials)
            }
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onClose) {
                    Icon(
                        Icons.Rounded.Close,
                        contentDescription = stringResource(R.string.close),
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
                Text(
                    text = stringResource(R.string.paid_sign_in_title, kind.label),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onBackground,
                )
            }
            if (loading || verifying) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            errorMessage?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                )
            }
            when (kind) {
                SourceKind.QOBUZ -> QobuzWebViewBody(
                    onToken = ::handleCaptured,
                    onLoading = { loading = it },
                    onError = { errorMessage = context.getString(R.string.paid_web_load_failed) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                )
                SourceKind.DEEZER -> DeezerWebViewBody(
                    onArl = ::handleCaptured,
                    onLoading = { loading = it },
                    onError = { errorMessage = context.getString(R.string.paid_web_load_failed) },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .navigationBarsPadding(),
                )
                else -> Unit
            }
        }
    }
}

private const val QOBUZ_LOGIN_URL = "https://play.qobuz.com/login"
private const val QOBUZ_UA =
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"

private val QOBUZ_EXTRACT_JS = """
    (function(){
      try {
        var t = null;
        var raw = localStorage.getItem('localuser');
        if (raw) {
          try {
            var u = JSON.parse(raw);
            if (u && u.token) t = String(u.token);
          } catch (e) {}
          if (!t) {
            var m = /"token"\s*:\s*"([^"]+)"/.exec(raw);
            if (m) t = m[1];
          }
        }
        if (!t) t = localStorage.getItem('user_auth_token');
        if (!t) t = sessionStorage.getItem('user_auth_token');
        return t || null;
      } catch (e) {
        return null;
      }
    })()
""".trimIndent()

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun QobuzWebViewBody(
    onToken: (String) -> Unit,
    onLoading: (Boolean) -> Unit,
    onError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnToken = rememberUpdatedState(onToken)
    val currentOnLoading = rememberUpdatedState(onLoading)
    val currentOnError = rememberUpdatedState(onError)
    val delivered = remember { AtomicBoolean(false) }

    val webView = remember(context) {
        fun deliver(raw: String?) {
            if (delivered.get()) return
            val token = parseJsString(raw) ?: return
            if (delivered.compareAndSet(false, true)) currentOnToken.value(token)
        }
        WebView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.userAgentString = QOBUZ_UA
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            @Suppress("DEPRECATION")
            settings.saveFormData = false
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    return !isAllowedHost(request.url?.toString(), "qobuz.com")
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    currentOnLoading.value(true)
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    currentOnLoading.value(false)
                    view.evaluateJavascript(QOBUZ_EXTRACT_JS) { raw -> deliver(raw) }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (!request.isForMainFrame) return
                    currentOnLoading.value(false)
                    if (!delivered.get()) currentOnError.value()
                }
            }
            loadUrl(QOBUZ_LOGIN_URL)
        }
    }

    LaunchedEffect(webView) {
        while (isActive && !delivered.get()) {
            delay(1_200L)
            webView.evaluateJavascript(QOBUZ_EXTRACT_JS) { raw ->
                val token = parseJsString(raw)
                if (token != null && delivered.compareAndSet(false, true)) {
                    currentOnToken.value(token)
                }
            }
        }
    }

    DisposableEffect(webView) {
        onDispose {
            // Clear ONLY Qobuz's own origin storage and cookies — never global WebStorage.deleteAllData()!
            runCatching { webView.evaluateJavascript("try{localStorage.clear();sessionStorage.clear();}catch(e){}", null) }
            runCatching { webView.stopLoading() }
            runCatching { webView.clearHistory() }
            runCatching { webView.removeAllViews() }
            runCatching { webView.destroy() }
            expireHostCookies(
                urls = listOf("https://play.qobuz.com", "https://www.qobuz.com", "https://qobuz.com"),
                domain = ".qobuz.com",
                knownNames = listOf("qobuz_session", "qobuz_token", "user_auth_token", "localuser", "session_id", "ip"),
            )
        }
    }

    AndroidView(factory = { webView }, modifier = modifier)
}

private const val DEEZER_LOGIN_URL = "https://www.deezer.com/login"
private const val DEEZER_COOKIE_URL = "https://www.deezer.com"
private val DEEZER_ARL_REGEX = Regex("""(?:^|;\s*)arl=([0-9a-fA-F]{150,220})(?:;|$)""")

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun DeezerWebViewBody(
    onArl: (String) -> Unit,
    onLoading: (Boolean) -> Unit,
    onError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val currentOnArl = rememberUpdatedState(onArl)
    val currentOnLoading = rememberUpdatedState(onLoading)
    val currentOnError = rememberUpdatedState(onError)
    val delivered = remember { AtomicBoolean(false) }

    fun scanCookies() {
        if (delivered.get()) return
        val cookie = runCatching { CookieManager.getInstance().getCookie(DEEZER_COOKIE_URL) }.getOrNull() ?: return
        val arl = DEEZER_ARL_REGEX.find(cookie)?.groupValues?.get(1) ?: return
        if (delivered.compareAndSet(false, true)) currentOnArl.value(arl)
    }

    val webView = remember(context) {
        WebView(context).apply {
            setBackgroundColor(Color.TRANSPARENT)
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            @Suppress("DEPRECATION")
            settings.saveFormData = false
            webChromeClient = object : WebChromeClient() {
                override fun onCreateWindow(
                    view: WebView,
                    isDialog: Boolean,
                    isUserGesture: Boolean,
                    resultMsg: Message,
                ): Boolean = false
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    scanCookies()
                    if (delivered.get() || !isAllowedHost(request.url?.toString(), "deezer.com")) return true
                    return false
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: Bitmap?) {
                    currentOnLoading.value(true)
                    scanCookies()
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    currentOnLoading.value(false)
                    scanCookies()
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (!request.isForMainFrame) return
                    currentOnLoading.value(false)
                    if (!delivered.get()) currentOnError.value()
                }
            }
            loadUrl(DEEZER_LOGIN_URL)
        }
    }

    LaunchedEffect(webView) {
        while (isActive && !delivered.get()) {
            delay(400L)
            scanCookies()
        }
        if (delivered.get()) runCatching { webView.stopLoading() }
    }

    DisposableEffect(webView) {
        onDispose {
            runCatching { webView.stopLoading() }
            runCatching { webView.clearHistory() }
            runCatching { webView.removeAllViews() }
            runCatching { webView.destroy() }
            expireHostCookies(
                urls = listOf(DEEZER_COOKIE_URL, "https://connect.deezer.com", "https://deezer.com"),
                domain = ".deezer.com",
                knownNames = listOf(
                    "arl", "sid", "dzr_uniq_id", "_abck", "bm_sz", "bm_sv",
                    "ak_bmsc", "dzr_session", "dzr_remember_token",
                ),
            )
        }
    }

    AndroidView(factory = { webView }, modifier = modifier)
}

private fun parseJsString(raw: String?): String? {
    val text = raw?.trim().orEmpty()
    if (text.length < 2 || text == "null" || !text.startsWith('"') || !text.endsWith('"')) return null
    val inner = text.substring(1, text.length - 1)
        .replace("\\\"", "\"")
        .replace("\\\\", "\\")
        .trim()
    if (inner.isEmpty() || inner.length > 512) return null
    if (inner.any { it.code < 0x21 || it.code > 0x7e }) return null
    return inner
}

private fun isAllowedHost(url: String?, baseDomain: String): Boolean {
    if (url.isNullOrBlank()) return false
    val uri = runCatching { URI(url) }.getOrNull() ?: return false
    if (!uri.scheme.equals("https", ignoreCase = true)) return false
    val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
    return host == baseDomain || host.endsWith(".$baseDomain")
}

private fun expireHostCookies(urls: List<String>, domain: String, knownNames: List<String>) {
    val manager = runCatching { CookieManager.getInstance() }.getOrNull() ?: return
    for (url in urls) {
        val existing = runCatching { manager.getCookie(url) }.getOrNull()
        val parsed = existing?.split(';')?.mapNotNull { part ->
            val idx = part.indexOf('=')
            if (idx > 0) part.substring(0, idx).trim().takeIf { it.isNotEmpty() } else null
        }.orEmpty()
        for (name in (parsed + knownNames).distinct()) {
            runCatching {
                manager.setCookie(url, "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Domain=$domain; Secure")
                manager.setCookie(url, "$name=; Max-Age=0; Expires=Thu, 01 Jan 1970 00:00:00 GMT; Path=/; Secure")
            }
        }
    }
    runCatching { manager.flush() }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
