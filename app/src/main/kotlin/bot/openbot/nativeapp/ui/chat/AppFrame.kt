package bot.openbot.nativeapp.ui.chat

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.view.MotionEvent
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import bot.openbot.nativeapp.BuildConfig
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.AppDocument
import bot.openbot.nativeapp.protocol.AppHostWire
import bot.openbot.nativeapp.protocol.AppPayload
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.appContext
import bot.openbot.nativeapp.protocol.appDocument
import bot.openbot.nativeapp.protocol.appMessage
import bot.openbot.nativeapp.protocol.appRefusal
import bot.openbot.nativeapp.protocol.appRpc
import bot.openbot.nativeapp.protocol.int
import bot.openbot.nativeapp.protocol.obj
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.io.ByteArrayInputStream
import java.util.Locale
import java.util.TimeZone

/** Heights the frames last reported, per (messageId, rev), so a row scrolled back into view keeps its size. */
private object AppHeights {
    private val map = object : LinkedHashMap<String, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Int>?) = size > 200
    }
    @Synchronized fun get(key: String) = map[key]
    @Synchronized fun put(key: String, value: Int) { map[key] = value }
}

private const val MIN_HEIGHT = 80
private const val MAX_HEIGHT = 720

/**
 * A chat app row (`kind: "app"`): bot HTML or an MCP server's UI, live in the server's own app host page, which holds
 * the sandboxed srcdoc frame every client draws. The page talks to this view over a web message listener that only
 * hears this page's main frame; every request the frame makes is checked against the document's network policy, and
 * nothing navigates the web view itself. When the frame cannot run, the row shows its readable text.
 */
@Composable
fun AppCardView(message: Message, app: AppPayload, workspace: Workspace, botId: String?, threadId: String) {
    val scheme = MaterialTheme.colorScheme
    val owner = message.from ?: botId
    val canRun = app.doc.isNotEmpty() && app.blocked == null && owner != null &&
        WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)
    var doc by remember(message.id, app.doc) { mutableStateOf<AppDocument?>(null) }
    var problem by remember(message.id, app.doc) { mutableStateOf<String?>(null) }
    var attempt by remember(message.id, app.doc) { mutableIntStateOf(0) }

    if (canRun) LaunchedEffect(message.id, app.doc, attempt) {
        problem = null
        try {
            val client = workspace.client ?: throw IllegalStateException("Offline")
            doc = client.appDocument(threadId, message.id) ?: throw IllegalStateException("The app's page could not be read.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            problem = e.message?.takeIf { it.isNotBlank() && !it.startsWith("http ") } ?: "The app couldn't load."
        }
    }

    CardShell(
        icon = Icons.Rounded.Apps,
        iconBg = scheme.tertiaryContainer,
        iconTint = scheme.onTertiaryContainer,
        title = app.title,
        subtitle = if (app.source == "mcp") "App from a connected server" else "Interactive app",
        tag = "card.app",
    ) {
        val loaded = doc
        when {
            !canRun || problem != null -> {
                if (message.text.isNotBlank()) Text(message.text, style = MaterialTheme.typography.bodyMedium)
                val why = problem ?: when {
                    app.blocked != null -> blockedWords(app.blocked!!)
                    app.doc.isEmpty() -> "This app's page isn't stored."
                    owner == null -> null
                    else -> "This phone's web view can't run chat apps. Update Android System WebView."
                }
                if (why != null) BlockedStrip(why)
                if (problem != null) TextButton(onClick = { attempt++ }, modifier = Modifier.testTag("app.retry")) { Text("Try again") }
            }
            loaded == null -> Box(
                Modifier.fillMaxWidth().height((app.height ?: 160).coerceIn(MIN_HEIGHT, MAX_HEIGHT).dp),
                contentAlignment = Alignment.Center,
            ) { LoadingIndicator() }
            else -> {
                AppFrame(loaded, workspace, owner!!, threadId, initialHeight = app.height, border = app.border)
                loaded.blockedText?.let { BlockedStrip(it) }
            }
        }
    }
}

private fun blockedWords(reason: String) = when (reason) {
    "signed-out" -> "Its server is signed out."
    "server-removed" -> "Its server was removed."
    "server-disabled" -> "Its server is turned off."
    "apps-off" -> "Apps are turned off on this workspace."
    "too-large" -> "The page was too large to keep."
    else -> "The page couldn't be read when it was made."
}

@Composable
private fun BlockedStrip(text: String) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.surfaceContainerHighest)
            .padding(horizontal = 12.dp, vertical = 8.dp).testTag("app.blocked"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Lock, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant)
    }
}

/** Talks to the host page for one mounted frame. Every answer to the page goes through [post]. */
private class AppHostSession(
    val doc: AppDocument,
    val workspace: Workspace,
    val botId: String,
    val threadId: String,
    val scope: CoroutineScope,
    val openLink: (String) -> Unit,
    val resized: (Int) -> Unit,
) {
    @Volatile var proxy: JavaScriptReplyProxy? = null
    var context: JsonObject = JsonObject(emptyMap())
    var initialHeight: Int? = null
    var engagedAt: Long = 0
    var loaded = false

    fun post(text: String) { runCatching { proxy?.postMessage(text) } }

    fun onPage(text: String) {
        when (val m = AppHostWire.parse(text) ?: return) {
            AppHostWire.FromPage.Ready -> {
                loaded = true
                post(AppHostWire.load(doc.raw, context, MAX_HEIGHT, initialHeight, engagedAt.takeIf { it > 0 }, BuildConfig.VERSION_NAME))
            }
            is AppHostWire.FromPage.Size -> resized(m.height.coerceIn(MIN_HEIGHT, MAX_HEIGHT))
            is AppHostWire.FromPage.Call -> answer(m)
            else -> Unit
        }
    }

    private fun answer(call: AppHostWire.FromPage.Call) {
        val params = call.params
        if (call.op == "open-link") {
            val url = params.str("url")
            val scheme = url?.let { runCatching { Uri.parse(it).scheme?.lowercase() }.getOrNull() }
            if (!doc.canOpenLinks || url == null || scheme !in setOf("https", "http", "mailto")) {
                post(AppHostWire.refuse(call.callId, AppHostWire.REFUSED, "This app can't open that link."))
            } else {
                openLink(url)
                post(AppHostWire.reply(call.callId, null))
            }
            return
        }
        scope.launch {
            val client = workspace.client
            if (client == null) { post(AppHostWire.refuse(call.callId, AppHostWire.REFUSED, "Offline")); return@launch }
            val body: JsonObject = try {
                when (call.op) {
                    "rpc" -> client.appRpc(botId, doc.messageId, threadId, params.str("method").orEmpty(), params.obj("params"))
                    "message" -> if (!doc.canMessage) refused("This app can't send messages.")
                        else client.appMessage(botId, threadId, doc.messageId, params.str("text").orEmpty())
                    "context" -> if (!doc.canContext) refused("This app can't update the bot's context.")
                        else client.appContext(botId, doc.messageId, threadId, params)
                    else -> refused("Unknown request.")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                refused("Offline")
            }
            val error = body.obj("error")
            post(
                if (error != null) AppHostWire.refuse(call.callId, error.int("code") ?: AppHostWire.REFUSED, error.str("message") ?: "Refused")
                else AppHostWire.reply(call.callId, if (call.op == "rpc") body else null),
            )
        }
    }

    private fun refused(message: String) = appRefusal(message)
}

@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
private fun AppFrame(doc: AppDocument, workspace: Workspace, botId: String, threadId: String, initialHeight: Int?, border: Boolean) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val widthDp = LocalConfiguration.current.screenWidthDp - 32 - 36
    val key = "${doc.messageId}:${doc.rev}"
    var height by remember(key) { mutableIntStateOf((AppHeights.get(key) ?: initialHeight ?: 160).coerceIn(MIN_HEIGHT, MAX_HEIGHT)) }
    val scope = rememberCoroutineScope()

    fun hex(c: Color) = String.format(Locale.US, "#%06X", c.toArgb() and 0xFFFFFF)
    val hostContext = AppHostWire.hostContext(
        dark = dark, widthPx = widthDp, maxHeight = MAX_HEIGHT,
        locale = Locale.getDefault().toLanguageTag(), timeZone = TimeZone.getDefault().id,
        variables = mapOf(
            "--color-background-primary" to hex(scheme.surfaceContainerHigh),
            "--color-background-secondary" to hex(scheme.surfaceContainerHighest),
            "--color-text-primary" to hex(scheme.onSurface),
            "--color-text-secondary" to hex(scheme.onSurfaceVariant),
            "--color-border-primary" to hex(scheme.outlineVariant),
            "--color-accent" to hex(scheme.primary),
        ),
    )
    val session = remember(key) {
        AppHostSession(doc, workspace, botId, threadId, scope,
            openLink = { url -> runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } },
            resized = { h -> height = h; AppHeights.put(key, h) },
        ).also { it.initialHeight = initialHeight; it.context = hostContext }
    }
    val latestContext by rememberUpdatedState(hostContext)
    LaunchedEffect(dark) {
        session.context = latestContext
        if (session.loaded) session.post(AppHostWire.contextChanged(latestContext))
    }

    var webView by remember(key) { mutableStateOf<WebView?>(null) }
    DisposableEffect(key) {
        onDispose {
            session.post(AppHostWire.teardown())
            webView?.let { w -> w.post { runCatching { w.stopLoading(); w.destroy() } } }
        }
    }

    AndroidView(
        modifier = Modifier.fillMaxWidth().height(height.dp).animateContentSize()
            .clip(RoundedCornerShape(if (border) 16.dp else 0.dp))
            .then(if (border) Modifier.background(scheme.surfaceContainer) else Modifier)
            .testTag("app.frame"),
        factory = { ctx ->
            val loader = WebViewAssetLoader.Builder().addPathHandler("/app/", WebViewAssetLoader.AssetsPathHandler(ctx)).build()
            WebView(ctx).apply {
                setBackgroundColor(android.graphics.Color.TRANSPARENT)
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
                settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = false
                    allowFileAccess = false
                    allowContentAccess = false
                    javaScriptCanOpenWindowsAutomatically = false
                    setSupportMultipleWindows(false)
                    mediaPlaybackRequiresUserGesture = true
                    setGeolocationEnabled(false)
                    setSupportZoom(false)
                }
                if (WebViewFeature.isFeatureSupported(WebViewFeature.SAFE_BROWSING_ENABLE)) WebSettingsCompat.setSafeBrowsingEnabled(settings, true)
                if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) WebSettingsCompat.setAlgorithmicDarkeningAllowed(settings, false)
                webViewClient = object : WebViewClientCompat() {
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                        val url = request.url
                        if (url.scheme == "https" && url.host == Uri.parse(AppHostWire.ORIGIN).host) {
                            // Only the host page itself is served from the app's assets.
                            return if (url.path == "/app/app-host.html") loader.shouldInterceptRequest(url) else refusedResponse()
                        }
                        return if (doc.allows(url.toString())) null else refusedResponse()
                    }
                    // Nothing navigates the web view: links go out through the page's open-link call.
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                        request.url.toString() != AppHostWire.PAGE
                    override fun onRenderProcessGone(view: WebView, detail: android.webkit.RenderProcessGoneDetail): Boolean {
                        (view.parent as? android.view.ViewGroup)?.removeView(view)
                        view.destroy()
                        return true
                    }
                }
                WebViewCompat.addWebMessageListener(this, "appHost", setOf(AppHostWire.ORIGIN)) { _, message, sourceOrigin, isMainFrame, proxy ->
                    if (!isMainFrame || sourceOrigin.toString().trimEnd('/') != AppHostWire.ORIGIN) return@addWebMessageListener
                    session.proxy = proxy
                    message.data?.let(session::onPage)
                }
                var lastEngaged = 0L
                setOnTouchListener { _, event ->
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        val now = System.currentTimeMillis()
                        session.engagedAt = now
                        if (now - lastEngaged > 1_000 && session.loaded) { lastEngaged = now; session.post(AppHostWire.engaged(now)) }
                    }
                    false
                }
                loadUrl(AppHostWire.PAGE)
                webView = this
            }
        },
    )
}

private fun refusedResponse() =
    WebResourceResponse("text/plain", "utf-8", 403, "Blocked", mapOf("Cache-Control" to "no-store"), ByteArrayInputStream(ByteArray(0)))
