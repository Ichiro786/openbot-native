package bot.openbot.nativeapp.ui.chat

import androidx.compose.runtime.rememberUpdatedState
import bot.openbot.nativeapp.ui.theme.LocalBackdrop
import bot.openbot.nativeapp.ui.theme.Motion
import bot.openbot.nativeapp.ui.theme.Surface
import bot.openbot.nativeapp.ui.common.MenuBack
import bot.openbot.nativeapp.ui.common.dismissMenuOutside
import bot.openbot.nativeapp.ui.common.predictivePage
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.automirrored.rounded.CallSplit
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Autorenew
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Flag
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.TextFields
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import kotlinx.coroutines.delay
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import bot.openbot.nativeapp.protocol.Reaction
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.LocalHaze
import bot.openbot.nativeapp.ui.theme.glass
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import bot.openbot.nativeapp.ui.theme.LowResolution
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** A held message and where its bubble sits on screen, in root pixels. */
data class Held(val id: String, val bounds: Rect)

class MenuItem(val label: String, val icon: ImageVector, val tag: String, val destructive: Boolean = false, val onClick: () -> Unit)

fun Act.icon(reading: Boolean): ImageVector = when (this) {
    Act.Reply -> Icons.AutoMirrored.Rounded.Reply
    Act.Copy -> Icons.Rounded.ContentCopy
    Act.Select -> Icons.Rounded.TextFields
    Act.Share -> Icons.Rounded.Share
    Act.ReadAloud -> if (reading) Icons.Rounded.Stop else Icons.AutoMirrored.Rounded.VolumeUp
    Act.Regenerate -> Icons.Rounded.Autorenew
    Act.Edit -> Icons.Rounded.Edit
    Act.DeleteDown -> Icons.Rounded.Delete
    Act.Pin, Act.Unpin -> Icons.Rounded.PushPin
    Act.Report -> Icons.Rounded.Flag
    Act.Branch -> Icons.AutoMirrored.Rounded.CallSplit
}

object MenuIcons {
    val open = Icons.AutoMirrored.Rounded.OpenInNew
    val link = Icons.Rounded.Link
    val code = Icons.Rounded.Code
    val save = Icons.Rounded.Download
}

/**
 * The hold menu: the chat blurs and dims, the bubble lifts out of it where it was, reactions open above it and the
 * actions below, both kept on screen. A tap outside, Back or any choice closes it, and the bubble settles back.
 */
@Composable
fun MessageMenu(
    held: Held,
    mine: Boolean,
    reactions: Set<String>?,
    groups: List<List<MenuItem>>,
    onReact: (String) -> Unit,
    onDismiss: () -> Unit,
    bubble: @Composable () -> Unit,
) {
    val theme = LocalOpenBot.current
    val haze = LocalHaze.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val progress = remember { Animatable(if (theme.reducedMotion) 1f else 0f) }
    var closing by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val backdrop = LocalBackdrop.current
    LaunchedEffect(theme.reducedMotion) {
        if (theme.reducedMotion) progress.snapTo(1f) else progress.animateTo(1f, spring(Motion.SpatialDamping, Motion.SpatialStiffness))
    }
    if (!theme.reducedMotion) backdrop.Follow(progress.asState())
    fun close(then: () -> Unit = {}) {
        if (closing) return
        closing = true
        scope.launch {
            if (!theme.reducedMotion) progress.animateTo(0f, spring(dampingRatio = 1f, stiffness = 900f))
            onDismiss()
            then()
        }
    }
    var picker by remember { mutableStateOf(false) }
    if (picker) EmojiPicker({ picker = false }) { emoji ->
        picker = false
        close { onReact(emoji) }
    }
    MenuBack(progress, closing, !picker) { close() }

    val fade = remember { { progress.value.coerceIn(0f, 1f) } }
    val topInset = WindowInsets.statusBars.getTop(density) + with(density) { 12.dp.roundToPx() }
    val bottomInset = WindowInsets.navigationBars.getBottom(density) + with(density) { 12.dp.roundToPx() }
    val gap = with(density) { 10.dp.roundToPx() }
    val edge = with(density) { 10.dp.roundToPx() }

    Box(
        Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }.testTag("menu"),
    ) {
        Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = fade() }
                .let { m ->
                    if (haze != null) m.hazeEffect(state = haze, style = HazeStyle(
                        backgroundColor = Color.Black, tints = listOf(HazeTint(Color.Black.copy(alpha = if (theme.dark) 0.42f else 0.18f))),
                        blurRadius = 18.dp, noiseFactor = 0f, fallbackTint = HazeTint(Color.Black.copy(alpha = 0.55f)),
                    ), block = LowResolution) else m.background(Color.Black.copy(alpha = 0.55f))
                }
                .dismissMenuOutside { close() }
                .testTag("menu.scrim"),
        )
        Layout(
            content = {
                if (reactions != null) ReactionBar(reactions, Modifier.layoutId("pill"), { picker = true }) { emoji ->
                    haptic(Haptic.CONFIRM)
                    close { onReact(emoji) }
                }
                Box(Modifier.layoutId("bubble").testTag("menu.bubble")) { bubble() }
                ActionCard(groups, fade, Modifier.layoutId("card")) { item -> haptic(Haptic.TAP); close(item.onClick) }
            },
            modifier = Modifier.fillMaxSize(),
        ) { measurables, constraints ->
            val loose = constraints.copy(minWidth = 0, minHeight = 0)
            val pill = measurables.firstOrNull { it.layoutId == "pill" }?.measure(loose)
            val available = constraints.maxHeight - topInset - bottomInset
            val card = measurables.first { it.layoutId == "card" }.measure(loose.copy(maxHeight = (available * 0.62f).roundToInt()))
            val pillH = pill?.height?.plus(gap) ?: 0
            val roomForBubble = (available - pillH - card.height - gap).coerceAtLeast(with(density) { 72.dp.roundToPx() })
            val bubbleWidth = held.bounds.width.roundToInt().coerceIn(1, constraints.maxWidth)
            val bubblePlaceable = measurables.first { it.layoutId == "bubble" }.measure(Constraints.fixedWidth(bubbleWidth).copy(maxHeight = roomForBubble))
            val startTop = (held.bounds.top - origin.y).roundToInt()
            val lowest = constraints.maxHeight - bottomInset - card.height - gap - bubblePlaceable.height
            val highest = topInset + pillH
            val restTop = if (lowest < highest) highest else startTop.coerceIn(highest, lowest)
            val left = (held.bounds.left - origin.x).roundToInt()
            val right = left + bubblePlaceable.width
            fun side(width: Int) = (if (mine) right - width else left).coerceIn(edge, (constraints.maxWidth - width - edge).coerceAtLeast(edge))
            layout(constraints.maxWidth, constraints.maxHeight) {
                fun offset() = (restTop - startTop) * fade()
                bubblePlaceable.placeWithLayer(left, startTop) {
                    translationY = offset()
                    val p = progress.value
                    val lift = 1f + 0.03f * p
                    scaleX = lift; scaleY = lift
                    shadowElevation = 24f * fade()
                    shape = RoundedCornerShape(24.dp)
                    clip = false
                }
                pill?.placeWithLayer(side(pill.width), startTop - gap - pill.height) {
                    translationY = offset()
                    val p = progress.value
                    alpha = fade()
                    val s = 0.6f + 0.4f * p
                    scaleX = s; scaleY = s
                    transformOrigin = TransformOrigin(if (mine) 1f else 0f, 1f)
                }
                card.placeWithLayer(side(card.width), startTop + bubblePlaceable.height + gap) {
                    translationY = offset()
                    val p = progress.value
                    alpha = fade()
                    val s = 0.82f + 0.18f * p
                    scaleX = s; scaleY = s
                    transformOrigin = TransformOrigin(if (mine) 1f else 0f, 0f)
                }
            }
        }
    }
}

@Composable
private fun ReactionBar(mine: Set<String>, modifier: Modifier, more: () -> Unit, onPick: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val still = LocalOpenBot.current.reducedMotion
    Row(
        modifier.glass(CircleShape, surface = Surface.Overlay, style = LocalOpenBot.current.chat).padding(horizontal = 6.dp, vertical = 4.dp).horizontalScroll(rememberScrollState()).testTag("menu.reactions"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Reaction.ALL.forEachIndexed { index, emoji ->
            val chosen = emoji in mine
            val pop = remember(still) { Animatable(if (still) 1f else 0f) }
            if (!still) LaunchedEffect(pop, index) {
                delay(Motion.StaggerMs * index.toLong())
                pop.animateTo(1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium))
            }
            Box(
                Modifier.size(48.dp)
                    .graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                    .background(if (chosen) scheme.primaryContainer else Color.Transparent, CircleShape)
                    .clickable(role = Role.Button, onClickLabel = if (chosen) "Remove $emoji" else "React $emoji") { onPick(emoji) }
                    .semantics { contentDescription = emoji; selected = chosen }
                    .testTag("react.$index"),
                contentAlignment = Alignment.Center,
            ) { Text(emoji, fontSize = 24.sp) }
        }
        androidx.compose.material3.IconButton(more, Modifier.testTag("react.more")) {
            androidx.compose.material3.Icon(Icons.Rounded.Add, "More reactions")
        }
    }
}

@Composable
private fun ActionCard(groups: List<List<MenuItem>>, appear: () -> Float, modifier: Modifier, onPick: (MenuItem) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Column(
        modifier.width(252.dp).glass(RoundedCornerShape(26.dp), surface = Surface.Overlay, style = LocalOpenBot.current.chat).verticalScroll(rememberScrollState()).padding(vertical = 6.dp).testTag("menu.actions"),
    ) {
        groups.filter { it.isNotEmpty() }.forEachIndexed { g, group ->
            if (g > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp, horizontal = 14.dp), color = scheme.onSurface.copy(alpha = 0.08f))
            group.forEach { item ->
                val tint = if (item.destructive) scheme.error else scheme.onSurface
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp)
                        .clickable(role = Role.Button) { onPick(item) }
                        .padding(horizontal = 18.dp, vertical = 10.dp)
                        .graphicsLayer { alpha = appear() }
                        .testTag("menu.${item.tag}"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(item.label, style = MaterialTheme.typography.bodyLarge, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(12.dp))
                    Icon(item.icon, null, Modifier.size(20.dp), tint = tint.copy(alpha = 0.8f))
                }
            }
        }
    }
}

/**
 * M3E reaction chips tucked against a bubble's bottom corner: each emoji once with its count.
 * Tapping toggles the user's own reaction; long-pressing shows who reacted when actor info is present.
 * Uses [FlowRow] so multiple emojis wrap cleanly instead of clipping horizontally.
 */
@Composable
fun ReactionChips(
    tally: List<Triple<String, Int, Boolean>>,
    alignEnd: Boolean,
    enabled: Boolean,
    onToggle: (String) -> Unit,
    reactorsByEmoji: Map<String, List<String>> = emptyMap(),
) {
    if (tally.isEmpty()) return
    val scheme = MaterialTheme.colorScheme
    val still = LocalOpenBot.current.reducedMotion
    FlowRow(
        Modifier
            .offset(y = (-6).dp)
            .padding(start = if (alignEnd) 0.dp else 10.dp, end = if (alignEnd) 10.dp else 0.dp)
            .testTag("reactions"),
        horizontalArrangement = Arrangement.spacedBy(5.dp, if (alignEnd) Alignment.End else Alignment.Start),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tally.forEach { (emoji, count, chosen) ->
            val pop = remember(emoji, still) { Animatable(if (still) 1f else 0.5f) }
            LaunchedEffect(emoji, count, still) {
                if (!still) {
                    pop.snapTo(0.72f)
                    pop.animateTo(1f, spring(dampingRatio = 0.52f, stiffness = Spring.StiffnessMedium))
                }
            }
            var showWho by remember(emoji) { mutableStateOf(false) }
            val who = reactorsByEmoji[emoji].orEmpty()
            val chipLabel = if (who.isNotEmpty()) "$emoji by ${who.joinToString(", ")}" else "$emoji ($count)"
            Box {
                Row(
                    Modifier
                        .graphicsLayer { scaleX = pop.value; scaleY = pop.value }
                        .clip(CircleShape)
                        .background(if (chosen) scheme.primaryContainer else scheme.surfaceContainerHigh)
                        .border(
                            width = 1.5.dp,
                            color = if (chosen) scheme.primary.copy(alpha = 0.6f) else scheme.background,
                            shape = CircleShape,
                        )
                        .combinedClickable(
                            enabled = enabled || who.isNotEmpty(),
                            role = Role.Button,
                            onClickLabel = if (chosen) "Remove $emoji" else "React $emoji",
                            onLongClickLabel = if (who.isNotEmpty()) "See who reacted" else null,
                            onClick = { if (enabled) onToggle(emoji) },
                            onLongClick = if (who.isNotEmpty()) ({ showWho = true }) else null,
                        )
                        .semantics {
                            contentDescription = chipLabel
                            if (who.isNotEmpty()) onLongClick("See who reacted") { showWho = true; true }
                        }
                        .padding(horizontal = 8.dp, vertical = 3.dp)
                        .testTag("reaction.chip"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(emoji, fontSize = 14.sp)
                    if (count > 1) {
                        Spacer(Modifier.width(3.dp))
                        Text(
                            "$count",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (chosen) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                        )
                    }
                }
                if (who.isNotEmpty()) {
                    DropdownMenu(expanded = showWho, onDismissRequest = { showWho = false }) {
                        who.forEach { label ->
                            DropdownMenuItem(
                                text = { Text("$emoji  $label", style = MaterialTheme.typography.bodyMedium) },
                                onClick = { showWho = false },
                            )
                        }
                    }
                }
            }
        }
    }
}

/** Thresholds for the reply pull, by who sent the message (src/mobile/swipe-reply.ts, after Telegram iOS). */
private const val REPLY_IN = 45
private const val REPLY_OUT = 60
private const val REPLY_MAX = 180
private const val BACK_EDGE = 24

/** The row's slide for a finger [dx] along: right only, 1:1 up to the threshold, then resisting, never past the max. */
fun replyOffset(dx: Float, threshold: Float, max: Float): Float = when {
    dx <= 0f -> 0f
    dx <= threshold -> dx
    else -> {
        val over = dx - threshold
        val range = 100f * (max / REPLY_MAX)
        (threshold + (1f - 1f / (over * 0.4f / range + 1f)) * range).coerceAtMost(max)
    }
}

/** Drag a message right to reply to it: the reply arrow grows in behind it and arms at the threshold with a tick. */
@Composable
fun SwipeToReply(enabled: Boolean, mine: Boolean, onReply: () -> Unit, timestamp: Long? = null, content: @Composable () -> Unit) {
    if (!enabled) return content()
    val density = LocalDensity.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    val threshold = with(density) { (if (mine) REPLY_OUT else REPLY_IN).dp.toPx() }
    val max = with(density) { REPLY_MAX.dp.toPx() }
    val edge = with(density) { BACK_EDGE.dp.toPx() }
    val still = LocalOpenBot.current.reducedMotion
    val shift = remember { Animatable(0f) }
    val reply by rememberUpdatedState(onReply)
    var pulled by remember { mutableFloatStateOf(0f) }
    var armed by remember { mutableStateOf(false) }
    var ignored by remember { mutableStateOf(false) }
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.fillMaxWidth().pointerInput(mine, timestamp, still) {
            detectHorizontalDragGestures(
                onDragStart = { start -> ignored = start.x < edge; pulled = 0f; armed = false },
                onDragEnd = {
                    if (armed && !ignored) reply()
                    armed = false
                    scope.launch { if (still) shift.snapTo(0f) else shift.animateTo(0f, spring(dampingRatio = 0.9f, stiffness = 700f)) }
                },
                onDragCancel = { armed = false; scope.launch { if (still) shift.snapTo(0f) else shift.animateTo(0f, spring(stiffness = 700f)) } },
                onHorizontalDrag = { change, dx ->
                    if (ignored) return@detectHorizontalDragGestures
                    pulled += dx
                    val next = if (timestamp != null && pulled < 0) pulled.coerceAtLeast(-max) else replyOffset(pulled, threshold, max)
                    if (next != 0f) change.consume()
                    val nowArmed = next >= threshold
                    if (nowArmed && !armed) haptic(Haptic.CONFIRM)
                    armed = nowArmed
                    scope.launch { shift.snapTo(next) }
                },
            )
        },
    ) {
        if (timestamp != null) {
            Text(remember(timestamp) { java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(timestamp)) },
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 8.dp).graphicsLayer {
                    alpha = (-shift.value / max).coerceIn(0f, 1f)
                }, style = MaterialTheme.typography.labelSmall)
        }
        Box(
            Modifier.align(Alignment.CenterStart).padding(start = 14.dp).size(34.dp)
                .graphicsLayer {
                    val reach = (shift.value / threshold).coerceIn(0f, 1f)
                    alpha = reach
                    scaleX = 0.5f + 0.5f * reach
                    scaleY = scaleX
                }
                .background(if (armed) scheme.primary else scheme.surfaceContainerHighest, CircleShape),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.AutoMirrored.Rounded.Reply, null, Modifier.size(18.dp), tint = if (armed) scheme.onPrimary else scheme.onSurfaceVariant) }
        Box(Modifier.graphicsLayer { translationX = shift.value }) { content() }
    }
}

/** Every word of a message, selectable, on its own page (src/mobile/viewers select-text). */
@Composable
fun SelectTextPage(text: String, onClose: () -> Unit) {
    bot.openbot.nativeapp.ui.common.BeforeKeyboardBack(onClose)
    Column(Modifier.fillMaxSize().predictivePage(onClose).testTag("select.text")) {
        GlassTopBar("Select text", onClose)
        SelectionContainer(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 8.dp).navigationBarsPadding()) {
            Text(text, style = MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp))
        }
    }
}

/** The conversation's pinned message under the header: tap to go to it, the pin to take it down. */
@Composable
fun PinnedBar(text: String, onOpen: () -> Unit, onUnpin: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).glass(RoundedCornerShape(22.dp), style = LocalOpenBot.current.chat)
            .clickable(role = Role.Button, onClickLabel = "Go to the pinned message", onClick = onOpen)
            .padding(start = 14.dp, end = 4.dp, top = 6.dp, bottom = 6.dp)
            .testTag("chat.pinned"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(3.dp, 30.dp).background(scheme.primary, CircleShape))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text("Pinned", style = MaterialTheme.typography.labelMedium, color = scheme.primary)
            Text(text.replace('\n', ' '), style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (onUnpin != null) Box(
            Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = "Unpin", onClick = onUnpin).testTag("chat.unpin"),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.PushPin, "Unpin", Modifier.size(18.dp), tint = scheme.onSurfaceVariant) }
    }
}
