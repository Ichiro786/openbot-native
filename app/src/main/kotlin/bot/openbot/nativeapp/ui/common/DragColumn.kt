package bot.openbot.nativeapp.ui.common

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.zIndex
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.Motion

/** Where a row dragged by [moved] pixels from [from] lands, given the heights of all rows. */
internal fun dropIndex(from: Int, moved: Float, heights: List<Int>): Int {
    var at = from
    var left = moved
    if (moved > 0) while (at < heights.lastIndex && left > heights[at + 1] / 2f) { left -= heights[at + 1]; at++ }
    else while (at > 0 && -left > heights[at - 1] / 2f) { left += heights[at - 1]; at-- }
    return at
}

/**
 * A short list whose order the person changes by holding a row and moving it, as on Home.
 * The row lifts with the shared springs, its neighbours make room, and a tick marks each place it passes.
 */
@Composable
internal fun <T> DragColumn(items: List<T>, key: (T) -> Any, modifier: Modifier = Modifier, move: (from: Int, to: Int) -> Unit, row: @Composable (T) -> Unit) {
    val still = LocalOpenBot.current.reducedMotion
    val haptic = rememberHaptic()
    val heights = remember { mutableStateMapOf<Any, Int>() }
    val latest by rememberUpdatedState(items)
    val moveTo by rememberUpdatedState(move)
    var dragged by remember { mutableStateOf<Any?>(null) }
    var moved by remember { mutableFloatStateOf(0f) }
    val sizes = items.map { heights[key(it)] ?: 0 }
    val from = items.indexOfFirst { key(it) == dragged }
    val target = if (from < 0) -1 else dropIndex(from, moved, sizes)
    var passed by remember { mutableIntStateOf(-1) }
    LaunchedEffect(target) { if (target >= 0 && passed >= 0 && target != passed) haptic(Haptic.TAP); passed = target }
    Column(modifier) {
        items.forEachIndexed { index, item ->
            val id = key(item)
            val lifted = id == dragged
            // A neighbour between the lifted row and its landing place steps aside by the lifted row's height.
            val room = when {
                from < 0 || lifted -> 0f
                index in (from + 1)..target -> -(sizes[from]).toFloat()
                index in target until from -> sizes[from].toFloat()
                else -> 0f
            }
            val shift by animateFloatAsState(room, Motion.spatialFast(still), label = "make room")
            val scale by animateFloatAsState(if (lifted) Motion.LiftScale else 1f, Motion.spatialFast(still), label = "lift")
            Column(Modifier.zIndex(if (lifted) 1f else 0f).onSizeChanged { heights[id] = it.height }
                .graphicsLayer { translationY = if (lifted) moved else shift; scaleX = scale; scaleY = scale; shadowElevation = if (lifted) 12f else 0f }
                .pointerInput(id, items.size) {
                    detectDragGesturesAfterLongPress(
                        onDragStart = { dragged = id; moved = 0f; haptic(Haptic.LONG) },
                        onDrag = { change, amount -> change.consume(); moved += amount.y },
                        onDragEnd = {
                            val start = latest.indexOfFirst { key(it) == id }
                            val end = if (start < 0) start else dropIndex(start, moved, latest.map { heights[key(it)] ?: 0 })
                            dragged = null; moved = 0f
                            if (start >= 0 && end != start) { moveTo(start, end); haptic(Haptic.CONFIRM) }
                        },
                        onDragCancel = { dragged = null; moved = 0f },
                    )
                }) { row(item) }
        }
    }
}
