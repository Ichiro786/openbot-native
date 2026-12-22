package bot.openbot.nativeapp.ui.home

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.Motion
import bot.openbot.nativeapp.ui.theme.motion
import kotlin.math.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

private val detent = 56.dp
private val titles = listOf("Your bots", "Marketplace", "Artifacts")

internal fun homeTarget(start: Int, position: Float): Int {
    val shift = position - start
    return (start + (shift + .15f * shift.sign).roundToInt()).coerceIn(0, 2)
}

@Stable
internal class HomePages(initial: Int, val select: (Int) -> Unit) {
    var position by mutableFloatStateOf(initial.toFloat())
    var page by mutableIntStateOf(initial)
    var popout by mutableStateOf<Offset?>(null)
    var origin = Offset.Zero
    var animation: Job? = null
}

@Composable
internal fun rememberHomePages(place: String): HomePages {
    var saved by rememberSaveable(place) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    val spring = motion.spatialFast<Float>()
    lateinit var pages: HomePages
    val move by rememberUpdatedState<(Int) -> Unit> { next ->
        pages.animation?.cancel()
        if (next != pages.page) haptic(Haptic.TAP)
        pages.page = next
        saved = next
        pages.animation = scope.launch {
            animate(pages.position, next.toFloat(), animationSpec = spring) { value, _ ->
                pages.position = value.coerceIn(0f, 2f)
            }
        }
    }
    pages = remember(place) { HomePages(saved) { move(it) } }
    PredictiveBackHandler(enabled = pages.page != 0) { events ->
        val from = pages.page
        pages.animation?.cancel()
        try {
            events.collect { pages.position = from * (1f - it.progress) }
            pages.select(0)
        } catch (cancelled: CancellationException) {
            pages.select(from)
            throw cancelled
        }
    }
    return pages
}

@Composable
internal fun PageTitle(pages: HomePages, index: Int) {
    val haptic = rememberHaptic()
    var anchor by remember { mutableStateOf(Offset.Zero) }
    val next = if (index == 2) 1 else index + 1
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(titles[index], style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                .semantics {
                    heading()
                    onClick(titles[next]) { pages.select(next); true }
                    customActions = titles.mapIndexedNotNull { target, label ->
                        if (target == index) null else CustomAccessibilityAction(label) { pages.select(target); true }
                    }
                }
                .onGloballyPositioned { anchor = it.positionInRoot() }
                .graphicsLayer { alpha = if (pages.popout == null) 1f else 0f }
                .pointerInput(pages, index, haptic) {
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        down.consume()
                        pages.animation?.cancel()
                        val start = pages.page
                        var target = start
                        try {
                            // One recognizer owns tap, immediate drag and drag after a hold.
                            val first = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                var change: PointerInputChange
                                do {
                                    change = awaitPointerEvent().changes.first { it.id == down.id }
                                } while (change.pressed && !change.isConsumed &&
                                    (change.position - down.position).getDistance() < viewConfiguration.touchSlop)
                                change
                            }
                            if (first == null) {
                                pages.popout = anchor - pages.origin
                                haptic(Haptic.LONG)
                            } else if (first.isConsumed) return@awaitEachGesture
                            else if (!first.pressed) {
                                first.consume()
                                target = next
                                return@awaitEachGesture
                            }
                            var change = first
                            while (true) {
                                val event = change ?: awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                val dy = if (change != null) event.position.y - down.position.y else event.positionChange().y
                                change = null
                                if (event.isConsumed) break
                                event.consume()
                                pages.position = (pages.position - dy / detent.toPx()).coerceIn(0f, 2f)
                                if (!event.pressed) {
                                    target = homeTarget(start, pages.position)
                                    break
                                }
                            }
                        } finally {
                            pages.popout = null
                            pages.select(target)
                        }
                    }
                })
        if (index > 0) IconButton({ pages.select(index - 1) }) {
            Icon(Icons.Rounded.KeyboardArrowDown, titles[index - 1])
        }
        if (index < 2) IconButton({ pages.select(index + 1) }) {
            Icon(Icons.Rounded.KeyboardArrowUp, titles[index + 1])
        }
    }
}

internal fun Modifier.pageMotion(pages: HomePages, index: Int): Modifier = graphicsLayer {
    val offset = (index - pages.position).coerceIn(-1f, 1f)
    translationY = offset * detent.toPx()
    alpha = 1f - abs(offset)
}

@Composable
internal fun HomeLayers(pages: HomePages, content: @Composable BoxScope.() -> Unit) {
    val anchor = pages.popout
    val scheme = MaterialTheme.colorScheme
    val lift = animateFloatAsState(if (anchor == null || motion.still) 1f else Motion.LiftScale,
        motion.spatialFast(), label = "Title lift")
    Box(Modifier.fillMaxSize().onGloballyPositioned { pages.origin = it.positionInRoot() }) {
        Box(Modifier.fillMaxSize().then(if (anchor == null) Modifier else Modifier.blur(16.dp)), content = content)
        if (anchor != null) {
            Box(Modifier.matchParentSize().background(scheme.scrim.copy(alpha = .32f)))
            val inset = 12.dp
            val shift = with(LocalDensity.current) { inset.roundToPx() }
            Surface(Modifier.absoluteOffset { IntOffset(anchor.x.roundToInt() - shift, anchor.y.roundToInt() - shift) }
                .graphicsLayer { scaleX = lift.value; scaleY = lift.value }
                .clearAndSetSemantics {}, shape = MaterialTheme.shapes.extraLarge,
                color = scheme.surfaceContainerHighest, shadowElevation = 8.dp) {
                Box(Modifier.padding(horizontal = inset).padding(top = inset)
                    .height(detent * 1.4f).clipToBounds()) {
                    titles.forEachIndexed { index, title ->
                        Text(title, style = MaterialTheme.typography.displaySmall, maxLines = 1,
                            modifier = Modifier.graphicsLayer {
                                val delta = index - pages.position
                                translationY = delta * detent.toPx()
                                alpha = (1f - abs(delta) * .6f).coerceAtLeast(0f)
                            })
                    }
                }
            }
        }
    }
}
