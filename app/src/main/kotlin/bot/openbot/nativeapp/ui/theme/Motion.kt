package bot.openbot.nativeapp.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize

/**
 * The app's one motion system, after Material 3 Expressive's motion scheme: **spatial** springs move and resize things
 * (position, size, scale, corner) and may overshoot a little; **effects** springs change colour and opacity and never
 * overshoot. Each comes fast (small things: chips, toggles, icons), default (rows, banners, menus) and slow (screens,
 * sheets).
 *
 * Material 3 1.4 keeps `MotionScheme.expressive()` internal, so the values are the published tokens, here. Every spec is
 * also a snap when the person turned on Reduced motion: read them through [motion] in composition, or pass `still`.
 */
object Motion {
    // md.sys.motion.spring.{fast,default,slow}.spatial
    const val SpatialFastDamping = 0.6f
    const val SpatialFastStiffness = 800f
    const val SpatialDamping = 0.8f
    const val SpatialStiffness = 380f
    const val SpatialSlowDamping = 0.8f
    const val SpatialSlowStiffness = 200f

    // md.sys.motion.spring.{fast,default,slow}.effects
    const val EffectsFastStiffness = 3800f
    const val EffectsStiffness = 1600f
    const val EffectsSlowStiffness = 800f

    /** A row lifted for dragging, a pressed tile, a held message. */
    const val LiftScale = 1.03f

    /** What the screen behind a frosted hold menu shrinks to. */
    const val BackdropScale = 0.97f

    /** Between one item and the next in a staggered entry (menu actions, reaction pills). */
    const val StaggerMs = 28

    /** Shared axis: how far a screen travels as it comes and goes. */
    const val AxisShiftFraction = 0.12f

    fun <T> spatialFast(still: Boolean, threshold: T? = null): FiniteAnimationSpec<T> =
        if (still) snap() else spring(SpatialFastDamping, SpatialFastStiffness, threshold)

    fun <T> spatial(still: Boolean, threshold: T? = null): FiniteAnimationSpec<T> =
        if (still) snap() else spring(SpatialDamping, SpatialStiffness, threshold)

    fun <T> spatialSlow(still: Boolean, threshold: T? = null): FiniteAnimationSpec<T> =
        if (still) snap() else spring(SpatialSlowDamping, SpatialSlowStiffness, threshold)

    fun <T> effectsFast(still: Boolean): FiniteAnimationSpec<T> = if (still) snap() else spring(1f, EffectsFastStiffness)

    fun <T> effects(still: Boolean): FiniteAnimationSpec<T> = if (still) snap() else spring(1f, EffectsStiffness)

    fun <T> effectsSlow(still: Boolean): FiniteAnimationSpec<T> = if (still) snap() else spring(1f, EffectsSlowStiffness)

    /** Spatial springs for the common thresholds, so a list item or a size change settles on a whole pixel. */
    fun offset(still: Boolean): FiniteAnimationSpec<IntOffset> = spatial(still, IntOffset(1, 1))
    fun offsetSlow(still: Boolean): FiniteAnimationSpec<IntOffset> = spatialSlow(still, IntOffset(1, 1))
    fun size(still: Boolean): FiniteAnimationSpec<IntSize> = spatial(still, IntSize(1, 1))
    fun sizeFast(still: Boolean): FiniteAnimationSpec<IntSize> = spatialFast(still, IntSize(1, 1))
    fun dp(still: Boolean): FiniteAnimationSpec<Dp> = spatial(still, Dp(0.5f))

    /** A fade that waits for the outgoing content to clear first, so two screens are never seen through each other. */
    fun <T> fadeThroughIn(still: Boolean): FiniteAnimationSpec<T> = if (still) snap() else tween(210, delayMillis = 90)
    fun <T> fadeThroughOut(still: Boolean): FiniteAnimationSpec<T> = if (still) snap() else tween(90)

    /** True for a spring that may overshoot: used by tests to keep effects specs from bouncing. */
    fun overshoots(spec: FiniteAnimationSpec<*>): Boolean = spec is SpringSpec<*> && spec.dampingRatio < 1f
}

/** The Motion specs as the person's Reduced motion setting wants them, read in composition. */
class MotionSpecs(val still: Boolean) {
    fun <T> spatialFast(threshold: T? = null) = Motion.spatialFast(still, threshold)
    fun <T> spatial(threshold: T? = null) = Motion.spatial(still, threshold)
    fun <T> spatialSlow(threshold: T? = null) = Motion.spatialSlow(still, threshold)
    fun <T> effectsFast() = Motion.effectsFast<T>(still)
    fun <T> effects() = Motion.effects<T>(still)
    fun <T> effectsSlow() = Motion.effectsSlow<T>(still)
    val offset get() = Motion.offset(still)
    val size get() = Motion.size(still)
    val sizeFast get() = Motion.sizeFast(still)
    val dp get() = Motion.dp(still)
}

private val Moving = MotionSpecs(false)
private val Still = MotionSpecs(true)

/** The motion specs for this screen: snaps everywhere when Reduced motion is on. */
val motion: MotionSpecs
    @Composable @ReadOnlyComposable get() = if (LocalOpenBot.current.reducedMotion) Still else Moving

/** Share the active menu's animation with the layer behind it without copying every frame. */
@androidx.compose.runtime.Stable
class Backdrop {
    private var progress by mutableStateOf<State<Float>?>(null)
    val depth get() = progress?.value ?: 0f

    @Composable
    fun Follow(animation: State<Float>) {
        DisposableEffect(this, animation) {
            progress = animation
            onDispose { if (progress === animation) progress = null }
        }
    }
}

val LocalBackdrop = androidx.compose.runtime.staticCompositionLocalOf { Backdrop() }

/**
 * Scales this content back toward [Motion.BackdropScale] as a hold menu opens over it. Put it after the content's
 * `hazeSource`, so the frosted copy the menu blurs is the receded one and lines up with it.
 */
fun androidx.compose.ui.Modifier.recede(backdrop: Backdrop): androidx.compose.ui.Modifier = this.then(
    androidx.compose.ui.Modifier.graphicsLayer {
        val d = backdrop.depth.coerceIn(0f, 1f)
        if (d > 0f) {
            val s = 1f - (1f - Motion.BackdropScale) * d
            scaleX = s
            scaleY = s
        }
    },
)
