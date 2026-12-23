package bot.openbot.nativeapp.ui.chat

import android.webkit.WebView
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.TableChart
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.ChatDocumentCard
import bot.openbot.nativeapp.protocol.DocumentWithContent
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.MessageRef
import bot.openbot.nativeapp.protocol.parseCsvGrid
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.predictivePage
import bot.openbot.nativeapp.ui.common.rememberHaptic
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject

/**
 * M3E chat card for a bot-created document (`ChatDocumentCard` in `shared/documents.ts`),
 * supporting markdown, sheet, and HTML previews with Open and Download actions.
 */
@Composable
fun DocumentCardView(
    card: ChatDocumentCard,
    onOpen: (ChatDocumentCard) -> Unit,
    onDownload: (ChatDocumentCard) -> Unit,
    onMention: ((MessageRef) -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val haptic = rememberHaptic()
    val icon = when {
        card.isSheet -> Icons.Rounded.TableChart
        card.isHtml -> Icons.Rounded.Language
        else -> Icons.Rounded.Description
    }
    val subtitle = buildString {
        if (card.isUpdated) append("Updated · ")
        append(card.shapeLine())
        append(" · v")
        append(card.version)
    }

    Column(
        Modifier
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(scheme.surfaceContainerHigh)
            .clickable(role = Role.Button, onClickLabel = "Open ${card.title}") {
                haptic(Haptic.TAP)
                onOpen(card)
            }
            .padding(18.dp)
            .testTag("card.document"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).background(scheme.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icon, contentDescription = null, tint = scheme.onSecondaryContainer, modifier = Modifier.size(20.dp))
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
                    subtitle,
                    style = MaterialTheme.typography.labelMedium,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (card.isSheet && card.grid.isNotEmpty()) {
            val rows = remember(card.id, card.version, card.grid) { card.grid.take(4) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.surfaceContainerLowest)
                    .padding(vertical = 6.dp)
                    .testTag("card.document.peek"),
            ) {
                rows.forEachIndexed { rowIndex, cells ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        cells.take(4).forEach { cell ->
                            Text(
                                cell,
                                style = if (rowIndex == 0) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodySmall,
                                fontWeight = if (rowIndex == 0) FontWeight.SemiBold else null,
                                color = if (rowIndex == 0) scheme.onSurface else scheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                    if (rowIndex < rows.lastIndex) {
                        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
            }
        } else if (card.lines.isNotEmpty()) {
            val previewLines = remember(card.id, card.version, card.lines) { card.lines.take(5) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(scheme.surfaceContainerLowest)
                    .padding(horizontal = 14.dp, vertical = 10.dp)
                    .testTag("card.document.peek"),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                previewLines.forEachIndexed { idx, line ->
                    Text(
                        line,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (idx == 0) scheme.onSurface else scheme.onSurfaceVariant,
                        maxLines = 1,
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
            FilledTonalButton(
                onClick = {
                    haptic(Haptic.TAP)
                    onOpen(card)
                },
                modifier = Modifier.height(42.dp).testTag("card.document.open"),
            ) {
                Text("Open")
            }
            OutlinedButton(
                onClick = {
                    haptic(Haptic.TAP)
                    onDownload(card)
                },
                modifier = Modifier.height(42.dp).testTag("card.document.download"),
            ) {
                Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Download")
            }
            if (onMention != null) {
                Spacer(Modifier.weight(1f))
                IconButton(
                    onClick = {
                        haptic(Haptic.TAP)
                        onMention(MessageRef(kind = "document", id = card.id, botId = card.botId, label = card.title))
                    },
                    modifier = Modifier.testTag("card.document.mention"),
                ) {
                    Icon(Icons.Rounded.AlternateEmail, "Reference ${card.title}", modifier = Modifier.size(18.dp), tint = scheme.onSurfaceVariant)
                }
            }
        }
    }
}

private sealed interface DocLoad {
    data object Loading : DocLoad
    data class Ready(val doc: DocumentWithContent) : DocLoad
    data class Failed(val reason: String) : DocLoad
}

/**
 * Full-screen in-app document viewer supporting Markdown, CSV/TSV sheets, and sealed HTML previews.
 */
@Composable
fun DocumentViewerPage(
    workspace: Workspace,
    botId: String,
    docId: String,
    initialTitle: String,
    onDownload: (DocumentWithContent) -> Unit,
    onBack: () -> Unit,
) {
    var attempt by remember { mutableIntStateOf(0) }
    var state by remember(botId, docId) { mutableStateOf<DocLoad>(DocLoad.Loading) }
    var htmlView by remember(botId, docId) { mutableStateOf<WebView?>(null) }

    DisposableEffect(botId, docId) {
        onDispose {
            htmlView?.let { w -> w.post { runCatching { w.stopLoading(); w.destroy() } } }
        }
    }

    LaunchedEffect(botId, docId, attempt, workspace.client) {
        val client = workspace.client
        if (client == null) {
            state = DocLoad.Failed("${workspace.saved.shown} isn't connected")
            return@LaunchedEffect
        }
        state = DocLoad.Loading
        state = try {
            val loaded = client.document(botId, docId)
            if (loaded != null) DocLoad.Ready(loaded) else DocLoad.Failed("Document not found")
        } catch (e: CancellationException) {
            throw e
        } catch (e: HttpError) {
            val msg = (e.answer as? JsonObject)?.str("error") ?: "Workspace returned ${e.status}"
            DocLoad.Failed(msg)
        } catch (e: Exception) {
            DocLoad.Failed(e.message ?: "Couldn't load document")
        }
    }

    val readyDoc = (state as? DocLoad.Ready)?.doc
    Column(
        Modifier
            .fillMaxSize()
            .predictivePage(onBack)
            .background(MaterialTheme.colorScheme.background)
            .navigationBarsPadding()
            .testTag("document.viewer"),
    ) {
        GlassTopBar(
            title = readyDoc?.title ?: initialTitle,
            onBack = onBack,
            subtitle = readyDoc?.let { doc ->
                val kindWord = when (doc.kind) {
                    "sheet" -> "Sheet"
                    "html" -> "Web page"
                    else -> "Document"
                }
                "$kindWord · v${doc.version}"
            },
        ) {
            if (readyDoc != null) {
                GlassIconButton(
                    Icons.Rounded.Download,
                    "Download ${readyDoc.title}",
                    { onDownload(readyDoc) },
                    Modifier.testTag("document.viewer.download"),
                )
            }
        }

        when (val current = state) {
            DocLoad.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                LoadingIndicator()
            }
            is DocLoad.Failed -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Empty("Couldn't open document", current.reason, Modifier.fillMaxWidth()) {
                    Button(onClick = { attempt++ }) { Text("Try again") }
                }
            }
            is DocLoad.Ready -> {
                val doc = current.doc
                when (doc.kind) {
                    "sheet" -> {
                        val grid = remember(doc.id, doc.version, doc.content) { parseCsvGrid(doc.content) }
                        val scheme = MaterialTheme.colorScheme
                        Box(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(scheme.surfaceContainerLow)
                                .verticalScroll(rememberScrollState())
                                .horizontalScroll(rememberScrollState()),
                        ) {
                            Column {
                                grid.forEachIndexed { rowIndex, row ->
                                    Row(
                                        Modifier.background(
                                            if (rowIndex == 0) scheme.surfaceContainerHigh else androidx.compose.ui.graphics.Color.Transparent,
                                        ),
                                    ) {
                                        row.forEach { cell ->
                                            Text(
                                                cell,
                                                style = if (rowIndex == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium,
                                                color = scheme.onSurface,
                                                modifier = Modifier
                                                    .widthIn(min = 96.dp, max = 220.dp)
                                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                            )
                                        }
                                    }
                                    if (rowIndex < grid.lastIndex) {
                                        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.45f))
                                    }
                                }
                            }
                        }
                    }
                    "html" -> {
                        AndroidView(
                            modifier = Modifier.weight(1f).fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(18.dp)),
                            factory = { ctx ->
                                WebView(ctx).apply {
                                    settings.apply {
                                        javaScriptEnabled = false
                                        domStorageEnabled = false
                                        allowFileAccess = false
                                        allowContentAccess = false
                                        blockNetworkLoads = true
                                    }
                                    loadDataWithBaseURL("https://theme.invalid/", doc.content, "text/html", "utf-8", null)
                                    htmlView = this
                                }
                            },
                        )
                    }
                    else -> {
                        SelectionContainer(
                            Modifier
                                .weight(1f)
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = 20.dp, vertical = 8.dp),
                        ) {
                            MarkdownText(doc.content, MaterialTheme.colorScheme.onSurface)
                        }
                    }
                }
            }
        }
    }
}
