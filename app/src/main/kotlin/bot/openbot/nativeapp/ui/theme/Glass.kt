package bot.openbot.nativeapp.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import android.app.ActivityManager
import android.content.Context
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import bot.openbot.nativeapp.data.Preset
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeEffectScope
import dev.chrisbanes.haze.HazeInputScale
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/** Blurs a downscaled copy of the backdrop: the same look at a large radius, for a fraction of the work each frame. */
@OptIn(ExperimentalHazeApi::class)
val LowResolution: HazeEffectScope.() -> Unit = { inputScale = HazeInputScale.Auto }

private val FullResolution: HazeEffectScope.() -> Unit = {}

/** Fades the effect out over its lowest part, so a full-width header ends in a soft edge instead of a line. */
@OptIn(ExperimentalHazeApi::class)
private val SoftEdge: HazeEffectScope.() -> Unit = {
    inputScale = HazeInputScale.Auto
    mask = Brush.verticalGradient(0f to Color.Black, 0.84f to Color.Black, 1f to Color.Transparent)
}

/** While a list scrolls, the blur samples a quarter-resolution backdrop: it is moving too fast to read, and flings stay at 120 Hz. */
@OptIn(ExperimentalHazeApi::class)
private val Scrolling: HazeEffectScope.() -> Unit = { inputScale = HazeInputScale.Fixed(0.25f) }

@OptIn(ExperimentalHazeApi::class)
private val ScrollingSoftEdge: HazeEffectScope.() -> Unit = {
    inputScale = HazeInputScale.Fixed(0.25f)
    mask = Brush.verticalGradient(0f to Color.Black, 0.84f to Color.Black, 1f to Color.Transparent)
}

/**
 * How much backdrop blur the phone can afford. [lowTier] phones (low-RAM, or under 4 GB) skip the blur and paint
 * the style's opaque fallback tint, the same as phones below API 31; [scrolling] lowers the blur's resolution mid-fling.
 */
@Stable
class GlassBudget(val lowTier: Boolean) {
    var scrolling by mutableStateOf(false)

    companion object {
        fun of(context: Context): GlassBudget {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memory = ActivityManager.MemoryInfo().also { manager?.getMemoryInfo(it) }
            val low = manager == null || manager.isLowRamDevice || (memory.totalMem in 1 until 4L * 1024 * 1024 * 1024)
            return GlassBudget(low)
        }
    }
}

val LocalGlassBudget = staticCompositionLocalOf { GlassBudget(false) }

/** Reports [state]'s scrolling to the glass budget, so the bars over it blur cheaply while it moves. */
@Composable
fun TrackScrolling(state: ScrollableState) {
    val budget = LocalGlassBudget.current
    LaunchedEffect(state, budget) {
        snapshotFlow { state.isScrollInProgress }.collect { budget.scrolling = it }
    }
    DisposableEffect(budget) { onDispose { budget.scrolling = false } }
}

val LocalHaze = staticCompositionLocalOf<HazeState?> { null }

/** True under a live picture (the bot's browser or computer), whose glass is blurred at full resolution. */
val LocalLiveBackdrop = staticCompositionLocalOf { false }

/** What a piece of glass is for, which decides how much of the page shows through it. */
enum class Surface {
    /** Bars and buttons that float over scrolling content: the search bar, the composer, chips. */
    Floating,

    /** A screen's top bar, with content scrolling under it. */
    Header,

    /** Sheets, menus and dialogs, read on their own over the page. */
    Overlay,
}

/** How one style paints one [Surface]: the tints over the blur, its radius, edge and shadow. */
@Immutable
data class GlassSpec(
    val tints: List<Color>,
    val ground: Color,
    val blur: Dp,
    val edge: Brush?,
    val shadow: Color?,
    val fallback: Color,
    val softEdge: Boolean = false,
)

/**
 * The glass of [style] for [surface] in [scheme]. Each style keeps its own character: AMOLED Pixel is dark and
 * immersive with a lit edge, Tonal Expressive is tinted by its palette with soft depth, Quiet Ink is pale and flat
 * with a hairline.
 */
fun glassSpec(style: Preset, surface: Surface, scheme: ColorScheme, dark: Boolean, black: Boolean): GlassSpec {
    val ground = scheme.background
    val shade = if (dark) Color.Black.copy(alpha = 0.6f) else Color.Black.copy(alpha = 0.16f)
    fun hairline(alpha: Float): Brush = SolidColor(scheme.onSurface.copy(alpha = alpha))
    fun lit(top: Float, bottom: Float) = Brush.verticalGradient(listOf(Color.White.copy(alpha = top), Color.White.copy(alpha = bottom)))
    return when (style) {
        Preset.Amoled -> when (surface) {
            Surface.Floating -> if (dark) GlassSpec(
                listOf(scheme.surfaceContainerHigh.copy(alpha = 0.34f), Color.Black.copy(alpha = if (black) 0.36f else 0.26f)),
                ground, 24.dp, lit(0.16f, 0.04f), shade, Color(0xF0151517),
            ) else GlassSpec(listOf(Color.White.copy(alpha = 0.62f)), ground, 24.dp, hairline(0.07f), shade, Color(0xF5FFFFFF))
            Surface.Header -> GlassSpec(
                listOf(scheme.surfaceContainerHigh.copy(alpha = if (dark) 0.62f else 0.70f)),
                ground, 22.dp, hairline(if (dark) 0.10f else 0.07f), null, scheme.surfaceContainerHigh.copy(alpha = 0.94f),
            )
            Surface.Overlay -> GlassSpec(
                listOf(scheme.surfaceContainerHigh.copy(alpha = if (dark) 0.66f else 0.74f)),
                ground, 22.dp, if (dark) lit(0.14f, 0.05f) else hairline(0.07f), shade, scheme.surfaceContainerHigh.copy(alpha = 0.96f),
            )
        }
        Preset.Tonal -> when (surface) {
            Surface.Floating -> if (dark) GlassSpec(
                listOf(scheme.surfaceContainerHigh.copy(alpha = 0.30f), Color.Black.copy(alpha = 0.30f), scheme.primary.copy(alpha = 0.05f)),
                ground, 28.dp, hairline(0.09f), shade.copy(alpha = 0.45f), Color(0xF01A1A1E),
            ) else GlassSpec(
                listOf(scheme.surfaceContainerHigh.copy(alpha = 0.58f), Color.White.copy(alpha = 0.18f)),
                ground, 28.dp, hairline(0.06f), shade.copy(alpha = 0.10f), scheme.surfaceContainerHigh.copy(alpha = 0.96f),
            )
            Surface.Header -> GlassSpec(
                listOf(scheme.surfaceContainerLow.copy(alpha = if (dark) 0.72f else 0.78f)),
                ground, 30.dp, null, null, scheme.surfaceContainerLow.copy(alpha = 0.96f), softEdge = true,
            )
            Surface.Overlay -> GlassSpec(
                listOf(scheme.surfaceContainerHigh.copy(alpha = if (dark) 0.78f else 0.82f)),
                ground, 28.dp, hairline(if (dark) 0.08f else 0.05f), shade.copy(alpha = if (dark) 0.5f else 0.14f), scheme.surfaceContainerHigh.copy(alpha = 0.97f),
            )
        }
        Preset.Ink -> when (surface) {
            Surface.Floating -> GlassSpec(
                if (dark) listOf(scheme.background.copy(alpha = 0.58f), Color.Black.copy(alpha = 0.10f)) else listOf(Color.White.copy(alpha = 0.72f)),
                ground, 20.dp, hairline(if (dark) 0.13f else 0.10f), null, scheme.background.copy(alpha = 0.96f),
            )
            Surface.Header -> GlassSpec(
                listOf(scheme.background.copy(alpha = if (dark) 0.80f else 0.84f)),
                ground, 18.dp, null, null, scheme.background.copy(alpha = 0.97f),
            )
            Surface.Overlay -> GlassSpec(
                listOf(scheme.surface.copy(alpha = if (dark) 0.84f else 0.88f)),
                ground, 20.dp, hairline(if (dark) 0.12f else 0.09f), Color.Black.copy(alpha = if (dark) 0.5f else 0.12f), scheme.surface.copy(alpha = 0.98f),
            )
        }
    }
}

/**
 * Real backdrop blur of whatever the nearest `hazeSource` draws behind it (RenderEffect on API 31+); older phones get
 * the tint alone. [style] defaults to the theme's family; a home bar passes the home style, a chat bar the chat's.
 */
@Composable
fun Modifier.glass(shape: Shape, elevated: Boolean = true, surface: Surface = Surface.Floating, style: Preset? = null): Modifier {
    val tokens = LocalOpenBot.current
    val budget = LocalGlassBudget.current
    val haze = LocalHaze.current.takeUnless { budget.lowTier }
    val live = LocalLiveBackdrop.current
    val scheme = MaterialTheme.colorScheme
    val family = style ?: tokens.theme.family
    val spec = remember(family, surface, scheme, tokens.dark, tokens.black) { glassSpec(family, surface, scheme, tokens.dark, tokens.black) }
    val hazeStyle = remember(spec) {
        HazeStyle(backgroundColor = spec.ground.copy(alpha = 1f), tints = spec.tints.map(::HazeTint), blurRadius = spec.blur, noiseFactor = 0f, fallbackTint = HazeTint(spec.fallback))
    }
    val shadowed = if (elevated && spec.shadow != null) this.shadow(18.dp, shape, ambientColor = spec.shadow, spotColor = spec.shadow) else this
    val clipped = shadowed.clip(shape)
    val blurred = if (haze != null) clipped.hazeEffect(
        state = haze,
        style = hazeStyle,
        block = when {
            live -> FullResolution
            budget.scrolling -> if (spec.softEdge) ScrollingSoftEdge else Scrolling
            spec.softEdge -> SoftEdge
            else -> LowResolution
        },
    ) else clipped.background(spec.fallback)
    return if (spec.edge != null) blurred.border(1.dp, spec.edge, shape) else blurred
}
