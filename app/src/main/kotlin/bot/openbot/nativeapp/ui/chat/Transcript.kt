package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.ui.theme.LocalCustom
import bot.openbot.nativeapp.data.Option
import bot.openbot.nativeapp.ui.theme.motion
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.toSize
import bot.openbot.nativeapp.protocol.tally
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.em
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.animation.core.RepeatMode
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.WebAsset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import bot.openbot.nativeapp.protocol.MessageRef
import bot.openbot.nativeapp.protocol.MessageRefs
import bot.openbot.nativeapp.protocol.RefTextSpan
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.SideEffect
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Notes
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.keyframes
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.CardReply
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.derivedStateOf
import androidx.compose.foundation.verticalScroll
import bot.openbot.nativeapp.protocol.CardFacts
import bot.openbot.nativeapp.protocol.CardKind
import bot.openbot.nativeapp.protocol.undoCard
import androidx.compose.material.icons.rounded.Webhook
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Badge
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material.icons.rounded.Groups
import android.media.MediaPlayer
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import bot.openbot.nativeapp.protocol.Attachment
import bot.openbot.nativeapp.protocol.Message
import io.github.ichiro786.openbotnative.data.openbot.isChartLanguage
import io.github.ichiro786.openbotnative.data.openbot.isDiagramLanguage
import io.github.ichiro786.openbotnative.data.openbot.parseDiagram
import io.github.ichiro786.openbotnative.data.openbot.parseChart
import io.github.ichiro786.openbotnative.data.openbot.parseStats
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import bot.openbot.nativeapp.protocol.bool
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.avatar.Mood
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.OpenBotType
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

object Images {
    private val cache = object : LruCache<String, ImageBitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
    }

    /** The decoded image if it is already in memory: lets a row scrolled back into view draw it in its first frame. */
    fun cached(path: String): ImageBitmap? = cache.get(path)

    fun put(key: String, image: ImageBitmap) { cache.put(key, image) }

    /** Gives memory back when the system asks: half once the app is in the background, all when memory runs out. */
    fun onTrimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) cache.trimToSize(cache.maxSize() / 2)
    }

    fun onLowMemory() = cache.evictAll()

    suspend fun load(workspace: Workspace, path: String, maxSide: Int = 1440): ImageBitmap? {
        cache.get(path)?.let { return it }
        val bytes = workspace.client?.attachmentBytes(path) ?: return null
        return decode(bytes, maxSide)?.also { cache.put(path, it) }
    }

    suspend fun decode(bytes: ByteArray, maxSide: Int): ImageBitmap? = withContext(Dispatchers.Default) {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSide || bounds.outHeight / (sample * 2) >= maxSide) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
    }
}

@Composable
fun AttachmentImage(workspace: Workspace, path: String, name: String, modifier: Modifier = Modifier, onOpen: (String) -> Unit) {
    val image by produceState(Images.cached(path), path, workspace.client) { if (value == null) value = runCatching { Images.load(workspace, path) }.getOrNull() }
    Box(
        modifier.sizeIn(maxWidth = 260.dp, maxHeight = 320.dp).clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { onOpen(path) },
        contentAlignment = Alignment.Center,
    ) {
        val loaded = image
        if (loaded != null) Image(loaded, name, contentScale = ContentScale.Crop, modifier = Modifier.widthIn(max = 260.dp).heightIn(max = 320.dp))
        else Box(Modifier.size(200.dp, 150.dp))
    }
}

@Composable
fun FileChip(name: String, onClick: (() -> Unit)?) {
    Row(
        Modifier.clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.Description, null, Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
    }
}

@Composable
fun inline(text: String, base: Color): AnnotatedString {
    val codeBg = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.08f)
    val link = MaterialTheme.colorScheme.primary
    return remember(text, base, codeBg, link) {
        buildAnnotatedString {
            for (span in Markdown.spans(text)) when (span) {
                is Span.Text -> withStyle(SpanStyle(
                    fontWeight = if (span.bold) FontWeight.SemiBold else null,
                    fontStyle = if (span.italic) FontStyle.Italic else null,
                    textDecoration = if (span.strike) TextDecoration.LineThrough else null,
                )) { append(span.text) }
                is Span.Code -> withStyle(SpanStyle(fontFamily = OpenBotType.mono, background = codeBg)) { append(" ${span.text} ") }
                is Span.Link -> withLink(LinkAnnotation.Url(span.url, TextLinkStyles(SpanStyle(color = link, textDecoration = TextDecoration.Underline)))) { append(span.text) }
            }
        }
    }
}

@Composable
fun MarkdownText(
    text: String,
    color: Color,
    modifier: Modifier = Modifier,
    cursor: Boolean = false,
    streaming: Boolean = cursor,
    refs: List<MessageRef> = emptyList(),
    onOpenRef: ((MessageRef) -> Unit)? = null,
) {
    // While a reply streams, only its settled head is promoted to generative components; the open tail stays plain
    // markdown, so a component whose payload is still partial never flickers between shapes.
    val gens = if (!streaming) {
        remember(text) { ChatWarmup.shape(text) }
    } else {
        val stream = remember { Markdown.Stream() }
        remember(text) { stream.render(text) }
    }
    val type = MaterialTheme.typography
    val endsInText = (gens.lastOrNull() as? Gen.Plain)?.block is Block.Paragraph
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for ((index, gen) in gens.withIndex()) key(index, gen::class) { GenView(gen, color) { block -> when (block) {
            is Block.Paragraph -> RefAwareParagraph(
                text = block.text,
                color = color,
                style = type.bodyLarge,
                refs = refs,
                mine = false,
                cursor = cursor && index == gens.lastIndex,
                onOpenRef = onOpenRef,
            )
            is Block.Heading -> Text(inline(block.text, color), color = color, style = when (block.level) { 1 -> type.headlineSmall; 2 -> type.titleLarge; else -> type.titleMedium })
            is Block.Quote -> Row(Modifier.padding(vertical = 2.dp)) {
                Box(Modifier.width(3.dp).height(20.dp).background(MaterialTheme.colorScheme.primary, RoundedCornerShape(2.dp)))
                Spacer(Modifier.width(10.dp))
                Text(inline(block.text, color), style = type.bodyLarge, color = color.copy(alpha = 0.8f))
            }
            is Block.Item -> Row(Modifier.padding(start = (block.depth * 16).dp)) {
                val bullet = when {
                    block.checked == true -> "☑"
                    block.checked == false -> "☐"
                    block.ordered -> "${block.number}."
                    else -> "•"
                }
                Text(bullet, style = type.bodyLarge, color = color.copy(alpha = 0.7f), modifier = Modifier.widthIn(min = 22.dp))
                RefAwareParagraph(
                    text = block.text,
                    color = color,
                    style = type.bodyLarge,
                    refs = refs,
                    mine = false,
                    cursor = false,
                    onOpenRef = onOpenRef,
                )
            }
            is Block.Code -> {
                val chart = remember(block) { if (isChartLanguage(block.language)) parseChart(block.code, block.language) else null }
                val stats = remember(block) { if (block.language.equals("stats", true)) parseStats(block.code) else emptyList() }
                val diagram = remember(block) { if (isDiagramLanguage(block.language)) parseDiagram(block.code) else null }
                if (diagram != null) DiagramCard(diagram, block.code) else if (chart != null) ChartCard(chart) else if (stats.isNotEmpty()) StatTiles(stats) else CodeBlock(block.language, block.code)
            }
            is Block.Table -> TableBlock(block, color)
            Block.Rule -> Box(Modifier.fillMaxWidth().height(1.dp).background(MaterialTheme.colorScheme.outlineVariant))
        } } }
        if (cursor && !endsInText) PulseDot(color)
    }
}

@Composable
internal fun refKindIcon(kind: String): ImageVector = when (kind) {
    "thread" -> Icons.Rounded.Forum
    "document" -> Icons.Rounded.Description
    "artifact" -> Icons.Rounded.WebAsset
    "file" -> Icons.Rounded.InsertDriveFile
    else -> Icons.Rounded.AlternateEmail
}

@Composable
internal fun RefChipPill(
    ref: MessageRef,
    mine: Boolean,
    onClick: ((MessageRef) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    val bg = if (mine) LocalOpenBot.current.onUserBubble.copy(alpha = 0.14f) else scheme.secondaryContainer
    val fg = if (mine) LocalOpenBot.current.onUserBubble else scheme.onSecondaryContainer
    val border = if (mine) LocalOpenBot.current.onUserBubble.copy(alpha = 0.25f) else scheme.outlineVariant.copy(alpha = 0.6f)
    Row(
        modifier
            .clip(CircleShape)
            .background(bg)
            .border(1.dp, border, CircleShape)
            .let { if (onClick != null) it.clickable(role = Role.Button, onClickLabel = "Open ${ref.label}") { onClick(ref) } else it }
            .padding(horizontal = 8.dp, vertical = 2.dp)
            .testTag("bubble.refChip"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(refKindIcon(ref.kind), contentDescription = null, modifier = Modifier.size(13.dp), tint = fg)
        Spacer(Modifier.width(4.dp))
        Text(
            ref.label,
            style = MaterialTheme.typography.labelMedium,
            color = fg,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RefAwareParagraph(
    text: String,
    color: Color,
    style: TextStyle,
    refs: List<MessageRef>,
    mine: Boolean,
    cursor: Boolean,
    onOpenRef: ((MessageRef) -> Unit)?,
) {
    val spans = remember(text, refs) { MessageRefs.splitSpans(text, refs) }
    val hasRefSpans = spans.any { it is RefTextSpan.Ref }
    if (!hasRefSpans) {
        if (cursor) {
            Text(
                buildAnnotatedString { append(inline(text, color)); append(" "); appendInlineContent(CURSOR, "●") },
                style = style,
                color = color,
                inlineContent = mapOf(CURSOR to cursorContent(color)),
            )
        } else {
            Text(inline(text, color), style = style, color = color)
        }
        return
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val chipStyle = MaterialTheme.typography.labelMedium
    val inlineMap = remember(spans, color, mine, chipStyle, density) {
        val map = LinkedHashMap<String, InlineTextContent>()
        if (cursor) map[CURSOR] = cursorContent(color)
        spans.forEachIndexed { idx, span ->
            if (span is RefTextSpan.Ref) {
                val measured = measurer.measure(span.ref.label, style = chipStyle, maxLines = 1, softWrap = false)
                val wPx = measured.size.width + with(density) { 38.dp.toPx() }
                val hPx = maxOf(with(density) { 22.dp.toPx() }, measured.size.height + with(density) { 6.dp.toPx() })
                val wSp = with(density) { wPx.toSp() }
                val hSp = with(density) { hPx.toSp() }
                map["ref:$idx"] = InlineTextContent(
                    Placeholder(wSp, hSp, PlaceholderVerticalAlign.Center),
                ) {
                    Box(Modifier.padding(vertical = 1.dp), contentAlignment = Alignment.Center) {
                        RefChipPill(span.ref, mine = mine, onClick = onOpenRef)
                    }
                }
            }
        }
        map
    }
    val annotated = buildAnnotatedString {
        spans.forEachIndexed { idx, span ->
            when (span) {
                is RefTextSpan.Text -> append(inline(span.text, color))
                is RefTextSpan.Ref -> appendInlineContent("ref:$idx", span.text)
            }
        }
        if (cursor) {
            append(" ")
            appendInlineContent(CURSOR, "●")
        }
    }
    Text(annotated, style = style, color = color, inlineContent = inlineMap)
}

private const val CURSOR = "cursor"

private fun cursorContent(color: Color) = InlineTextContent(Placeholder(0.6.em, 0.6.em, PlaceholderVerticalAlign.Center)) { PulseDot(color, Modifier.fillMaxSize()) }

@Composable
private fun PulseDot(color: Color, modifier: Modifier = Modifier.size(10.dp)) {
    val still = LocalOpenBot.current.reducedMotion
    val pulse = if (still) null else rememberInfiniteTransition(label = "cursor").animateFloat(
        0.55f, 1f, infiniteRepeatable(tween(560, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "cursor",
    )
    Box(
        modifier.testTag("bubble.cursor").graphicsLayer {
            val p = pulse?.value ?: 1f
            scaleX = p; scaleY = p; alpha = 0.5f + 0.5f * p
        }.background(color, CircleShape),
    )
}

@Composable
internal fun CodeBlock(language: String, code: String, copyText: String = code) {
    @Suppress("DEPRECATION") // LocalClipboard is suspend-only; these copies happen in click handlers.
    val clipboard = LocalClipboardManager.current
    val scheme = MaterialTheme.colorScheme
    val highlighted = remember(code, scheme) {
        buildAnnotatedString {
            for ((token, part) in Highlight.tokens(code)) {
                val color = when (token) {
                    Token.Keyword -> scheme.primary
                    Token.Text -> scheme.tertiary
                    Token.Comment -> scheme.onSurfaceVariant.copy(alpha = 0.7f)
                    Token.Number -> scheme.secondary
                    Token.Plain -> scheme.onSurface
                }
                withStyle(SpanStyle(color = color, fontStyle = if (token == Token.Comment) FontStyle.Italic else null)) { append(part) }
            }
        }
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(scheme.surfaceContainerLowest).border(1.dp, scheme.outlineVariant, RoundedCornerShape(18.dp))) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(language.ifEmpty { "code" }, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, modifier = Modifier.weight(1f))
            TextButton(onClick = { clipboard.setText(AnnotatedString(copyText)) }, colors = ButtonDefaults.textButtonColors(contentColor = scheme.onSurfaceVariant)) {
                Icon(Icons.Rounded.ContentCopy, null, Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Copy", style = MaterialTheme.typography.labelLarge)
            }
        }
        SelectionContainer {
            Text(
                highlighted, style = TextStyle(fontFamily = OpenBotType.mono, fontSize = MaterialTheme.typography.bodySmall.fontSize, lineHeight = MaterialTheme.typography.bodySmall.lineHeight),
                softWrap = false, modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, bottom = 14.dp),
            )
        }
    }
}

@Composable
internal fun TableBlock(table: Block.Table, color: Color) {
    var menu by remember { mutableStateOf(false) }
    val clipboard = androidx.compose.ui.platform.LocalClipboard.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val snackbar = bot.openbot.nativeapp.ui.LocalSnackbar.current
    fun copy(kind: String, text: String) { scope.launch { clipboard.setClipEntry(androidx.compose.ui.platform.ClipEntry(android.content.ClipData.newPlainText("Table", text))); snackbar.showSnackbar("Copied as $kind") } }
    Column(horizontalAlignment = Alignment.End) {
        Column(Modifier.horizontalScroll(rememberScrollState()).clip(RoundedCornerShape(14.dp)).border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(14.dp))) {
            (listOf(table.header) + table.rows).forEachIndexed { index, row ->
                Row(Modifier.background(if (index == 0) MaterialTheme.colorScheme.surfaceContainerHigh else Color.Transparent)) {
                    row.forEach { cell ->
                        Text(inline(cell, color), style = if (index == 0) MaterialTheme.typography.labelLarge else MaterialTheme.typography.bodyMedium, color = color,
                            modifier = Modifier.width(140.dp).padding(horizontal = 10.dp, vertical = 8.dp))
                    }
                }
            }
        }
        Box {
            androidx.compose.material3.TextButton({ menu = true }, Modifier.testTag("table.copy")) { Text("Copy table", style = MaterialTheme.typography.labelMedium) }
            bot.openbot.nativeapp.ui.common.GlassDropdown(menu, { menu = false }, "table.menu") {
                listOf(
                    bot.openbot.nativeapp.ui.common.MenuAction("As Markdown", null, "table.markdown") { copy("Markdown", tableMarkdown(table)) },
                    bot.openbot.nativeapp.ui.common.MenuAction("As CSV", null, "table.csv") { copy("CSV", tableCsv(table)) },
                )
            }
        }
    }
}

@Composable
fun ToolLine(message: Message) {
    val tool = message.tool
    val name = tool?.str("spoken") ?: tool?.str("summary") ?: tool?.str("name") ?: "Used a tool"
    val failed = tool?.bool("ok") == false
    val routine = name.contains("routine", ignoreCase = true) || tool?.str("kind") == "routine"
    val detail = tool?.str("detail")
    val thought = tool?.str("kind") in setOf("reasoning", "message")
    var open by rememberSaveable(message.id) { mutableStateOf(false) }
    Column {
    Row(Modifier.padding(horizontal = 20.dp, vertical = if (routine) 6.dp else 2.dp)
        .then(if (detail != null) Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = if (open) "Hide details" else "Show details") { open = !open } else Modifier)
        .then(if (routine) Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLow).padding(horizontal = 14.dp, vertical = 10.dp) else Modifier)
        .testTag(if (routine) "routine.card" else "tool"), verticalAlignment = Alignment.CenterVertically) {
        Icon(if (failed) Icons.Rounded.ErrorOutline else if (tool?.str("kind") == "reasoning") Icons.Rounded.Psychology else if (thought) Icons.Rounded.Notes else Icons.Rounded.Build, null, Modifier.size(14.dp), tint = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(8.dp))
        val status = when (tool?.str("status")) {
            "running" -> "Running"
            "completed" -> "Completed"
            "failed" -> "Failed"
            "stopped" -> "Stopped"
            else -> null
        }
        val reason = listOf("stopReason", "stoppedReason", "finishReason", "reason").firstNotNullOfOrNull { tool?.str(it) }
            ?: listOf("stopReason", "stoppedReason", "finishReason").firstNotNullOfOrNull { message.raw.str(it) }
        if (thought && detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
        else Text(listOfNotNull(name, status, tool?.str("elapsed"), reason?.takeIf { status == "Stopped" || status == "Failed" }).joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
    if (open && !thought && detail != null) androidx.compose.foundation.text.selection.SelectionContainer {
        Text(detail, Modifier.padding(start = 42.dp, end = 20.dp, bottom = 6.dp).clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(10.dp),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace), maxLines = 20, overflow = TextOverflow.Ellipsis)
    }
    }
}

@Composable
fun CompactionLine(message: Message) {
    val label = if (message.compaction?.timeBasedFreshStart == true) {
        "New conversation started"
    } else {
        "Compacted this chat. The whole chat stays here"
    }
    Box(
        Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 10.dp).testTag("compaction"),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
fun CardView(message: Message, workspace: Workspace, botId: String?, threadId: String, openPlugin: (String) -> Unit) {
    val original = message.card ?: return
    if (workspace.isOpenBot && botId != null && original["approval"] is JsonObject) return ApprovalCard(message, original, workspace, botId, threadId)
    val card = original
    if (workspace.isOpenBot) {
        if (botId != null && card.str("kind") in setOf("mcp-sign-in", "marketplace-suggestion")) {
            return bot.openbot.nativeapp.ui.settings.ChatConnectionCard(workspace, card, openPlugin)
        }
        if (card.str("kind") == "memory-receipt") {
            MemoryReceipt(card)
            return
        }
        if (card.str("kind") in setOf("notice", "usage", "dashboard-page", "skill-suggestion")) return EventCard(card, message.id, workspace, botId, threadId)
        if (card.str("kind") == "plan") return PlanCard(card)
        if (card.str("kind") == "subagents") return SubagentsCard(card)
        if (card.str("kind") == "a2ui") {
            val root = card["surface"] as? JsonObject
            if (root != null) A2uiCard(root)
            return
        }
        val prompt = io.github.ichiro786.openbotnative.data.openbot.TeamPrompt.from(card)
        if (prompt != null) return OpenBotPromptCard(message, prompt, workspace, botId)
    }
    val title = card.str("title").orEmpty()
    val subtitle = card.str("subtitle").orEmpty()
    val options = card["options"]?.let { it as? kotlinx.serialization.json.JsonArray }?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    val answered = card.str("answeredText") ?: card.str("answered")
    val closed = card.bool("expired") == true || card.bool("stopped") == true || card.bool("dismissed") == true
    val facts = remember(card) { CardFacts.of(card) }
    val permission = facts.kind != CardKind.Question
    val fixed = card.bool("fixedOptions") == true
    var reply by rememberSaveable(message.id) { mutableStateOf("") }
    var sent by remember(workspace, message.raw) { mutableStateOf<String?>(null) }
    var showPreview by rememberSaveable(message.id) { mutableStateOf(false) }
    var undoSent by remember(message.id) { mutableStateOf(false) }
    var pending by remember(message.id) { mutableStateOf(false) }
    fun answer(label: String, choice: CardReply) {
        if (pending || (botId == null && card.str("requestId").isNullOrBlank())) return
        pending = true
        val done: (Boolean) -> Unit = { accepted ->
            pending = false
            if (accepted) sent = label
        }
        workspace.answer(botId, threadId, message, choice, done)
    }
    val scheme = MaterialTheme.colorScheme
    val warn = facts.kind == CardKind.Purchase
    Column(
        Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()
            .clip(RoundedCornerShape(28.dp)).background(scheme.surfaceContainerHigh).padding(18.dp).testTag("card"),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val bg = when { warn -> scheme.errorContainer; permission -> scheme.tertiaryContainer; else -> scheme.primaryContainer }
            val fg = when { warn -> scheme.onErrorContainer; permission -> scheme.onTertiaryContainer; else -> scheme.onPrimaryContainer }
            Box(Modifier.size(36.dp).background(bg, CircleShape), contentAlignment = Alignment.Center) {
                Icon(cardIcon(facts.kind), null, tint = fg, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                if (facts.kind != CardKind.Question && facts.kind != CardKind.Permission) {
                    Text(facts.kind.label, style = MaterialTheme.typography.labelMedium, color = scheme.onSurfaceVariant, modifier = Modifier.testTag("card.kind"))
                }
                Text(title, style = MaterialTheme.typography.titleMedium)
            }
        }
        val summary = if (facts.kind == CardKind.Skill && facts.warnings.isNotEmpty() &&
            facts.warnings.all { subtitle.contains(it) }) subtitle.substringBefore("Warnings:").trim() else subtitle
        if (summary.isNotBlank()) {
            if (workspace.isOpenBot) Text(summary, color = scheme.onSurfaceVariant)
            else MarkdownText(summary, scheme.onSurfaceVariant)
        }
        facts.lines.filterNot { it == summary }.forEach { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.testTag("card.fact")) }
        facts.warnings.forEach { w ->
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(scheme.errorContainer.copy(alpha = 0.6f)).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = scheme.onErrorContainer, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(8.dp))
                Text(w, style = MaterialTheme.typography.labelMedium, color = scheme.onErrorContainer)
            }
        }
        facts.preview?.let { text ->
            TextButton(onClick = { showPreview = !showPreview }, modifier = Modifier.testTag("card.preview")) {
                Text(if (showPreview) "Hide SKILL.md" else "Show SKILL.md")
            }
            AnimatedVisibility(
                showPreview,
                enter = expandVertically(motion.size) + fadeIn(motion.effects()),
                exit = shrinkVertically(motion.sizeFast) + fadeOut(motion.effectsFast()),
            ) {
                SelectionContainer {
                    Text(
                        text,
                        style = TextStyle(fontFamily = OpenBotType.mono, fontSize = MaterialTheme.typography.bodySmall.fontSize, lineHeight = MaterialTheme.typography.bodySmall.lineHeight),
                        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(RoundedCornerShape(14.dp))
                            .background(scheme.surfaceContainerHighest).verticalScroll(rememberScrollState()).padding(12.dp),
                    )
                }
            }
        }
        val settled = facts.result ?: answered ?: sent
        when {
            facts.autoApplied -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(
                    if (facts.undone || undoSent) "Undone" else "Applied automatically",
                    style = MaterialTheme.typography.labelLarge, color = scheme.primary, modifier = Modifier.weight(1f),
                )
                val requestId = card.str("requestId")
                if (facts.undoable && !facts.undone && !undoSent && requestId != null) {
                    TextButton(enabled = !pending, onClick = {
                        pending = true
                        workspace.actThen({ accepted -> pending = false; undoSent = accepted }) { it.undoCard(threadId, requestId) }
                    }, modifier = Modifier.testTag("card.undo")) { Text("Undo") }
                }
            }
            pending -> androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
            settled != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.CheckCircle, null, tint = scheme.primary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(settled, style = MaterialTheme.typography.labelLarge, color = scheme.primary)
            }
            closed -> Text(if (card.bool("expired") == true) "This request expired" else if (card.bool("dismissed") == true) "Dismissed" else "Stopped before it was answered", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            botId == null && card.str("requestId").isNullOrBlank() -> Text("Ask for a new request to answer in this room", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
            else -> {
                options.forEachIndexed { index, option ->
                    val choose = { answer(option, CardReply.Choose(option)) }
                    val deny = option.equals("Deny", true) || option.equals("No", true)
                    when {
                        index == 0 && !deny -> Button(onClick = choose, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("card.option")) { Text(option) }
                        deny -> OutlinedButton(onClick = choose, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("card.option")) { Text(option) }
                        else -> FilledTonalButton(onClick = choose, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("card.option")) { Text(option) }
                    }
                }
                if (facts.kind == CardKind.Question && !fixed) {
                    OutlinedTextField(
                        reply, { reply = it }, Modifier.fillMaxWidth(), placeholder = { Text("Or answer in your own words") },
                        shape = RoundedCornerShape(20.dp), maxLines = 4,
                    )
                    if (reply.isNotBlank()) Button(onClick = { answer(reply, CardReply.Answer(reply.trim())) }, modifier = Modifier.align(Alignment.End)) { Text("Send answer") }
                }
                if (!workspace.isOpenBot) TextButton(onClick = { answer("Dismissed", CardReply.Dismiss) }, modifier = Modifier.align(Alignment.End)) { Text("Dismiss") }
            }
        }
    }
}

private fun cardIcon(kind: CardKind): androidx.compose.ui.graphics.vector.ImageVector = when (kind) {
    CardKind.Question -> Icons.AutoMirrored.Rounded.HelpOutline
    CardKind.Permission -> Icons.Rounded.Lock
    CardKind.Routine -> Icons.Rounded.Schedule
    CardKind.Webhook -> Icons.Rounded.Webhook
    CardKind.Automation -> Icons.Rounded.Bolt
    CardKind.Model -> Icons.Rounded.Tune
    CardKind.Skill -> Icons.Rounded.AutoAwesome
    CardKind.Mcp -> Icons.Rounded.Hub
    CardKind.Profile -> Icons.Rounded.Badge
    CardKind.Purchase -> Icons.Rounded.ShoppingCart
    CardKind.Send -> Icons.AutoMirrored.Rounded.Send
    CardKind.AppAction -> Icons.Rounded.Apps
    CardKind.Computer -> Icons.Rounded.Computer
    CardKind.Quota -> Icons.Rounded.SwapHoriz
    CardKind.Setup -> Icons.Rounded.Groups
}

@Composable
fun TypingDots(color: Color, dot: Int = 8) {
    val still = LocalOpenBot.current.reducedMotion
    val transition = if (still) null else rememberInfiniteTransition(label = "typing")
    Row(horizontalArrangement = Arrangement.spacedBy((dot * 0.6f).dp), modifier = Modifier.padding(vertical = (dot * 0.75f).dp)) {
        repeat(3) { index ->
            val lift = transition?.animateFloat(
                0f, 0f,
                infiniteRepeatable(keyframes {
                    durationMillis = 1_150
                    0f at index * 150 using FastOutSlowInEasing
                    1f at index * 150 + 260 using FastOutSlowInEasing
                    0f at index * 150 + 560
                }),
                label = "dot$index",
            )
            Box(
                Modifier.size(dot.dp)
                    .graphicsLayer { translationY = if (lift == null) 0f else -lift.value * dot.dp.toPx() * 0.75f }
                    .drawBehind { drawCircle(color.copy(alpha = if (lift == null) 0.6f else 0.4f + 0.6f * lift.value)) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Bubble(
    message: Message,
    workspace: Workspace,
    botId: String?,
    threadId: String,
    speaker: Triple<String, String?, String?>?,
    failed: Boolean,
    onLong: (Message, Rect) -> Unit,
    onOpenImage: (String) -> Unit,
    onDownload: (Message, FileRef) -> Unit,
    onRetry: (Message) -> Unit,
    onDiscard: (Message) -> Unit,
    highlighted: Boolean,
    revealFrom: Int? = null,
    held: Boolean = false,
    onReact: ((String) -> Unit)? = null,
    places: MutableMap<String, LayoutCoordinates>? = null,
    quoted: QuotedReply? = null,
    onJumpToQuote: ((String) -> Unit)? = null,
    onOpenRef: ((MessageRef) -> Unit)? = null,
) {
    val theme = LocalOpenBot.current
    val scheme = MaterialTheme.colorScheme
    val split = remember(message.id, message.text, message.attachments) { messageMedia(message) }
    val mine = message.isUser
    val pending = message.raw.bool("pending") == true
    val refs = message.refs
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 3.dp).testTag(if (mine) "bubble.user" else "bubble.bot"),
        horizontalAlignment = if (mine) Alignment.End else Alignment.Start,
    ) {
        if (speaker != null && !mine) Row(Modifier.padding(start = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PixelSprite(speaker.second, BotColors.of(speaker.third), Modifier.size(16.dp), static = true)
            Spacer(Modifier.width(6.dp))
            Text(speaker.first, style = MaterialTheme.typography.labelMedium, color = BotColors.of(speaker.third))
        }
        if (quoted != null) QuotedReplyPill(
            quoted = quoted,
            onClick = if (quoted.found && onJumpToQuote != null) ({ onJumpToQuote(quoted.targetId) }) else null,
            modifier = Modifier.padding(bottom = 4.dp),
        )
        split.images.forEach { AttachmentImage(workspace, it.path, it.name, Modifier.padding(bottom = 4.dp), onOpenImage) }
        if (split.files.isNotEmpty()) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(bottom = 4.dp)) {
            split.files.forEach { file -> FileChip(file.name) { onDownload(message, file) } }
        }
        TeamAttachments(remember(message.attachments) { message.attachments.filter { it.kind == "openbot" } })
        split.audio.forEach { note -> VoiceNoteRow(workspace, note, Modifier.padding(bottom = 4.dp)) }
        val full = split.text + split.pastes.joinToString("") { "\n\n```\n$it\n```" }
        val text = if (revealFrom != null) rememberReveal(full, revealFrom) else full
        val unmatchedRefs = remember(message.id, full, refs) {
            refs.filterNot { MessageRefs.containsTag(full, it.label) }
        }
        if (unmatchedRefs.isNotEmpty()) {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.padding(bottom = 4.dp).testTag("bubble.refs"),
            ) {
                unmatchedRefs.forEach { ref -> RefChipPill(ref, mine = false, onClick = onOpenRef) }
            }
        }
        if (full.isNotBlank()) {
            val sending by animateFloatAsState(if (pending && !failed) 1f else 0f, motion.effects(), label = "sending")
            val showSending by remember { derivedStateOf { sending > 0f } }
            val placed = remember { arrayOfNulls<LayoutCoordinates>(1) }
            fun bounds() = boundsOf(placed[0])
            var pressed by remember { mutableStateOf(false) }
            val sink by animateFloatAsState(if (pressed && !theme.reducedMotion) 0.96f else 1f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium), label = "sink")
            Row(verticalAlignment = Alignment.Bottom) {
                if (mine && showSending) Icon(
                    Icons.Rounded.Schedule, "Sending…",
                    Modifier.padding(end = 6.dp, bottom = 6.dp).size(14.dp).graphicsLayer { alpha = sending * 0.7f }.testTag("bubble.sending"),
                    tint = scheme.onSurfaceVariant,
                )
                BubbleBody(
                    text, mine, highlighted,
                    Modifier
                        .onPlaced { placed[0] = it; places?.put(message.id, it) }
                        .graphicsLayer { scaleX = sink; scaleY = sink; alpha = if (held) 0f else 1f }
                        .semantics { onLongClick("Message actions") { onLong(message, bounds()); true } }
                        .pointerInput(message.id) {
                            detectTapGestures(
                                onPress = { pressed = true; tryAwaitRelease(); pressed = false },
                                onLongPress = { onLong(message, bounds()) },
                            )
                        },
                    streaming = text.length < full.length,
                    refs = refs,
                    onOpenRef = onOpenRef,
                )
            }
        }
        val tally = remember(message.reactions) { message.reactions.tally() }
        val reactors = remember(message.reactions) {
            if (message.reactions.isEmpty()) emptyMap()
            else message.reactions.groupBy({ it.emoji }) { r ->
                when {
                    r.by == "user" -> "You"
                    !r.name.isNullOrBlank() -> r.name!!
                    r.by.startsWith("bot:") -> r.by.removePrefix("bot:")
                    r.by.isNotBlank() -> r.by
                    else -> "Bot"
                }
            }
        }
        ReactionChips(
            tally = tally,
            alignEnd = mine,
            enabled = onReact != null,
            onToggle = { emoji -> onReact?.invoke(emoji) },
            reactorsByEmoji = reactors,
        )
        if (pending && failed) Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Not sent", style = MaterialTheme.typography.labelMedium, color = scheme.error)
            TextButton(onClick = { onRetry(message) }) { Text("Retry") }
            TextButton(onClick = { onDiscard(message) }) { Text("Discard") }
        }
    }
}

/** A message's bubble in the conversation's style, so the hold menu can lift an exact copy of it. */
@Composable
fun BubbleBody(
    text: String,
    mine: Boolean,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    refs: List<MessageRef> = emptyList(),
    onOpenRef: ((MessageRef) -> Unit)? = null,
) {
    val theme = LocalOpenBot.current
    val scheme = MaterialTheme.colorScheme
    val prefs = LocalCustom.current
    val flat = theme.chat == Preset.Tonal && !mine
    val background = when {
        highlighted -> scheme.tertiaryContainer
        mine -> theme.userBubble
        flat -> Color.Transparent
        else -> theme.botBubble
    }
    val ink = when { highlighted -> scheme.onTertiaryContainer; mine -> theme.onUserBubble; else -> theme.onBotBubble }
    val ground by animateColorAsState(background, motion.effectsSlow(), label = "bubble")
    Box(
        modifier
            .widthIn(max = if (flat) 640.dp else 320.dp)
            .clip(when (prefs[Option.Bubble]) {
                "Round" -> RoundedCornerShape(24.dp)
                "Square" -> RoundedCornerShape(8.dp)
                else -> BubbleShape(mine)
            })
            .drawBehind { drawRect(ground) }
            .padding(horizontal = if (flat) 8.dp else 16.dp, vertical = if (prefs[Option.Compact] == "On") 5.dp else 11.dp),
    ) {
        if (mine) {
            RefAwareParagraph(
                text = text,
                color = ink,
                style = MaterialTheme.typography.bodyLarge,
                refs = refs,
                mine = true,
                cursor = false,
                onOpenRef = onOpenRef,
            )
        } else {
            MarkdownText(text, ink, cursor = streaming, streaming = streaming, refs = refs, onOpenRef = onOpenRef)
        }
    }
}

fun BubbleShape(mine: Boolean) = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = if (mine) 24.dp else 8.dp, bottomEnd = if (mine) 8.dp else 24.dp)

@Composable
fun LiveBubble(text: String?, body: String?, color: String?, onShown: (String) -> Unit = {}, modifier: Modifier = Modifier) {
    val theme = LocalOpenBot.current
    val shown = rememberReveal(text.orEmpty())
    SideEffect { onShown(shown) }
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).testTag("bubble.live"), verticalAlignment = Alignment.Bottom) {
        Box(
            Modifier.widthIn(max = 320.dp).clip(RoundedCornerShape(24.dp, 24.dp, 24.dp, 8.dp))
                .background(if (theme.chat == Preset.Tonal) Color.Transparent else theme.botBubble)
                .padding(horizontal = 16.dp, vertical = 11.dp),
        ) {
            if (shown.isBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                PixelSprite(body, BotColors.of(color), Modifier.size(20.dp), Mood.Thinking, smooth = true)
                Spacer(Modifier.width(10.dp))
                TypingDots(theme.onBotBubble)
            } else MarkdownText(shown, theme.onBotBubble, cursor = true)
        }
    }
}

/** Where a placed bubble is on screen now; worked out only when asked, not on every scroll frame. */
internal fun boundsOf(coordinates: LayoutCoordinates?): Rect =
    coordinates?.takeIf { it.isAttached }?.let { Rect(it.positionInRoot(), it.size.toSize()) } ?: Rect.Zero

@Composable
fun QuotedReplyPill(quoted: QuotedReply, onClick: (() -> Unit)?, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .widthIn(max = 320.dp)
            .height(IntrinsicSize.Min)
            .clip(RoundedCornerShape(16.dp))
            .background(scheme.surfaceContainerHigh.copy(alpha = 0.85f))
            .let { if (onClick != null) it.clickable(role = Role.Button, onClickLabel = "Go to quoted message", onClick = onClick) else it }
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("bubble.quote"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier
                .width(3.dp)
                .fillMaxHeight()
                .clip(CircleShape)
                .background(if (quoted.found) scheme.primary else scheme.outline),
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f, fill = false)) {
            if (!quoted.author.isNullOrBlank()) {
                Text(quoted.author, style = MaterialTheme.typography.labelLarge, color = scheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                quoted.snippet,
                style = MaterialTheme.typography.bodyMedium,
                color = if (quoted.found) scheme.onSurfaceVariant else scheme.onSurfaceVariant.copy(alpha = 0.7f),
                maxLines = 4,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun formatVoiceClock(ms: Long): String {
    val total = (ms / 1000L).coerceAtLeast(0L)
    return "${total / 60}:${(total % 60).toString().padStart(2, '0')}"
}

@Composable
fun VoiceNoteRow(workspace: Workspace, attachment: Attachment, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var playing by remember(attachment.path) { mutableStateOf(false) }
    var loading by remember(attachment.path) { mutableStateOf(false) }
    var failed by remember(attachment.path) { mutableStateOf(false) }
    var speed by remember(attachment.path) { mutableFloatStateOf(1f) }
    var positionMs by remember(attachment.path) { mutableLongStateOf(0L) }
    var durationMs by remember(attachment.path) { mutableLongStateOf(attachment.durationMs ?: 0L) }
    var transcriptOpen by remember(attachment.path) { mutableStateOf(false) }
    var player by remember(attachment.path) { mutableStateOf<MediaPlayer?>(null) }

    DisposableEffect(attachment.path) {
        onDispose {
            runCatching { player?.stop(); player?.release() }
            player = null
        }
    }

    LaunchedEffect(playing, player) {
        while (playing) {
            val mp = player ?: break
            positionMs = runCatching { mp.currentPosition.toLong() }.getOrDefault(positionMs)
            if (durationMs <= 0L) durationMs = runCatching { mp.duration.toLong() }.getOrDefault(0L)
            delay(200)
        }
    }

    fun togglePlay() {
        val existing = player
        if (existing != null) {
            if (playing) {
                runCatching { existing.pause() }
                playing = false
            } else {
                runCatching {
                    if (android.os.Build.VERSION.SDK_INT >= 23) existing.playbackParams = existing.playbackParams.setSpeed(speed)
                    existing.start()
                    playing = true
                }.onFailure { failed = true }
            }
            return
        }
        if (loading) return
        loading = true; failed = false
        scope.launch {
            try {
                val bytes = workspace.client?.audioAttachmentBytes(attachment.path) ?: throw IllegalStateException("Audio unavailable")
                val dir = File(context.cacheDir, "voice").apply { mkdirs() }
                val safeName = attachment.path.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_")
                val file = File(dir, safeName.ifEmpty { "note.audio" })
                withContext(Dispatchers.IO) { file.writeBytes(bytes) }
                val mp = MediaPlayer().apply {
                    setDataSource(file.absolutePath)
                    prepare()
                    if (android.os.Build.VERSION.SDK_INT >= 23) playbackParams = playbackParams.setSpeed(speed)
                    setOnCompletionListener {
                        playing = false
                        positionMs = 0L
                    }
                    start()
                }
                player = mp
                if (mp.duration > 0) durationMs = mp.duration.toLong()
                playing = true
            } catch (_: Exception) {
                failed = true
            } finally {
                loading = false
            }
        }
    }

    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
    Column(
        modifier
            .widthIn(min = 220.dp, max = 300.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .testTag("bubble.audio"),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(scheme.primary)
                    .clickable(role = Role.Button, onClickLabel = if (playing) "Pause voice note" else "Play voice note", onClick = ::togglePlay),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    if (playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                    null,
                    tint = scheme.onPrimary,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                LinearProgressIndicator(
                    progress = { progress },
                    modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (failed) "Audio unavailable" else if (loading) "Loading…" else formatVoiceClock(if (playing || positionMs > 0L) positionMs else durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = if (failed) scheme.error else scheme.onSurfaceVariant,
                    )
                    Text(
                        if (speed == 1f) "1×" else if (speed == 1.5f) "1.5×" else "2×",
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.primary,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClickLabel = "Change playback speed") {
                                speed = when (speed) { 1f -> 1.5f; 1.5f -> 2f; else -> 1f }
                                if (android.os.Build.VERSION.SDK_INT >= 23) runCatching { player?.let { it.playbackParams = it.playbackParams.setSpeed(speed) } }
                            }
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Icon(Icons.Rounded.GraphicEq, null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
        val transcript = attachment.text?.trim().orEmpty()
        if (transcript.isNotEmpty()) {
            Text(
                if (transcriptOpen) "Hide transcript" else "Show transcript",
                style = MaterialTheme.typography.labelSmall,
                color = scheme.primary,
                modifier = Modifier
                    .clickable(role = Role.Button) { transcriptOpen = !transcriptOpen }
                    .testTag("bubble.audio.transcript"),
            )
            if (transcriptOpen) {
                Text(transcript, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
            }
        }
    }
}
