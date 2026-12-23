package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.ui.theme.LocalCustom
import bot.openbot.nativeapp.data.Option
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

val Emphasized = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f)

/**
 * Shows [target] growing smoothly from [from] characters, so text that arrives in bursts reads as steady typing.
 * Emits on a frame-aligned cadence ([StreamReveal.MIN_EMIT_INTERVAL_NANOS]) so 90/120Hz displays do not recompose
 * markdown on every single VSync while preserving smooth perceived streaming and exact final settlement.
 */
@Composable
fun rememberReveal(target: String, from: Int = 0): String {
    val still = !LocalCustom.current.animate(Option.Reveal, LocalOpenBot.current.reducedMotion)
    var shown by remember { mutableIntStateOf(from.coerceIn(0, target.length)) }
    val latest by rememberUpdatedState(target)
    LaunchedEffect(still) {
        if (still) return@LaunchedEffect
        snapshotFlow { latest.length }.collectLatest { length ->
            if (shown > length) shown = length
            var last = 0L
            var lastEmit = 0L
            var carry = 0f
            var pendingIndex = shown
            while (pendingIndex < latest.length) {
                withFrameNanos { now ->
                    val dt = if (last == 0L) 0.016f else ((now - last) / 1_000_000_000f).coerceIn(0f, 0.1f)
                    last = now
                    carry += revealSpeed(latest.length - pendingIndex) * dt
                    val step = carry.toInt()
                    if (step > 0) {
                        carry -= step
                        pendingIndex = safeCut(latest, pendingIndex + step)
                    }
                    val reached = pendingIndex >= latest.length
                    if (pendingIndex != shown && StreamReveal.shouldEmit(lastEmit, now, reached)) {
                        shown = pendingIndex
                        lastEmit = now
                    }
                }
            }
            if (shown != pendingIndex) shown = pendingIndex
        }
    }
    return if (still || shown >= target.length) target else target.substring(0, shown)
}

/** A one-time entrance: rises from [rise] below, fades in and settles from a slight scale, anchored at [origin]. */
@Composable
fun Modifier.arrive(enabled: Boolean, rise: Dp = 14.dp, origin: TransformOrigin = TransformOrigin(0f, 1f)): Modifier {
    val still = LocalOpenBot.current.reducedMotion
    if (!enabled || still) return this
    val progress = remember { Animatable(0f) }
    val distance = with(LocalDensity.current) { rise.toPx() }
    LaunchedEffect(Unit) { launch { progress.animateTo(1f, bot.openbot.nativeapp.ui.theme.Motion.spatial(false, 0.001f)) } }
    return graphicsLayer {
        val p = progress.value
        alpha = (p * 1.6f).coerceAtMost(1f)
        translationY = (1f - p) * distance
        scaleX = 0.94f + 0.06f * p
        scaleY = 0.94f + 0.06f * p
        transformOrigin = origin
    }
}
