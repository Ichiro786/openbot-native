package bot.openbot.nativeapp.ui.common

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.SharedTransitionScope.ResizeMode.Companion.ScaleToBounds
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigation.NavBackStackEntry
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.Motion

/** The shared-element scope the whole navigation graph runs in, so a home row can grow into its chat. Null in previews and tests. */
@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedScope = compositionLocalOf<SharedTransitionScope?> { null }

/** The screen's own enter/exit animation, which shared elements on it follow. Null outside the navigation graph. */
val LocalScreenScope = compositionLocalOf<AnimatedVisibilityScope?> { null }


/**
 * Marks a home row or a chat screen as one container in the Home → Chat transform. The chat is laid out at full size and
 * scaled into the row's bounds, so the transcript never re-measures per frame. Does nothing with Reduced motion on, or
 * outside the navigation graph.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.chatBounds(key: String, screen: Boolean = false): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val scope = LocalScreenScope.current ?: return this
    if (LocalOpenBot.current.reducedMotion) return this
    return with(shared) {
        this@chatBounds.sharedBounds(
            rememberSharedContentState(key),
            animatedVisibilityScope = scope,
            enter = fadeIn(Motion.effects(false)),
            exit = fadeOut(Motion.effectsFast(false)),
            boundsTransform = { _: Rect, _: Rect -> spring(Motion.SpatialDamping, Motion.SpatialStiffness * 0.9f, Rect.VisibilityThreshold) },
            resizeMode = ScaleToBounds(if (screen) ContentScale.FillWidth else ContentScale.Crop, Alignment.TopCenter),
            clipInOverlayDuringTransition = OverlayClip(RoundedCornerShape(if (screen) 0.dp else 24.dp)),
        )
    }
}

/**
 * Forward navigation: a shared axis. The new screen slides in a short way on a spatial spring while the old one slides
 * the other way; their fades are sequenced (out first, then in), so two screens are never seen through each other. Into a
 * chat from Home, the row's container transform does the moving and the screens only fade. Reduced motion cuts.
 */
object ScreenMotion {
    private fun shift(full: Int) = (full * Motion.AxisShiftFraction).toInt()
    private fun axis(still: Boolean) = if (still) spring(stiffness = Spring.StiffnessHigh, visibilityThreshold = IntOffset(1, 1)) else Motion.offset(false)

    fun enter(still: Boolean): EnterTransition =
        if (still) EnterTransition.None else slideInHorizontally(axis(false)) { shift(it) } + fadeIn(Motion.fadeThroughIn(false))

    fun exit(still: Boolean): ExitTransition =
        if (still) ExitTransition.None else slideOutHorizontally(axis(false)) { -shift(it) } + fadeOut(Motion.fadeThroughOut(false))

    /** The row supplies the movement on the way into a chat. */
    fun chatEnter(still: Boolean): EnterTransition = if (still) EnterTransition.None else fadeIn(Motion.effects(false))
    fun chatExit(still: Boolean): ExitTransition = if (still) ExitTransition.None else
        fadeOut(Motion.effects(false)) + scaleOut(Motion.spatial(false), targetScale = .88f)
    fun homeExit(still: Boolean): ExitTransition = if (still) ExitTransition.None else fadeOut(Motion.effectsSlow(false)) + scaleOut(Motion.spatial(false), targetScale = 0.96f)

    fun isChat(route: String?) = route != null && (route.startsWith("chat/") || route.startsWith("room/"))
}

/** Whether this navigation moves between Home and a chat, where the container transform runs instead of the shared axis. */
fun AnimatedContentTransitionScope<NavBackStackEntry>.homeToChat(home: String): Boolean =
    initialState.destination.route == home && ScreenMotion.isChat(targetState.destination.route)

// NavHost seeks by play time and exposes no gesture flag here. Button pops share this
// linear clock so neither page can outrun the finger during a gesture or its settle.
@Composable
internal fun AnimatedVisibilityScope.backProgress(outgoing: Boolean): () -> Float {
    val end = if (outgoing) EnterExitState.PostExit else EnterExitState.Visible
    val progress = transition.animateFloat(
        transitionSpec = { tween(375, easing = LinearEasing) },
        label = "Back",
    ) { if (it == end) 1f else 0f }
    return { progress.value }
}

// Home can be newly composed on pop. Resolve the row target in draw, after both pages
// have been placed, but transform with a plain graphics layer: recording drawContent()
// into a layer recurses through the shared-element overlay (StackOverflow on close).
@Composable
internal fun Modifier.containerBackLayer(progress: () -> Float, anchors: RowAnchors, key: String?): Modifier {
    val target = remember(anchors, key) { BackMotion.Target<RowAnchors.Target>() }
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val density = androidx.compose.ui.platform.LocalDensity.current
    val edge = MaterialTheme.colorScheme.outlineVariant
    val background = MaterialTheme.colorScheme.background
    val corner = with(density) { 28.dp.toPx() }
    val rowHeight = with(density) { 72.dp.toPx() }

    fun frame(p: Float, size: Size): BackMotion.Pose {
        val (w, h) = size
        val destination = key?.let { anchors.target(it) ?: anchors.edge(it, w, h, rowHeight, background) }
        return target.pose(p, destination) {
            if (it == null) BackMotion.fallbackPose(p, w, h, corner)
            else BackMotion.containerPose(p, w, h, it.row.clamped(w, h), corner, rtl)
        }
    }

    return graphicsLayer {
        val p = progress().coerceIn(0f, 1f)
        if (size.isEmpty()) return@graphicsLayer
        val pose = frame(p, size)
        transformOrigin = TransformOrigin(0f, 0f)
        scaleX = pose.scale
        scaleY = pose.scale
        translationX = pose.x
        translationY = pose.y
        alpha = pose.alpha
        clip = p > 0f
        // Crop to the pose box (in unscaled page coordinates) with the morphing radius.
        shape = object : androidx.compose.ui.graphics.Shape {
            override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: androidx.compose.ui.unit.Density) =
                androidx.compose.ui.graphics.Outline.Rounded(
                    androidx.compose.ui.geometry.RoundRect(
                        left = 0f, top = 0f,
                        right = pose.width / pose.scale, bottom = pose.height / pose.scale,
                        cornerRadius = CornerRadius(pose.radius / pose.scale),
                    ),
                )
        }
    }.drawWithContent {
        drawContent()
        val p = progress().coerceIn(0f, 1f)
        if (p > 0f) {
            val pose = frame(p, size)
            if (pose.cover > 0f) drawRect(target.last?.color ?: background, alpha = pose.cover)
            drawRoundRect(edge, cornerRadius = CornerRadius(28.dp.toPx()), style = Stroke(2.dp.toPx()))
        }
    }
}

@Composable
internal fun Modifier.backLayer(progress: () -> Float): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val edge = MaterialTheme.colorScheme.outlineVariant
    return graphicsLayer {
        val p = progress().coerceIn(0f, 1f)
        transformOrigin = TransformOrigin(if (rtl) 1f else 0f, .5f)
        scaleX = BackMotion.scale(p)
        scaleY = scaleX
        translationX = size.width * BackMotion.shift(p) * (if (rtl) -1f else 1f)
        alpha = BackMotion.alpha(p)
        clip = p > 0f
        if (clip) shape = RoundedCornerShape(28.dp * BackMotion.corner(p))
    }.drawWithContent {
        drawContent()
        val p = progress()
        if (p > 0f) {
            val radius = 28.dp.toPx() * BackMotion.corner(p)
            // The layer clips the outside half of the stroke.
            drawRoundRect(edge, cornerRadius = CornerRadius(radius), style = Stroke(2.dp.toPx()))
        }
    }
}

/** How much of a page's floating bars shows while the page comes back from under another; 1 at rest. */
internal val ShownInFull: () -> Float = { 1f }
internal val LocalFloatingReveal = androidx.compose.runtime.compositionLocalOf { ShownInFull }

@Composable
internal fun Modifier.previousLayer(progress: () -> Float): Modifier {
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dark = LocalOpenBot.current.dark
    val background = MaterialTheme.colorScheme.background
    return drawWithContent {
        drawRect(background)
        drawContent()
        drawRect(Color.Black, alpha = BackMotion.scrim(progress().coerceIn(0f, 1f), dark))
    }.graphicsLayer {
        val p = progress().coerceIn(0f, 1f)
        scaleX = BackMotion.previousScale(p)
        scaleY = scaleX
        translationX = size.width * BackMotion.previousShift(p) * (if (rtl) -1f else 1f)
    }
}
