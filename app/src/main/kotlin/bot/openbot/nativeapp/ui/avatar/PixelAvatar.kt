package bot.openbot.nativeapp.ui.avatar

import android.graphics.Bitmap
import android.graphics.Canvas as AndroidCanvas
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.LocalDusk
import bot.openbot.nativeapp.ui.theme.mix

/**
 * What a bot is doing, as its pixel mascot shows it. Four sprite sets exist for every body (idle, working, waiting,
 * sleeping); the other states reuse one of them with their own motion ([PixelSprite]).
 */
enum class Mood {
    /** At rest: an occasional blink and a slow breath. */
    Idle,
    /** The person is typing to it or talking on a call: perks up, eyes lifted. */
    Listening,
    /** Turn started, no words yet: glances aside, with a thought dot pulsing. */
    Thinking,
    /** Using tools: an active bob with a spark. */
    Working,
    /** Needs you: a gentle nudge every couple of seconds and an alert glint. */
    Waiting,
    /** Just finished: one celebratory bounce, then back to idle. */
    Happy,
    /** Stopped answering or blocked: a brief tilt and an amber-red glint. */
    Error,
    /** Its Cloud or machine is asleep, or its computer is parked: eyes closed, dimmed, a slow breath. */
    Sleeping;

    /** The sprite set this state draws. */
    internal val sprite: Mood get() = when (this) {
        Working -> Working
        Waiting -> Waiting
        Sleeping -> Sleeping
        else -> Idle
    }
}

object Avatars {
    val bodies: List<String> get() = AvatarData.names.keys.toList()
    fun name(body: String) = AvatarData.names[body] ?: body

    /** shared/body-migration.ts duskBody: older and costume bodies become today's. */
    fun body(value: String?): String = when {
        value == null -> AvatarData.DEFAULT_BODY
        AvatarData.names.containsKey(value) -> value
        else -> AvatarData.legacy[value] ?: AvatarData.DEFAULT_BODY
    }

    internal fun still(body: String, mood: Mood): Still {
        val set = when (mood.sprite) { Mood.Working -> AvatarData.working; Mood.Waiting -> AvatarData.waiting; Mood.Sleeping -> AvatarData.sleeping; else -> AvatarData.idle }
        return set[body(body)] ?: AvatarData.idle.getValue(AvatarData.DEFAULT_BODY)
    }

    /** Renders a bot's pixel mascot onto a circular bitmap suitable for Android notification large icons. */
    fun renderBitmap(body: String?, color: String?, sizePx: Int = 128): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = AndroidCanvas(bitmap)
        val tint = BotColors.of(color)
        val ground = mix(tint, Color(0xFF0B0B0C), 0.28f)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        paint.color = ground.toArgb()
        canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, paint)
        val still = still(body ?: AvatarData.DEFAULT_BODY, Mood.Idle)
        val spriteSize = sizePx * 0.66f
        val unit = spriteSize / still.grid
        val offset = (sizePx - spriteSize) / 2f
        canvas.save()
        canvas.translate(offset, offset)
        canvas.scale(unit, unit)
        paint.color = tint.toArgb()
        canvas.drawPath(PathParser().parsePathString(still.body).toPath().asAndroidPath(), paint)
        paint.color = android.graphics.Color.WHITE
        canvas.drawPath(PathParser().parsePathString(still.eyes).toPath().asAndroidPath(), paint)
        canvas.restore()
        return bitmap
    }
}

private class Parsed(val grid: Int, val body: Path, val eyes: Path, val eyeCenter: Offset)

private object SpritePathCache {
    private val cache = java.util.concurrent.ConcurrentHashMap<Pair<String, Mood>, Parsed>()
    fun get(body: String?, mood: Mood): Parsed {
        val key = (body ?: AvatarData.DEFAULT_BODY) to mood.sprite
        return cache.getOrPut(key) {
            val still = Avatars.still(key.first, key.second)
            val eyes = PathParser().parsePathString(still.eyes).toPath()
            Parsed(still.grid, PathParser().parsePathString(still.body).toPath(), eyes, eyes.getBounds().center)
        }
    }
}

/** Frames per second the mascots step at: pixel art reads best stepped, and it costs a fraction of 120 Hz. */
private const val SpriteFps = 12
private const val FrameMs = 1000L / SpriteFps

/** How long Happy plays before the mascot settles back to idle. */
private const val HappyFrames = SpriteFps * 2

/**
 * Steps a mascot's animation clock while it is on screen and the app is in front, at [SpriteFps]. States with
 * nothing to do between blinks sleep until the next blink, so a home full of idle bots wakes the CPU a few times a
 * second at most. Reduced motion stops the clock.
 */
@Composable
private fun spriteClock(mood: Mood, still: Boolean): androidx.compose.runtime.IntState {
    val frame = remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(mood, still, lifecycle) {
        frame.intValue = 0
        if (still) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val random = kotlin.random.Random(mood.ordinal * 31 + System.identityHashCode(frame))
            when (mood) {
                Mood.Idle, Mood.Sleeping -> while (true) {
                    // Idle: hold, then a two-frame blink. Sleeping: a slow breath in eight steps.
                    if (mood == Mood.Idle) {
                        frame.intValue = 0
                        delay(2_600L + random.nextLong(3_200L))
                        frame.intValue = 1; delay(FrameMs * 2)
                        frame.intValue = 2; delay(FrameMs)
                    } else {
                        frame.intValue = (frame.intValue + 1) % 16
                        delay(FrameMs * 3)
                    }
                }
                Mood.Happy -> for (i in 1..HappyFrames) { frame.intValue = i; delay(FrameMs) }
                else -> while (true) { frame.intValue += 1; delay(FrameMs) }
            }
        }
    }
    return frame
}

/**
 * A bot's pixel mascot, animated for [mood] across every body. Motion is applied as whole-pixel transforms of the
 * body and eye paths in the draw phase only: a new frame redraws this canvas and recomposes nothing.
 * Moving from Working or Thinking to Idle plays Happy once.
 */
@Composable
fun PixelSprite(body: String?, color: Color, modifier: Modifier = Modifier, mood: Mood = Mood.Idle, eyes: Color = Color.White) {
    val still = LocalDusk.current.reducedMotion
    var previous by remember { mutableStateOf(mood) }
    var celebrating by remember { mutableStateOf(false) }
    if (mood != previous) {
        celebrating = mood == Mood.Idle && (previous == Mood.Working || previous == Mood.Thinking)
        previous = mood
    }
    val shown = if (celebrating) Mood.Happy else mood
    val parsed = remember(body, shown.sprite) { SpritePathCache.get(body, shown) }
    val frame = spriteClock(shown, still)
    if (shown == Mood.Happy) LaunchedEffect(Unit) { delay(FrameMs * (HappyFrames + 1)); celebrating = false }
    Canvas(modifier) {
        val unit = size.minDimension / parsed.grid
        val offset = (size.width - unit * parsed.grid) / 2
        val pose = pose(shown, if (still) 0 else frame.intValue, parsed.grid)
        translate(offset, (size.height - unit * parsed.grid) / 2) {
            scale(unit, unit, pivot = Offset.Zero) {
                val center = Offset(parsed.grid / 2f, parsed.grid.toFloat())
                withTransform({
                    translate(pose.dx, pose.dy)
                    rotate(pose.tilt, center)
                    scale(1f / pose.squash, pose.squash, center)
                }) {
                    drawPath(parsed.body, color, alpha = pose.alpha)
                    withTransform({
                        translate(pose.eyeDx, pose.eyeDy)
                        scale(1f, pose.eyeOpen, parsed.eyeCenter)
                    }) { drawPath(parsed.eyes, pose.eyeTint ?: eyes, alpha = pose.alpha) }
                    pose.mark?.let { (at, tint) -> drawRect(tint, at, androidx.compose.ui.geometry.Size(1f, 1f), alpha = pose.markAlpha) }
                }
            }
        }
    }
}

/** One frame of a mood, in sprite pixels: offsets, tilt in degrees, squash (height factor), eye openness, a 1-pixel mark. */
private class Pose(
    val dx: Float = 0f,
    val dy: Float = 0f,
    val tilt: Float = 0f,
    val squash: Float = 1f,
    val eyeDx: Float = 0f,
    val eyeDy: Float = 0f,
    val eyeOpen: Float = 1f,
    val eyeTint: Color? = null,
    val alpha: Float = 1f,
    val mark: Pair<Offset, Color>? = null,
    val markAlpha: Float = 1f,
)

private val Rest = Pose()
private val Spark = Color(0xFFFFE08A)
private val Glint = Color(0xFFFFB347)
private val Alarm = Color(0xFFFF6B5A)

private fun pose(mood: Mood, frame: Int, grid: Int): Pose = when (mood) {
    Mood.Idle -> when (frame) { 1 -> Pose(eyeOpen = 0.15f); 2 -> Pose(eyeOpen = 0.6f); else -> Rest }
    Mood.Listening -> {
        // Perked up: lifted a pixel with eyes raised, a small sway every two seconds.
        val sway = if (frame % 24 in 0..2) 0.5f else 0f
        Pose(dy = -0.5f, eyeDy = -0.5f, dx = sway, squash = 1.03f)
    }
    Mood.Thinking -> {
        // Eyes glance left, hold, glance right; a thought dot above the head pulses.
        val glance = when (frame % 36) { in 4..14 -> -1f; in 22..32 -> 1f; else -> 0f }
        val pulse = 0.35f + 0.65f * (1f - kotlin.math.abs((frame % 12) - 6) / 6f)
        Pose(eyeDx = glance, mark = Offset(grid * 0.78f, 0.5f) to Spark, markAlpha = pulse)
    }
    Mood.Working -> {
        // A one-pixel bob on a four-frame loop, and a spark that flickers at the top right.
        val bob = when (frame % 6) { 1, 2 -> -1f; else -> 0f }
        val sparkOn = frame % 4 < 2
        Pose(dy = bob, squash = if (frame % 6 == 3) 0.97f else 1f, mark = Offset(grid - 2f, 1f) to Spark, markAlpha = if (sparkOn) 1f else 0.25f)
    }
    Mood.Waiting -> {
        // Every two seconds: a quick left-right nudge with an amber glint.
        val beat = frame % 24
        val tilt = when (beat) { 1 -> -6f; 2 -> 6f; 3 -> -3f; else -> 0f }
        Pose(tilt = tilt, mark = Offset(grid - 2f, 1f) to Glint, markAlpha = if (beat < 8) 1f else 0.3f)
    }
    Mood.Happy -> {
        // Squash, leap two pixels, land, a smaller hop; eyes squint with joy.
        val (dy, squash) = when (frame) {
            1 -> 0f to 0.88f; 2 -> -1.5f to 1.06f; 3 -> -2f to 1.04f; 4 -> -1.5f to 1.02f; 5 -> 0f to 0.92f
            6 -> -0.8f to 1.02f; 7 -> 0f to 0.97f; else -> 0f to 1f
        }
        Pose(dy = dy, squash = squash, eyeOpen = if (frame in 1..12) 0.45f else 1f, mark = if (frame in 2..10) Offset(grid - 2f, 0.5f) to Spark else null)
    }
    Mood.Error -> {
        // Tilts once, then holds a slight tilt; eyes glint amber-red.
        val tilt = when (frame) { 0 -> 0f; 1 -> 5f; 2 -> 9f; 3 -> 7f; else -> 6f }
        Pose(tilt = tilt, eyeTint = if (frame % 20 < 10) Alarm else Glint)
    }
    Mood.Sleeping -> {
        val breath = 1f + 0.03f * kotlin.math.sin(frame / 16f * 2f * Math.PI.toFloat())
        Pose(squash = breath, alpha = 0.62f, mark = if (frame in 4..11) Offset(grid - 2f, 1f + (11 - frame) / 4f) to Color.White else null, markAlpha = 0.5f)
    }
}

/** A bot's face on its own tinted squircle, as the concepts draw it in lists and tiles. */
@Composable
fun BotAvatar(name: String, body: String?, color: String?, size: Dp, modifier: Modifier = Modifier, mood: Mood = Mood.Idle) {
    val tint = BotColors.of(color)
    val dusk = LocalDusk.current
    val ground = if (dusk.dark) mix(tint, Color(0xFF0B0B0C), 0.26f) else mix(tint, Color.White, 0.18f)
    Box(
        modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.34f))
            .background(ground)
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        PixelSprite(body, tint, Modifier.size(size * 0.66f), mood)
    }
}
