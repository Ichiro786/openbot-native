package bot.openbot.nativeapp.ui.avatar

import androidx.compose.ui.draw.scale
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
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

/** Workspace activity drives both the plush expression and the existing motion clock. */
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

    internal val face: PlushFace get() = when (this) {
        Idle, Sleeping -> PlushFace.Idle
        Thinking -> PlushFace.Wink
        Listening, Working, Waiting, Error -> PlushFace.Wide
        Happy -> PlushFace.Happy
    }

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

    /** shared/body-migration.ts openbotBody: older and costume bodies become today's. */
    fun body(value: String?): String = when {
        value == null -> AvatarData.DEFAULT_BODY
        AvatarData.names.containsKey(value) -> value
        else -> AvatarData.legacy[value] ?: AvatarData.DEFAULT_BODY
    }

    internal fun still(body: String, mood: Mood): Still {
        val set = when (mood.sprite) { Mood.Working -> AvatarData.working; Mood.Waiting -> AvatarData.waiting; Mood.Sleeping -> AvatarData.sleeping; else -> AvatarData.idle }
        return set[body(body)] ?: AvatarData.idle.getValue(AvatarData.DEFAULT_BODY)
    }

    /** Notification and direct-share icons use the same still as the Compose slots. */
    fun renderBitmap(resources: Resources, body: String?, color: String?, sizePx: Int = 128): Bitmap {
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val tint = BotColors.of(color)
        val art = plushArt(resources)
        val filter = plushFilter(body, tint)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap.asImageBitmap()), Size(sizePx.toFloat(), sizePx.toFloat())) {
            drawCircle(mix(tint, Color(0xFF0B0B0C), 0.28f))
            drawPlush(art, PlushFace.Idle, filter, side = sizePx * .66f, bloub = Bloub.load(resources, body, tint))
        }
        return bitmap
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

/** Keep the inherited frame clock and body grid so every slot moves by the same distances. */
@Composable
fun PixelSprite(body: String?, color: Color, modifier: Modifier = Modifier, mood: Mood = Mood.Idle, eyes: Color = Color.White) {
    val still = !LocalCustom.current.animate(Option.Faces, LocalOpenBot.current.reducedMotion)
    var previous by remember { mutableStateOf(mood) }
    var celebrating by remember { mutableStateOf(false) }
    if (mood != previous) {
        celebrating = mood == Mood.Idle && (previous == Mood.Working || previous == Mood.Thinking)
        previous = mood
    }
    val prefs = LocalCustom.current
    val shown = when {
        celebrating -> Mood.Happy
        mood == Mood.Idle && prefs.moods.isNotEmpty() -> Mood.valueOf(prefs.moods.first())
        else -> mood
    }
    val grid = remember(body, shown.sprite) { Avatars.still(body ?: AvatarData.DEFAULT_BODY, shown).grid }
    val frame = spriteClock(shown, still)
    if (shown == Mood.Happy) LaunchedEffect(Unit) { delay(FrameMs * (HappyFrames + 1)); celebrating = false }
    val tint = if (body?.startsWith("bloub:") == true) color else remember(prefs, color) { prefs.rgb()?.let { Color(it or 0xff000000.toInt()) } ?: color }
    val bloub = body?.startsWith("bloub:") == true
    val scaled = if (bloub || prefs.size == 100) modifier else modifier.scale(prefs.size / 100f)
    PlushMascot(shown.face, scaled, body, tint, grid, eyes, prefs.size / 100f) {
        pose(shown, if (still) 0 else frame.intValue, grid)
    }
}

/** One frame of a mood, in sprite pixels: offsets, tilt in degrees, squash (height factor), eye openness, a 1-pixel mark. */
internal class Pose(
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

internal val Rest = Pose()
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
        Pose(squash = breath, eyeOpen = .1f, alpha = 0.62f, mark = if (frame in 4..11) Offset(grid - 2f, 1f + (11 - frame) / 4f) to Color.White else null, markAlpha = 0.5f)
    }
}

/** A bot's face on its own tinted squircle, as the concepts draw it in lists and tiles. */
@Composable
fun BotAvatar(name: String, body: String?, color: String?, size: Dp, modifier: Modifier = Modifier, mood: Mood = Mood.Idle) {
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
        PixelSprite(body, tint, Modifier.size(size * if (body?.startsWith("bloub:") == true) BloubTileFill else .66f), mood)
    }
}
