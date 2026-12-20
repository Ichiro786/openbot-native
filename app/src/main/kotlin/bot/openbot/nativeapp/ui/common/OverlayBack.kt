package bot.openbot.nativeapp.ui.common

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import bot.openbot.nativeapp.ui.theme.LocalDusk
import bot.openbot.nativeapp.ui.theme.Motion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Seek the overlay's existing animation. Only a completed gesture runs the normal close path. */
@Composable
internal fun OverlayBack(
    shown: Animatable<Float, AnimationVector1D>,
    closing: Boolean = false,
    peek: Float = .04f,
    onCommit: () -> Unit,
) {
    val still = LocalDusk.current.reducedMotion
    val scope = rememberCoroutineScope()
    PredictiveBackHandler { events ->
        if (closing) {
            events.collect {}
            return@PredictiveBackHandler
        }
        val start = shown.value.coerceIn(0f, 1f)
        try {
            events.collect { if (!still) shown.snapTo(start * (1f - peek * it.progress.coerceIn(0f, 1f))) }
        } catch (cancel: CancellationException) {
            if (!still) scope.launch { shown.animateTo(1f, Motion.effects(false)) }
            throw cancel
        }
        onCommit()
    }
}

@Composable
internal fun DismissOnBack(shown: Animatable<Float, AnimationVector1D>, onDismiss: () -> Unit, peek: Float = .04f) {
    val still = LocalDusk.current.reducedMotion
    val scope = rememberCoroutineScope()
    val closing = remember(shown) { mutableStateOf(false) }
    OverlayBack(shown, closing.value, peek) {
        if (closing.value) return@OverlayBack
        closing.value = true
        scope.launch {
            if (!still) shown.animateTo(0f, Motion.effectsSlow(false))
            onDismiss()
        }
    }
}

// The detail and its list are siblings. Share only the active animation within this entry.
internal class DetailMotion {
    val progress = mutableStateOf<(() -> Float)?>(null)
}

internal val LocalDetailMotion = staticCompositionLocalOf<DetailMotion?> { null }

@Composable
internal fun Modifier.predictivePage(onDismiss: () -> Unit): Modifier {
    val shown = remember { Animatable(1f) }
    val detail = LocalDetailMotion.current
    val progress = remember(shown) { { 1f - shown.value } }
    DisposableEffect(detail, progress) {
        detail?.progress?.value = progress
        onDispose { detail?.progress?.value = null }
    }
    DismissOnBack(shown, peek = 1f, onDismiss = onDismiss)
    return backLayer(progress)
        .background(MaterialTheme.colorScheme.background)
        .pointerInput(Unit) { detectTapGestures {} }
}

// Keep the list available for the peek without exposing its controls to accessibility.
@Composable
internal fun Modifier.behindDetail(covered: Boolean): Modifier {
    if (!covered) return this
    val hidden = clearAndSetSemantics {}
    val detail = LocalDetailMotion.current ?: return hidden
    if (LocalDusk.current.reducedMotion) return hidden
    return hidden.previousLayer { detail.progress.value?.invoke() ?: 0f }
}
