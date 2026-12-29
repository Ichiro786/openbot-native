package bot.openbot.nativeapp.ui.settings

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import bot.openbot.nativeapp.protocol.CallbackValidation
import bot.openbot.nativeapp.protocol.isLoopbackUrl
import bot.openbot.nativeapp.protocol.safeAuthorizationUrl
import bot.openbot.nativeapp.protocol.validateCallback
import java.io.ByteArrayInputStream
import java.net.URI
import java.util.concurrent.atomic.AtomicBoolean

internal sealed interface AuthNavigationDecision {
    data class Intercepted(val valid: CallbackValidation.Valid) : AuthNavigationDecision
    data class CallbackMismatch(val invalid: CallbackValidation.Invalid) : AuthNavigationDecision
    data object WebViewDisallowed : AuthNavigationDecision
    data object AllowInWebView : AuthNavigationDecision
    data object IgnoreUnsafe : AuthNavigationDecision
}

internal fun isWebViewDisallowedUrl(url: String?): Boolean {
    val raw = url?.trim().orEmpty()
    if (raw.isEmpty()) return false
    val lower = raw.lowercase()
    return "disallowed_useragent" in lower ||
        ("accounts.google.com" in lower && "/rejected" in lower)
}

internal fun isWebViewDisallowedText(text: String?): Boolean {
    val lower = text?.lowercase().orEmpty()
    if (lower.isEmpty()) return false
    return "disallowed_useragent" in lower ||
        "this browser or app may not be secure" in lower ||
        "use a more secure browser" in lower
}

internal fun classifyAuthNavigation(
    authorizationUrl: String?,
    candidateUrl: String,
    requireState: Boolean = true,
): AuthNavigationDecision {
    val trimmed = candidateUrl.trim()
    if (isWebViewDisallowedUrl(trimmed)) return AuthNavigationDecision.WebViewDisallowed
    val isExpectedReturnCandidate = isLoopbackUrl(trimmed) ||
        trimmed.startsWith("openbot://mcp-sign-in", ignoreCase = true) ||
        trimmed.startsWith("https://openbot.run/mcp-sign-in/", ignoreCase = true) ||
        trimmed.startsWith("openbot-native://", ignoreCase = true)
    if (isExpectedReturnCandidate) {
        return when (val checked = validateCallback(authorizationUrl, trimmed, requireState = requireState)) {
            is CallbackValidation.Valid -> AuthNavigationDecision.Intercepted(checked)
            is CallbackValidation.Invalid -> AuthNavigationDecision.CallbackMismatch(checked)
        }
    }
    // Also check arbitrary custom redirect_uri schemes that match the authorization URL's own redirect_uri.
    val checked = validateCallback(authorizationUrl, trimmed, requireState = requireState)
    if (checked is CallbackValidation.Valid) return AuthNavigationDecision.Intercepted(checked)

    val uri = runCatching { URI(trimmed) }.getOrNull() ?: return AuthNavigationDecision.IgnoreUnsafe
    val scheme = uri.scheme?.lowercase().orEmpty()
    return when {
        scheme == "https" && !uri.host.isNullOrBlank() && uri.rawUserInfo == null -> AuthNavigationDecision.AllowInWebView
        scheme == "about" -> AuthNavigationDecision.AllowInWebView
        else -> AuthNavigationDecision.IgnoreUnsafe
    }
}

/** The provider's sign-in belongs to the host, not to this phone. Whoever opens the next sheet starts signed out. */
internal fun forgetWebSignIn() {
    runCatching {
        CookieManager.getInstance().apply { removeAllCookies(null); flush() }
        android.webkit.WebStorage.getInstance().deleteAllData()
    }
}

/** Launches a validated HTTPS authorization/verification URL in Custom Tabs / external browser. */
internal fun openBrowserTab(context: Context, address: String?): Boolean {
    if (!safeAuthorizationUrl(address)) return false
    return runCatching {
        context.startActivity(Intent(Intent.ACTION_VIEW, requireNotNull(address).trim().toUri()).apply {
            putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
            putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
        })
        true
    }.getOrDefault(false)
}

private sealed interface InAppAuthBanner {
    data object DisallowedUserAgent : InAppAuthBanner
    data class LoadError(val message: String) : InAppAuthBanner
    data class Mismatch(val message: String) : InAppAuthBanner
}

/**
 * M3 Expressive in-app WebView authorization sheet for OAuth flows whose `redirect_uri` targets
 * the host's loopback (`127.0.0.1` / `localhost` / `[::1]`) or an in-app callback.
 *
 * Intercepts the callback BEFORE the WebView opens a socket to loopback, validates state/code,
 * and hands the result back automatically. Falls back cleanly to external browser + paste if a
 * provider (such as Google `disallowed_useragent`) refuses embedded WebView sign-in.
 *
 * Never logs or persists authorization URLs, codes, or state tokens.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun InAppAuthSheet(
    title: String,
    authorizationUrl: String,
    requireState: Boolean = true,
    onIntercepted: (CallbackValidation.Valid) -> Unit,
    onFallbackToBrowser: () -> Unit,
    onDismiss: () -> Unit,
) {
    if (!safeAuthorizationUrl(authorizationUrl)) {
        onDismiss()
        return
    }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val completed = remember(authorizationUrl) { AtomicBoolean(false) }
    var progress by remember(authorizationUrl) { mutableIntStateOf(10) }
    var currentHost by remember(authorizationUrl) {
        mutableStateOf(runCatching { URI(authorizationUrl).host }.getOrNull().orEmpty())
    }
    var banner by remember(authorizationUrl) { mutableStateOf<InAppAuthBanner?>(null) }
    var webView by remember(authorizationUrl) { mutableStateOf<WebView?>(null) }
    var canGoBack by remember(authorizationUrl) { mutableStateOf(false) }

    fun deliverDecision(decision: AuthNavigationDecision) {
        when (decision) {
            is AuthNavigationDecision.Intercepted -> {
                if (completed.compareAndSet(false, true)) {
                    webView?.stopLoading()
                    onIntercepted(decision.valid)
                }
            }
            is AuthNavigationDecision.CallbackMismatch -> {
                webView?.stopLoading()
                banner = InAppAuthBanner.Mismatch(decision.invalid.message)
            }
            AuthNavigationDecision.WebViewDisallowed -> {
                webView?.stopLoading()
                banner = InAppAuthBanner.DisallowedUserAgent
            }
            AuthNavigationDecision.AllowInWebView,
            AuthNavigationDecision.IgnoreUnsafe,
            -> Unit
        }
    }

    DisposableEffect(authorizationUrl) {
        onDispose {
            webView?.let { w ->
                w.post {
                    runCatching {
                        w.stopLoading()
                        w.loadUrl("about:blank")
                        w.clearHistory()
                        w.clearFormData()
                        w.clearCache(true)
                        w.destroy()
                    }
                    forgetWebSignIn()
                }
            } ?: forgetWebSignIn()
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            dismissOnBackPress = true,
            dismissOnClickOutside = false,
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        BackHandler {
            if (banner == null && canGoBack) webView?.goBack() else onDismiss()
        }
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f))
                .statusBarsPadding()
                .padding(top = 12.dp),
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxSize()
                    .navigationBarsPadding()
                    .imePadding()
                    .testTag("signIn.inAppSheet"),
                shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                tonalElevation = 0.dp,
            ) {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        FilledTonalIconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(44.dp).testTag("signIn.inAppSheet.close"),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ),
                        ) {
                            Icon(Icons.Rounded.Close, "Cancel sign-in")
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                title,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (currentHost.isNotBlank()) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Icon(
                                        Icons.Rounded.Lock,
                                        contentDescription = null,
                                        modifier = Modifier.size(13.dp),
                                        tint = MaterialTheme.colorScheme.primary,
                                    )
                                    Text(
                                        currentHost,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        FilledTonalIconButton(
                            onClick = {
                                webView?.stopLoading()
                                onFallbackToBrowser()
                            },
                            modifier = Modifier.size(44.dp).testTag("signIn.inAppSheet.browser"),
                            colors = IconButtonDefaults.filledTonalIconButtonColors(
                                containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            ),
                        ) {
                            Icon(Icons.Rounded.OpenInBrowser, "Open in browser")
                        }
                    }

                    AnimatedVisibility(
                        visible = banner == null && progress in 1..99,
                        enter = fadeIn(),
                        exit = fadeOut(),
                    ) {
                        LinearProgressIndicator(
                            progress = { progress / 100f },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    val activeBanner = banner
                    if (activeBanner != null) {
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(20.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Surface(
                                shape = RoundedCornerShape(24.dp),
                                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(
                                    Modifier.padding(20.dp),
                                    verticalArrangement = Arrangement.spacedBy(12.dp),
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    ) {
                                        Box(
                                            Modifier
                                                .size(40.dp)
                                                .clip(CircleShape)
                                                .background(
                                                    if (activeBanner is InAppAuthBanner.DisallowedUserAgent)
                                                        MaterialTheme.colorScheme.secondaryContainer
                                                    else MaterialTheme.colorScheme.errorContainer,
                                                ),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                if (activeBanner is InAppAuthBanner.DisallowedUserAgent)
                                                    Icons.Rounded.OpenInBrowser
                                                else Icons.Rounded.Warning,
                                                contentDescription = null,
                                                tint = if (activeBanner is InAppAuthBanner.DisallowedUserAgent)
                                                    MaterialTheme.colorScheme.onSecondaryContainer
                                                else MaterialTheme.colorScheme.onErrorContainer,
                                            )
                                        }
                                        Text(
                                            when (activeBanner) {
                                                InAppAuthBanner.DisallowedUserAgent -> "Use your phone browser"
                                                is InAppAuthBanner.Mismatch -> "Callback didn’t match"
                                                is InAppAuthBanner.LoadError -> "Couldn’t finish in app"
                                            },
                                            style = MaterialTheme.typography.titleMedium,
                                        )
                                    }
                                    Text(
                                        when (activeBanner) {
                                            InAppAuthBanner.DisallowedUserAgent ->
                                                "This provider requires your phone’s browser to sign in. Open it in the browser, finish signing in, and if the final localhost page fails to load, copy the address bar URL and paste it back here."
                                            is InAppAuthBanner.Mismatch -> activeBanner.message
                                            is InAppAuthBanner.LoadError -> activeBanner.message
                                        },
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                    Button(
                                        onClick = { onFallbackToBrowser() },
                                        modifier = Modifier.fillMaxWidth().height(48.dp).testTag("signIn.inAppSheet.openExternal"),
                                    ) {
                                        Icon(Icons.Rounded.OpenInBrowser, null, Modifier.size(18.dp))
                                        Spacer(Modifier.width(8.dp))
                                        Text("Open in browser")
                                    }
                                    if (activeBanner !is InAppAuthBanner.DisallowedUserAgent) {
                                        OutlinedButton(
                                            onClick = {
                                                banner = null
                                                progress = 10
                                                webView?.loadUrl(authorizationUrl)
                                            },
                                            modifier = Modifier.fillMaxWidth().height(48.dp),
                                        ) {
                                            Icon(Icons.Rounded.Refresh, null, Modifier.size(18.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("Try again in app")
                                        }
                                    }
                                    TextButton(
                                        onClick = onDismiss,
                                        modifier = Modifier.align(Alignment.End),
                                    ) { Text("Cancel") }
                                }
                            }
                        }
                    } else {
                        AndroidView(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .testTag("signIn.inAppSheet.webView"),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    val wv = this
                                    CookieManager.getInstance().apply {
                                        setAcceptCookie(true)
                                        setAcceptThirdPartyCookies(wv, true)
                                    }
                                    settings.apply {
                                        javaScriptEnabled = true
                                        domStorageEnabled = true
                                        databaseEnabled = true
                                        cacheMode = WebSettings.LOAD_NO_CACHE
                                        @Suppress("DEPRECATION")
                                        saveFormData = false
                                        allowFileAccess = false
                                        allowContentAccess = false
                                        @Suppress("DEPRECATION")
                                        allowFileAccessFromFileURLs = false
                                        @Suppress("DEPRECATION")
                                        allowUniversalAccessFromFileURLs = false
                                        mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                        javaScriptCanOpenWindowsAutomatically = false
                                        setSupportMultipleWindows(false)
                                        useWideViewPort = true
                                        loadWithOverviewMode = true
                                        builtInZoomControls = true
                                        displayZoomControls = false
                                    }
                                    if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) {
                                        WebSettingsCompat.setSafeBrowsingEnabled(settings, true)
                                    }
                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            progress = newProgress
                                        }
                                    }
                                    webViewClient = object : WebViewClient() {
                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            val next = url ?: return
                                            val decision = classifyAuthNavigation(authorizationUrl, next, requireState)
                                            if (decision != AuthNavigationDecision.AllowInWebView) {
                                                deliverDecision(decision)
                                                return
                                            }
                                            runCatching { URI(next).host }.getOrNull()?.let { currentHost = it }
                                        }

                                        override fun shouldInterceptRequest(
                                            view: WebView?,
                                            request: WebResourceRequest,
                                        ): WebResourceResponse? {
                                            val next = request.url.toString()
                                            val decision = classifyAuthNavigation(authorizationUrl, next, requireState)
                                            if (decision is AuthNavigationDecision.Intercepted ||
                                                (request.isForMainFrame &&
                                                    (decision is AuthNavigationDecision.CallbackMismatch ||
                                                        decision is AuthNavigationDecision.WebViewDisallowed))
                                            ) {
                                                mainHandler.post { deliverDecision(decision) }
                                                return WebResourceResponse("text/html", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                            }
                                            return null
                                        }

                                        override fun shouldOverrideUrlLoading(
                                            view: WebView,
                                            request: WebResourceRequest,
                                        ): Boolean {
                                            val next = request.url.toString()
                                            return when (val decision = classifyAuthNavigation(authorizationUrl, next, requireState)) {
                                                AuthNavigationDecision.AllowInWebView -> false
                                                AuthNavigationDecision.IgnoreUnsafe -> true
                                                else -> {
                                                    deliverDecision(decision)
                                                    true
                                                }
                                            }
                                        }

                                        override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                            canGoBack = view?.canGoBack() == true
                                            val target = loadedUrl.orEmpty()
                                            if (isWebViewDisallowedUrl(target)) {
                                                deliverDecision(AuthNavigationDecision.WebViewDisallowed)
                                                return
                                            }
                                            if ("accounts.google.com" in target.lowercase() && view != null) {
                                                view.evaluateJavascript(
                                                    "(function(){var t=(document.body&&document.body.innerText)||'';return t.slice(0,800);})()",
                                                ) { raw ->
                                                    if (isWebViewDisallowedText(raw)) {
                                                        deliverDecision(AuthNavigationDecision.WebViewDisallowed)
                                                    }
                                                }
                                            }
                                        }

                                        override fun onReceivedHttpError(
                                            view: WebView,
                                            request: WebResourceRequest,
                                            errorResponse: WebResourceResponse,
                                        ) {
                                            if (!request.isForMainFrame) return
                                            val next = request.url.toString()
                                            if (errorResponse.statusCode == 403 &&
                                                ("accounts.google.com" in next.lowercase() || isWebViewDisallowedUrl(next))
                                            ) {
                                                deliverDecision(AuthNavigationDecision.WebViewDisallowed)
                                            }
                                        }

                                        override fun onReceivedError(
                                            view: WebView,
                                            request: WebResourceRequest,
                                            error: WebResourceError,
                                        ) {
                                            if (!request.isForMainFrame) return
                                            val next = request.url.toString()
                                            val decision = classifyAuthNavigation(authorizationUrl, next, requireState)
                                            if (decision != AuthNavigationDecision.AllowInWebView &&
                                                decision != AuthNavigationDecision.IgnoreUnsafe
                                            ) {
                                                deliverDecision(decision)
                                                return
                                            }
                                            if (!completed.get()) {
                                                val msg = error.description?.toString()?.takeIf { it.isNotBlank() }
                                                    ?: "Could not reach the sign-in page."
                                                banner = InAppAuthBanner.LoadError(
                                                    "$msg You can retry here or continue in your phone’s browser.",
                                                )
                                            }
                                        }
                                    }
                                    loadUrl(authorizationUrl)
                                    webView = this
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}
