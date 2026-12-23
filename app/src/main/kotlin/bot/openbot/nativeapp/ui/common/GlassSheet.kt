package bot.openbot.nativeapp.ui.common

import bot.openbot.nativeapp.ui.theme.Surface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.dismiss
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.glass
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Handle to close a [GlassSheet] with its exit motion, from inside it. */
class SheetScope(val close: (then: () -> Unit) -> Unit)

/**
 * A bottom sheet drawn in the screen itself, so its frosted glass blurs the screen behind it (a dialog window cannot).
 * It rises on a spring, dims what is behind it, and closes on Back, a tap outside or a drag down.
 */
@Composable
fun GlassSheet(onDismiss: () -> Unit, tag: String = "sheet", content: @Composable ColumnScope.(SheetScope) -> Unit) {
    val still = LocalOpenBot.current.reducedMotion
    val scope = rememberCoroutineScope()
    val shown = remember { Animatable(if (still) 1f else 0f) }
    var height by remember { mutableIntStateOf(1) }
    var drag by remember { mutableStateOf(0f) }
    var settling by remember { mutableStateOf<Job?>(null) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(still) { if (still) shown.snapTo(1f) else shown.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = 420f)) }
    fun close(then: () -> Unit = {}) {
        if (closing) return
        closing = true
        scope.launch {
            if (!still) shown.animateTo(0f, spring(dampingRatio = 1f, stiffness = 700f))
            onDismiss()
            then()
        }
    }
    OverlayBack(shown, closing, peek = .12f) { close() }
    val sheet = remember { SheetScope { then -> close(then) } }
    val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.86f).dp
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) }.background(Color.Black.copy(alpha = 0.42f))
                .pointerInput(Unit) { detectTapGestures { close() } },
        )
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(horizontal = 8.dp).padding(bottom = 8.dp)
                .heightIn(max = maxHeight)
                .onSizeChanged { height = it.height.coerceAtLeast(1) }
                .graphicsLayer { translationY = (1f - shown.value) * (height + 40f) + drag }
                .glass(RoundedCornerShape(32.dp), surface = Surface.Overlay)
                .draggable(
                    rememberDraggableState { delta -> drag = (drag + delta).coerceAtLeast(0f) },
                    Orientation.Vertical,
                    onDragStarted = { settling?.cancel() },
                    onDragStopped = { velocity ->
                        if (drag > height * 0.25f || velocity > 1_800f) close()
                        else if (still) drag = 0f
                        else settling = scope.launch {
                            val from = drag
                            Animatable(from).animateTo(0f, spring(stiffness = 700f)) { drag = value }
                        }
                    },
                )
                .navigationBarsPadding()
                .focusGroup()
                .semantics {
                    paneTitle = "Options"
                    isTraversalGroup = true
                    dismiss { close(); true }
                }
                .testTag(tag),
        ) {
            Box(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp), contentAlignment = Alignment.Center) {
                Box(Modifier.size(36.dp, 4.dp).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.25f), CircleShape))
            }
            content(sheet)
        }
    }
}
