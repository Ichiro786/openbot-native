package bot.openbot.nativeapp.ui.chat

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Article
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import bot.openbot.nativeapp.protocol.ArtifactDraft
import bot.openbot.nativeapp.protocol.ChatArtifactCard
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.MessageRef
import bot.openbot.nativeapp.protocol.safeArtifactUrl
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.rememberHaptic
import kotlinx.coroutines.launch

/**
 * M3E chat card for an artifact (`ChatArtifactCard` in `shared/artifacts.ts`).
 * Shows kind, title, version, optional note, doc preview lines, and opens the hosted preview in-app.
 */
@Composable
fun ArtifactCardView(
    card: ChatArtifactCard,
    onOpen: (url: String, title: String) -> Unit,
    onMention: ((MessageRef) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val haptic = rememberHaptic()
    @Suppress("DEPRECATION")
    val clipboard = LocalClipboardManager.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val safeUrl = remember(card.url) { safeArtifactUrl(card.url) }
    val kindLabel = if (card.isApp) "App" else "Document"
    val changeLabel = if (card.isUpdated) "Updated" else "Created"
    val shareLabel = when (card.share) {
        "link" -> "Link"
        "public" -> "Public"
        "invited" -> "Invited"
        else -> null
    }
    val meta = listOfNotNull(kindLabel, changeLabel, "v${card.version}", shareLabel).joinToString(" · ")
    val peek = remember(card.id, card.version, card.lines, card.title) { card.peekLines().take(5) }
    val openCard: () -> Unit = {
        if (safeUrl != null) {
            haptic(Haptic.TAP)
            onOpen(safeUrl, card.title)
        }
    }

    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(scheme.surfaceContainerHigh)
            .let { if (safeUrl != null) it.clickable(role = Role.Button, onClickLabel = "Open ${card.title}", onClick = openCard) else it }
            .padding(18.dp)
            .testTag("card.artifact"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).background(scheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (card.isApp) Icons.Rounded.WebAsset else Icons.Rounded.Article,
                    contentDescription = null,
                    tint = scheme.onPrimaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    card.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    meta,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (!card.note.isNullOrBlank()) {
            Text(
                card.note!!,
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
            )
        }

        if (peek.isNotEmpty()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.surfaceContainerLowest)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("card.artifact.peek"),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                peek.forEach { line ->
                    Text(
                        line.text,
                        style = if (line.heading) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodySmall,
                        fontWeight = if (line.heading) FontWeight.SemiBold else null,
                        color = if (line.heading) scheme.onSurface else scheme.onSurfaceVariant,
                        maxLines = if (line.heading) 1 else 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (safeUrl != null) {
                FilledTonalButton(
                    onClick = openCard,
                    modifier = Modifier.height(42.dp).testTag("card.artifact.open"),
                ) {
                    Text("Open")
                }
                IconButton(
                    onClick = {
                        haptic(Haptic.TAP)
                        clipboard.setText(AnnotatedString(safeUrl))
                        scope.launch { snackbar.showSnackbar("Copied link") }
                    },
                    modifier = Modifier.testTag("card.artifact.copy"),
                ) {
                    Icon(Icons.Rounded.ContentCopy, "Copy link", modifier = Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                }
            } else {
                Text(
                    "Preview link unavailable",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
            }
            if (onMention != null) {
                if (safeUrl != null) Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = {
                        haptic(Haptic.TAP)
                        onMention(MessageRef(kind = "artifact", id = card.id, label = card.title))
                    },
                    modifier = Modifier.testTag("card.artifact.mention"),
                ) {
                    Icon(Icons.Rounded.AlternateEmail, "Reference ${card.title}", modifier = Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

/**
 * Live streaming artifact write row rendered from `turn.progress.artifact` (`ArtifactDraft`).
 */
@Composable
fun ArtifactLiveRow(
    draft: ArtifactDraft,
    messages: List<Message>?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val prior = remember(draft.id, messages?.size) {
        draft.id?.let { id -> messages?.lastOrNull { it.artifact?.id == id }?.artifact }
    }
    val kind = draft.kind ?: prior?.kind
    val title = draft.title ?: prior?.title ?: when (kind) {
        "app" -> "app"
        "doc" -> "document"
        else -> "artifact"
    }
    val version = if (draft.isUpdate && prior != null) prior.version + 1 else null
    val headline = if (draft.isUpdate) "Updating $title" else "Writing $title"
    val progress = listOfNotNull(
        when (kind) {
            "app" -> "App"
            "doc" -> "Document"
            else -> null
        },
        version?.let { "v$it" },
        draft.section,
        draft.lines?.takeIf { it > 0 }?.let { "$it lines" },
    ).joinToString(" · ")

    Row(
        modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 18.dp, vertical = 14.dp)
            .testTag("chat.artifactLive"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(36.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                modifier = Modifier.size(36.dp),
                strokeWidth = 2.5.dp,
                color = scheme.primary,
                trackColor = scheme.outlineVariant,
            )
            Icon(
                when (kind) {
                    "app" -> Icons.Rounded.WebAsset
                    "doc" -> Icons.Rounded.Article
                    else -> Icons.Rounded.Edit
                },
                contentDescription = null,
                tint = scheme.primary,
                modifier = Modifier.size(18.dp),
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                headline,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (progress.isNotBlank()) {
                Text(
                    progress,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!draft.note.isNullOrBlank()) {
                Text(
                    draft.note!!,
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * In-app WebView viewer for an artifact's hosted preview URL.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ArtifactWebScreen(
    url: String?,
    title: String?,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val safeUrl = remember(url) { safeArtifactUrl(url) }
    var pageTitle by remember(title) { mutableStateOf(title?.takeIf { it.isNotBlank() } ?: "Artifact") }
    var progress by remember { mutableIntStateOf(0) }
    var canGoBack by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    BackHandler(enabled = canGoBack) {
        webView?.goBack()
    }

    DisposableEffect(safeUrl) {
        onDispose {
            webView?.let { w -> w.post { runCatching { w.stopLoading(); w.destroy() } } }
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .testTag("artifact.web"),
    ) {
        GlassTopBar(
            title = pageTitle,
            onBack = onBack,
            subtitle = safeUrl?.let { runCatching { Uri.parse(it).host }.getOrNull() },
        ) {
            if (safeUrl != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    GlassIconButton(
                        Icons.Rounded.Refresh,
                        "Reload",
                        {
                            loadError = null
                            webView?.reload()
                        },
                        Modifier.testTag("artifact.web.reload"),
                    )
                    GlassIconButton(
                        Icons.Rounded.OpenInBrowser,
                        "Open in browser",
                        { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl))) } },
                        Modifier.testTag("artifact.web.external"),
                    )
                }
            }
        }

        AnimatedVisibility(progress in 1..99, enter = fadeIn(), exit = fadeOut()) {
            LinearProgressIndicator(
                progress = { progress / 100f },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (safeUrl == null) {
            Empty("Artifact unavailable", "This artifact does not have a valid preview address.", Modifier.fillMaxSize())
        } else if (loadError != null) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Empty("Couldn't load artifact", loadError!!, Modifier.fillMaxWidth()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            loadError = null
                            webView?.loadUrl(safeUrl)
                        }) { Text("Try again") }
                    }
                }
            }
        } else {
            AndroidView(
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("artifact.web.view"),
                factory = { ctx ->
                    WebView(ctx).apply {
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            allowFileAccess = false
                            allowContentAccess = false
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

                            override fun onReceivedTitle(view: WebView?, received: String?) {
                                if (!received.isNullOrBlank() && title.isNullOrBlank()) pageTitle = received
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                                canGoBack = view?.canGoBack() == true
                            }

                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                val target = request.url.toString()
                                val allowed = safeArtifactUrl(target)
                                if (allowed != null) {
                                    // Keep navigation inside the WebView only for safe https/localhost URLs on the same host
                                    val startHost = Uri.parse(safeUrl).host
                                    val nextHost = request.url.host
                                    if (startHost == nextHost) return false
                                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, request.url)) }
                                    return true
                                }
                                return true
                            }

                            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                                if (request.isForMainFrame) {
                                    loadError = error.description?.toString()?.takeIf { it.isNotBlank() }
                                        ?: "Could not reach the artifact page."
                                }
                            }

                            override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
                                if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                                    loadError = "The artifact page returned ${errorResponse.statusCode}."
                                }
                            }
                        }
                        loadUrl(safeUrl)
                        webView = this
                    }
                },
            )
        }
    }
}

/** Clean display model for a file/artifact attachment shown in chat. */
internal data class ArtifactFileModel(val displayName: String, val fileName: String, val typeLabel: String)

internal fun artifactFileModel(rawName: String?, mime: String? = null): ArtifactFileModel {
    val fileName = rawName?.trim()?.takeIf { it.isNotBlank() } ?: "Attachment"
    val clean = fileName.removePrefix("Save ").trim()
    val ext = clean.substringAfterLast('.', "").lowercase()
    val base = clean.substringBeforeLast('.', clean).replace('-', ' ').replace('_', ' ').trim()
    val display = base.ifBlank { clean }
    val type = when {
        ext == "html" || ext == "htm" || mime == "text/html" -> "HTML artifact"
        ext == "pdf" || mime == "application/pdf" -> "PDF document"
        ext in setOf("png", "jpg", "jpeg", "gif", "webp") || mime?.startsWith("image/") == true -> "Image"
        ext in setOf("md", "txt") || mime?.startsWith("text/") == true -> "Text document"
        ext in setOf("json", "csv", "xml") -> "${ext.uppercase()} file"
        ext.isNotBlank() -> "${ext.uppercase()} file"
        else -> "File"
    }
    return ArtifactFileModel(display, clean, type)
}

/**
 * M3E artifact/file card for an OpenBot attachment in the transcript.
 * Replaces the old header shelf row that rendered raw "Save <name>" text.
 */
@Composable
fun OpenBotFileCard(attachment: bot.openbot.nativeapp.protocol.Attachment) {
    val scheme = MaterialTheme.colorScheme
    val peer = bot.openbot.nativeapp.ui.common.LocalTeam.current
    val model = remember(attachment.name, attachment.mime) { artifactFileModel(attachment.name, attachment.mime) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var opening by remember { mutableStateOf(false) }
    Column(
        Modifier.padding(vertical = 4.dp).widthIn(max = 340.dp).fillMaxWidth()
            .clip(RoundedCornerShape(24.dp)).background(scheme.surfaceContainerHigh)
            .padding(16.dp).testTag("card.artifactFile"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(scheme.primaryContainer),
                contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.WebAsset, null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(24.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(model.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Text(listOf(model.typeLabel, model.fileName).distinct().joinToString(" · "),
                    style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (peer != null && !peer.offline) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(enabled = !opening, onClick = {
                    opening = true
                    scope.launch {
                        try {
                            val bytes = peer.download(attachment.path)
                            val dir = java.io.File(context.cacheDir, "shared").apply { mkdirs() }
                            val file = java.io.File(dir, model.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_"))
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { file.writeBytes(bytes) }
                            val uri = androidx.core.content.FileProvider.getUriForFile(
                                context, "${context.packageName}.files", file)
                            val intent = Intent(Intent.ACTION_VIEW).apply {
                                setDataAndType(uri, attachment.mime.ifBlank { "*/*" })
                                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            }
                            context.startActivity(Intent.createChooser(intent, "Open ${model.displayName}"))
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (_: Exception) { snackbar.showSnackbar("Couldn't open ${model.displayName}") }
                        finally { opening = false }
                    }
                }, modifier = Modifier.height(42.dp).testTag("card.artifactFile.open")) {
                    Text(if (opening) "Opening…" else "Open")
                }
                bot.openbot.nativeapp.ui.common.SaveDocument(model.fileName, "Save") { peer.download(attachment.path) }
            }
        }
    }
}
