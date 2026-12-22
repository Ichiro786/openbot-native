package bot.openbot.nativeapp.ui.home

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.animate
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.motion
import kotlinx.coroutines.*
import kotlin.math.*

private val titles = listOf("Your bots", "Marketplace", "Artifacts")

internal fun homeTarget(start: Int, position: Float): Int {
    val shift = position - start
    return (start + (shift + .15f * shift.sign).roundToInt()).coerceIn(0, 2)
}

@Stable
internal class HomePages(initial: Int, val select: (Int) -> Unit) {
    var position by mutableFloatStateOf(initial.toFloat())
    var page by mutableIntStateOf(initial)
    var animation: Job? = null
}

@Composable
internal fun rememberHomePages(place: String): HomePages {
    var saved by rememberSaveable(place) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    val spring = motion.spatialSlow<Float>()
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
    val distance = with(LocalDensity.current) { 80.dp.toPx() }
    val drag = rememberDraggableState { delta ->
        pages.position = (pages.position - delta / distance).coerceIn(0f, 2f)
    }
    val next = if (index == 2) 1 else index + 1
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, top = 16.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(titles[index], style = MaterialTheme.typography.displaySmall,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                .semantics {
                    heading()
                    customActions = titles.mapIndexedNotNull { target, label ->
                        if (target == index) null else CustomAccessibilityAction(label) { pages.select(target); true }
                    }
                }
                .draggable(drag, Orientation.Vertical, onDragStarted = { pages.animation?.cancel() },
                    onDragStopped = { pages.select(homeTarget(index, pages.position)) })
                .combinedClickable(onClick = { pages.select(next) }, onLongClick = { pages.select(next) }))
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
    translationY = offset * 80.dp.toPx()
    alpha = 1f - abs(offset)
}
