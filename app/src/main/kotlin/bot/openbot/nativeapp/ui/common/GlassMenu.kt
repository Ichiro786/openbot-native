package bot.openbot.nativeapp.ui.common

import bot.openbot.nativeapp.ui.theme.LocalBackdrop
import bot.openbot.nativeapp.ui.theme.Motion
import bot.openbot.nativeapp.ui.theme.LowResolution
import androidx.compose.ui.graphics.Color
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect
import bot.openbot.nativeapp.ui.theme.Surface
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.dismiss
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.theme.LocalDusk
import bot.openbot.nativeapp.ui.theme.LocalHaze
import bot.openbot.nativeapp.ui.theme.glass
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

sealed interface MenuEntry

data class MenuAction(
    val label: String,
    val icon: ImageVector?,
    val tag: String,
    val destructive: Boolean = false,
    val enabled: Boolean = true,
    val selected: Boolean = false,
    val onClick: () -> Unit,
) : MenuEntry

data class MenuHeader(val label: String) : MenuEntry

data object MenuDivider : MenuEntry

internal data class OpenMenu(val anchor: Rect, val entries: List<MenuEntry>, val tag: String, val id: Long, val haze: HazeState? = null, val above: Boolean = false)

/** The app's one menu layer: [show] opens a frosted menu by the given anchor, drawn in the window so it blurs what is behind it. */
@Stable
class Menus {
    internal var closingId by mutableStateOf<Long?>(null)
    private var counter = 0L
    internal var open by mutableStateOf<OpenMenu?>(null)
        private set

    fun show(anchor: Rect, entries: List<MenuEntry>, tag: String = "menu.glass", haze: HazeState? = null, above: Boolean = false) {
        open = OpenMenu(anchor, entries, tag, ++counter, haze, above)
    }

    internal fun clear(id: Long) {
        if (open?.id == id) open = null
    }
}

val LocalMenus = staticCompositionLocalOf { Menus() }

/** Remembers where this element sits on screen, for a menu to open beside it. */
fun Modifier.menuAnchor(onBounds: (Rect) -> Unit): Modifier = onGloballyPositioned { onBounds(it.boundsInRoot()) }

/**
 * A frosted menu beside the element this is placed in, opened each time [expanded] turns true. The menu layer owns it from
 * then, so [onDismiss] runs as it opens.
 */
@Composable
fun GlassDropdown(expanded: Boolean, onDismiss: () -> Unit, tag: String = "menu.glass", above: Boolean = false, entries: () -> List<MenuEntry>) {
    val menus = LocalMenus.current
    val haze = LocalHaze.current
    var bounds by remember { mutableStateOf(Rect.Zero) }
    Spacer(Modifier.size(0.dp).onGloballyPositioned { bounds = (it.parentLayoutCoordinates ?: it).boundsInRoot() })
    LaunchedEffect(expanded) {
        if (expanded) {
            menus.show(bounds, entries(), tag, haze, above)
            onDismiss()
        }
    }
}

@Composable
fun MenuLayer(menus: Menus) {
    val scope = rememberCoroutineScope()
    val open = menus.open ?: return
    val still = LocalDusk.current.reducedMotion
    val haptic = rememberHaptic()
    val shown = remember(open.id) { Animatable(if (still) 1f else 0f) }
    var closing by remember(open.id) { mutableStateOf(false) }
    val backdrop = LocalBackdrop.current
    LaunchedEffect(open.id) { haptic(Haptic.TAP) }
    LaunchedEffect(open.id, still) {
        if (still) shown.snapTo(1f) else shown.animateTo(1f, spring(Motion.SpatialDamping, Motion.SpatialStiffness * 1.6f))
    }
    if (!still) backdrop.Follow(shown.asState())
    fun close(then: () -> Unit = {}) {
        if (closing) return
        closing = true
        menus.closingId = open.id
        then()
        scope.launch {
            if (!still) shown.animateTo(0f, spring(dampingRatio = 1f, stiffness = 1_400f))
            menus.clear(open.id)
        }
    }
    OverlayBack(shown, closing) { close() }
    val density = LocalDensity.current
    val margin = with(density) { 12.dp.toPx() }
    val gap = with(density) { 6.dp.toPx() }
    val anchor = open.anchor
    var origin by remember(open.id) { mutableStateOf(TransformOrigin(1f, 0f)) }
    CompositionLocalProvider(LocalHaze provides open.haze) {
    Box(Modifier.fillMaxSize().pointerInput(open.id) { detectTapGestures { close() } }.testTag("menu.scrim")) {
        // the screen behind frosts over as the menu opens: a light blur that fades in, never re-blurred per frame by radius
        val behind = open.haze
        if (behind != null && !still) Box(
            Modifier.fillMaxSize()
                .graphicsLayer { alpha = shown.value.coerceIn(0f, 1f) }
                .hazeEffect(
                    state = behind,
                    style = HazeStyle(
                        backgroundColor = Color.Black,
                        tints = listOf(HazeTint(Color.Black.copy(alpha = if (LocalDusk.current.dark) 0.30f else 0.10f))),
                        blurRadius = 10.dp, noiseFactor = 0f, fallbackTint = HazeTint(Color.Black.copy(alpha = 0.35f)),
                    ),
                    block = LowResolution,
                ),
        )
        Layout(
            content = {
                Column(
                    Modifier.width(264.dp).heightIn(max = 520.dp)
                        .graphicsLayer {
                            val p = shown.value
                            alpha = p.coerceIn(0f, 1f)
                            scaleX = 0.82f + 0.18f * p
                            scaleY = 0.72f + 0.28f * p
                            transformOrigin = origin
                        }
                        .glass(RoundedCornerShape(28.dp), surface = Surface.Overlay)
                        .pointerInput(Unit) { detectTapGestures {} }
                        .verticalScroll(rememberScrollState())
                        .padding(vertical = 8.dp)
                        .focusGroup()
                        .semantics {
                            paneTitle = "Menu"
                            isTraversalGroup = true
                            dismiss { close(); true }
                        }
                        .testTag(open.tag),
                ) {
                    open.entries.forEachIndexed { index, entry ->
                        when (entry) {
                            is MenuAction -> MenuRow(entry, Modifier.graphicsLayer {
                                if (!still) {
                                    val enter = (shown.value * 1.4f - index * 0.05f).coerceIn(0f, 1f)
                                    alpha = enter
                                    translationY = (1f - enter) * 18f
                                }
                            }) {
                                haptic(Haptic.TAP)
                                close(entry.onClick)
                            }
                            is MenuHeader -> Text(
                                entry.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp, bottom = 4.dp),
                            )
                            MenuDivider -> Box(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).height(1.dp)
                                    .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f)),
                            )
                        }
                    }
                }
            },
        ) { measurables, constraints ->
            val card = measurables.first().measure(Constraints(maxWidth = constraints.maxWidth, maxHeight = ((if (open.above) anchor.top - gap else constraints.maxHeight.toFloat()) - 2 * margin).roundToInt().coerceAtLeast(0)))
            val rightSide = anchor.center.x > constraints.maxWidth / 2f
            val x = (if (rightSide) anchor.right - card.width else anchor.left).coerceIn(margin, (constraints.maxWidth - card.width - margin).coerceAtLeast(margin))
            val below = anchor.bottom + gap
            val fitsBelow = !open.above && below + card.height <= constraints.maxHeight - margin
            val y = if (fitsBelow) below else (anchor.top - gap - card.height).coerceAtLeast(margin)
            origin = TransformOrigin(if (rightSide) 1f else 0f, if (fitsBelow) 0f else 1f)
            layout(constraints.maxWidth, constraints.maxHeight) { card.place(x.roundToInt(), y.roundToInt()) }
        }
    }
    }
}

@Composable
private fun MenuRow(entry: MenuAction, modifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val tint = when {
        !entry.enabled -> scheme.onSurface.copy(alpha = 0.38f)
        entry.destructive -> scheme.error
        else -> scheme.onSurface
    }
    Row(
        modifier.fillMaxWidth().padding(horizontal = 8.dp).heightIn(min = 52.dp)
            .background(if (entry.selected) scheme.secondaryContainer.copy(alpha = 0.55f) else androidx.compose.ui.graphics.Color.Transparent, RoundedCornerShape(18.dp))
            .clickable(enabled = entry.enabled, role = Role.Button, onClick = onClick)
            .semantics { selected = entry.selected }
            .padding(horizontal = 14.dp)
            .testTag(entry.tag),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        if (entry.icon != null) {
            Icon(entry.icon, null, Modifier.size(22.dp), tint = if (entry.destructive || !entry.enabled) tint else scheme.onSurfaceVariant)
            Spacer(Modifier.width(16.dp))
        }
        Text(entry.label, style = MaterialTheme.typography.bodyLarge, color = tint, modifier = Modifier.weight(1f))
        if (entry.selected) Icon(Icons.Rounded.Check, null, Modifier.size(20.dp), tint = scheme.primary)
    }
}
