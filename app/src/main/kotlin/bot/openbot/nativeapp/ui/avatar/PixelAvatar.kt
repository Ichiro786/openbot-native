package bot.openbot.nativeapp.ui.avatar

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import bot.openbot.nativeapp.ui.theme.LocalCustom
import bot.openbot.nativeapp.data.Option
import android.content.res.Resources
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.mix
import kotlinx.coroutines.delay

/** Workspace activity drives both the plush expression and its motion. */
enum class Mood {
    /** At rest: an occasional blink and a slow breath. */
    Idle,
    /** The person is typing to it or talking on a call: perks up, eyes lifted. */
    Listening,
    /** Turn started, no words yet: glances aside, with three thought dots pulsing. */
    Thinking,
    /** Using tools: an active bob with a spark. */
    Working,
    /** Needs you: a gentle nudge every couple of seconds and an alert glint. */
    Waiting,
    /** Just finished: one celebratory bounce, then back to idle. */
    Happy,
    /** Stopped answering or blocked: a head shake and sad eyes. */
    Error,
    /** Its Cloud or machine is asleep, or its computer is parked: eyes closed, dimmed, a slow breath. */
    Sleeping,
}

object Avatars {
    @Volatile internal var proceduralIcons = false

    val bodies: List<String> get() = AvatarData.names.keys.toList()
    fun name(body: String) = AvatarData.names[body] ?: body

    /** shared/body-migration.ts openbotBody: older and costume bodies become today's. */
    fun body(value: String?): String = when {
        value == null -> AvatarData.DEFAULT_BODY
        AvatarData.names.containsKey(value) -> value
        else -> AvatarData.legacy[value] ?: AvatarData.DEFAULT_BODY
    }

    internal suspend fun icon(resources: Resources, body: String?, color: String?) =
        withContext(furWorker) { renderBitmap(resources, body, color) }

    /** Notification and direct-share icons use the same still as the Compose slots. */
    fun renderBitmap(resources: Resources, body: String?, color: String?, sizePx: Int = 128): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val tint = BotColors.of(color)
        val art = Bloub.load(resources, body, tint)
        val side = sizePx * BloubTileFill
        val fur = art.render(art.key(side.toInt(), proceduralIcons))
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), Size(sizePx.toFloat(), sizePx.toFloat())) {
            drawCircle(mix(tint, Color(0xFF0B0B0C), 0.28f))
            translate((sizePx - side) / 2, (sizePx - side) / 2) {
                art.draw(drawContext.canvas.nativeCanvas, side, fur, Pose(), Color.White, 1f, side / resources.displayMetrics.density)
            }
        }
        return bitmap
    }
}

private data class Frame(val state: BloubState, val time: Float, val pose: Pose,
    val previous: BloubState = state, val previousTime: Float = time, val blend: Float = 1f)

// Waits before the next display frame: at most 8 fps for list faces, about 30 for hero and chat faces.
private const val ListWait = 125L
private const val HeroWait = 30L

internal val furWorker = Dispatchers.IO.limitedParallelism(1)

/** Read the clock only in the draw pass. Disposed lazy items cancel their effects. */
@Composable
fun PixelSprite(
    body: String?, color: Color, modifier: Modifier = Modifier, mood: Mood = Mood.Idle,
    eyes: Color = Color.White, state: BloubState? = null, smooth: Boolean = false,
    identity: String? = body, static: Boolean = false, followTouch: Boolean = false,
) {
    val prefs = LocalCustom.current
    val still = static || !prefs.animate(Option.Faces, LocalOpenBot.current.reducedMotion)
    val resources = LocalResources.current
    val tint = if (body?.startsWith("bloub:") == true) color else prefs.rgb()?.let { Color(it or 0xff000000.toInt()) } ?: color
    val art = remember(resources, body, tint) { Bloub.load(resources, body, tint) }
    var pixels by remember { mutableIntStateOf(0) }
    var visible by remember { mutableStateOf(false) }
    val procedural = LocalOpenBot.current.proceduralFur
    val scale = LocalDensity.current.density
    val key = remember(art, pixels, procedural, scale) { art.key(pixels, procedural, scale) }
    val bitmap = remember(key) { mutableStateOf(art.cachedBody(key)) }
    val reveal = remember(key) { Animatable(if (bitmap.value == null) 0f else 1f) }
    LaunchedEffect(key, visible, still) {
        if (!visible || key == null) return@LaunchedEffect
        if (bitmap.value == null) bitmap.value = withContext(furWorker) { art.loadBody(key) }
        if (still) reveal.snapTo(1f)
        else if (reveal.value < 1f) reveal.animateTo(1f, tween(120))
        // Prioritize visible renders over PNG compression. Skip transient colour wheel values.
        delay(250)
        withContext(furWorker) { art.persist(key) }
    }

    val idle = if (mood == Mood.Idle && prefs.moods.isNotEmpty()) Mood.valueOf(prefs.moods.first()) else mood
    val target = state ?: idle.state
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val phase = remember(identity, body) { kotlin.random.Random(identity.hashCode() xor (31 * body.hashCode())).nextFloat() * 600f }
    var gaze by remember(still, followTouch) { mutableStateOf(Offset.Zero) }
    var touching by remember(still, followTouch) { mutableStateOf(false) }
    var pokes by remember { mutableIntStateOf(0) }
    val track = if (still || !followTouch) modifier else modifier.pointerInput(Unit) {
        // Observe without consuming scroll, tap or back gestures.
        awaitPointerEventScope {
            while (true) {
                val touch = awaitPointerEvent().changes.firstOrNull { it.pressed }
                if (touch != null && !touching) pokes++
                touching = touch != null
                gaze = if (touch == null) Offset.Zero else Offset(
                    (2 * touch.position.x / size.width - 1).coerceIn(-1f, 1f),
                    (2 * touch.position.y / size.height - 1).coerceIn(-1f, 1f),
                )
            }
        }
    }
    val start = remember(identity, still) { target.sample(phase) }
    val frame = remember(identity, still) { mutableStateOf(Frame(target, 0f, start)) }
    val motion = remember(identity, still) { PlushMotion(start) }
    LaunchedEffect(target, visible, lifecycle, still, smooth, phase) {
        if (still || !visible) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var from = frame.value
            var current = if (state == null && target == BloubState.Idle &&
                (from.state == BloubState.Thinking || from.state == BloubState.Working)) BloubState.Happy else target
            var elapsed = 0f
            var poked = pokes
            var last = 0L
            while (true) {
                // Real frame times keep the springs even when a frame is late. A pause never becomes a jump.
                val now = withInfiniteAnimationFrameNanos { it }
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, .25f)
                last = now
                elapsed += dt
                if (current == BloubState.Happy && current != target && elapsed >= 1.6f) {
                    from = frame.value
                    current = target
                    elapsed = 0f
                }
                val time = elapsed + if (current == BloubState.Idle || current == BloubState.Sleep) phase else 0f
                if (poked != pokes) motion.poke()
                poked = pokes
                val goal = current.sample(time)
                val pose = motion.step(if (!touching) goal else goal.copy(eyeDx = gaze.x, eyeDy = gaze.y, squash = goal.squash * .95f), dt)
                val fraction = (elapsed / .32f).coerceAtMost(1f)
                frame.value = Frame(current, time, pose, from.state, from.time, fraction * fraction * (3 - 2 * fraction))
                delay(if (smooth) HeroWait else ListWait)
            }
        }
    }
    val rest = remember(target) { Frame(target, 0f, target.sample(0f)) }
    androidx.compose.foundation.Canvas(track.onGloballyPositioned {
        pixels = minOf(it.size.width, it.size.height)
        visible = !it.boundsInWindow().isEmpty
    }) {
        val side = size.minDimension
        if (side <= 0f) return@Canvas
        val f = if (still) rest else frame.value
        translate((size.width - side) / 2, (size.height - side) / 2) {
            // The first draw can precede recomposition after onGloballyPositioned.
            val first = key == null && side >= 1f
            val image = if (first) art.cachedBody(art.key(side.toInt(), procedural, density)) else bitmap.value
            art.draw(drawContext.canvas.nativeCanvas, side, image, f.pose, eyes, prefs.size / 100f,
                side / density, if (first || still) 1f else reveal.value)
            if (f.blend < 1 && f.previous != f.state) effects(f.previous, f.previousTime, side, 1 - f.blend)
            effects(f.state, f.time, side, if (f.previous == f.state) 1f else f.blend)
        }
    }
}

/** A bot's face on its own tinted squircle, as the concepts draw it in lists and tiles. */
@Composable
fun BotAvatar(name: String, body: String?, color: String?, size: Dp, modifier: Modifier = Modifier, mood: Mood = Mood.Idle, static: Boolean = false, identity: String = name) {
    val tint = BotColors.of(color)
    val theme = LocalOpenBot.current
    val ground = if (theme.dark) mix(tint, Color(0xFF0B0B0C), 0.26f) else mix(tint, Color.White, 0.18f)
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.34f))
            .background(ground)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        PixelSprite(body, tint, Modifier.size(size * BloubTileFill), mood, smooth = size >= 80.dp, identity = identity, static = static, followTouch = size >= 80.dp)
    }
}
