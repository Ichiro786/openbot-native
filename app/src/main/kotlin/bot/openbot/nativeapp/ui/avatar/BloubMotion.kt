package bot.openbot.nativeapp.ui.avatar

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.sqrt

enum class BloubState {
    Idle, Thinking, Wink, Wide, Notify, Alert, Exclaim, Sleep, Egg, Hexagon, Play,
    Orbit, Burst, Comet, Swirl, Failed, Working, Waiting, Happy, Listening
}

internal val Mood.state get() = when (this) {
    Mood.Idle -> BloubState.Idle
    Mood.Listening -> BloubState.Listening
    Mood.Thinking -> BloubState.Thinking
    Mood.Working -> BloubState.Working
    Mood.Waiting -> BloubState.Waiting
    Mood.Happy -> BloubState.Happy
    Mood.Error -> BloubState.Failed
    Mood.Sleeping -> BloubState.Sleep
}

internal fun eyeWidth(dp: Float) = when {
    dp <= 20 -> 1.34f
    dp <= 32 -> 1.22f
    dp <= 70 -> 1.15f
    else -> 1f
}

internal fun legacyShape(body: String?) = when (body) {
    "square" -> "carre"
    "wedge" -> "triangle"
    in bot.openbot.nativeapp.data.AgentAvatar.shapes -> body!!
    else -> when (Avatars.body(body)) {
        "boo", "wisp" -> "fantome"
        "goo", "egg", "cheep" -> "galet"
        "hop", "mochi" -> "capsule"
        "boxo" -> "hexagone"
        "tofu" -> "carre"
        "puff", "ribbit", "sprout" -> "nuage"
        "drip" -> "goutte"
        "starry" -> "losange"
        "hearty" -> "pentagone"
        "loaf", "kit", "hoot" -> "squircle"
        else -> "cercle"
    }
}

/** A target or displayed pose. Distances are sixteenths of the slot. */
internal data class Pose(
    val dx: Float = 0f, val dy: Float = 0f, val tilt: Float = 0f, val squash: Float = 1f,
    val eyeDx: Float = 0f, val eyeDy: Float = 0f, val eyeOpen: Float = 1f,
    val wide: Float = 1f, val wink: Float = 1f, val sad: Float = 0f, val alpha: Float = 1f,
    val inset: Float = 0f, val hex: Float = 0f, val play: Float = 0f,
    /** How far the loose rim of the coat trails the body. */
    val swayX: Float = 0f, val swayY: Float = 0f,
)

internal const val Tau = (2 * PI).toFloat()

/** Repeatable noise in 0..1. Time slots pick from it, so a pose depends only on its time. */
private fun noise(slot: Int, salt: Int): Float {
    var h = slot * 374761393 + salt * 668265263
    h = (h xor (h ushr 13)) * 1274126177
    return ((h xor (h ushr 16)) and 0xffffff) / 16777216f
}

private const val BlinkSlot = 4f

/** Blinks 1 to 7 seconds apart, some of them double. The lids stay shut long enough for the 8 fps list clock. */
internal fun eyelids(t: Float): Float {
    val slot = floor(t / BlinkSlot).toInt()
    val at = t - slot * BlinkSlot
    val first = .5f + 2.8f * noise(slot, 1)
    fun open(center: Float) = ((abs(at - center) - .065f) / .07f).coerceIn(.08f, 1f)
    return if (noise(slot, 2) < .22f) minOf(open(first), open(first + .34f)) else open(first)
}

/** The eyes hold a point, then dart to the next. Springs give each dart its overshoot and settle. */
private fun glance(t: Float): Pair<Float, Float> {
    val beat = floor(t / 1.7f).toInt()
    val slot = if (t - beat * 1.7f < .8f * noise(beat, 3)) beat - 1 else beat
    if (slot <= 0 || noise(slot, 4) < .35f) return 0f to 0f
    return (1.3f * noise(slot, 5) - .65f) to (.7f * noise(slot, 6) - .35f)
}

/** A slightly longer exhale than inhale. */
private fun breath(t: Float, seconds: Float, depth: Float): Float {
    val turn = t * Tau / seconds
    return 1f + depth * sin(turn + .3f * sin(turn))
}

private fun arc(t: Float, from: Float, to: Float): Float {
    val p = (t - from) / (to - from)
    return if (p in 0f..1f) 4 * p * (1 - p) else 0f
}

/**
 * Where each state wants the body to be. [PlushMotion] carries the body there. The moods a workspace shows keep the
 * resting size (inset 0), except for the short hop of Happy, which needs headroom.
 */
internal fun BloubState.sample(t: Float): Pose {
    val wave = sin(t * Tau)
    val shake = sin(t * Tau * 3) * (1 - t % 2.5f * 2).coerceAtLeast(0f)
    val lids = eyelids(t)
    return when (this) {
        BloubState.Idle -> glance(t).let { (x, y) ->
            Pose(squash = breath(t, 4f, .02f), dx = .1f * sin(t * .53f), tilt = .9f * sin(t * .39f),
                eyeDx = x, eyeDy = y, eyeOpen = lids, swayX = .16f * sin(t * .9f))
        }
        BloubState.Thinking -> {
            // Looks up to one side, considers, then tries the other.
            val side = if (floor(t / 1.8f).toInt() % 2 == 0) 1f else -1f
            Pose(squash = breath(t, 3f, .015f), tilt = 2.6f * side, eyeDx = .75f * side, eyeDy = -.5f, eyeOpen = lids)
        }
        BloubState.Listening -> Pose(squash = 1.03f, tilt = 2f * sin(t * 1.3f), eyeDy = -.45f, wide = 1.08f, eyeOpen = lids)
        BloubState.Working -> {
            val lift = .5f - .5f * cos(t * Tau * 1.1f)
            Pose(dy = -.55f * lift, squash = .985f + .04f * lift, tilt = 1.6f * sin(t * Tau * .55f),
                eyeDy = .12f, wide = 1.05f, eyeOpen = lids)
        }
        BloubState.Waiting -> {
            // Two leans, then patience.
            val at = t % 2.8f
            val lean = if (at < 1.2f) sin(at * Tau / .6f) * (1 - at / 1.2f) else 0f
            Pose(squash = breath(t, 4f, .015f), tilt = 7f * lean, eyeDy = -.2f, wide = 1.08f, eyeOpen = lids)
        }
        BloubState.Wink -> Pose(wink = .1f, tilt = -5f)
        BloubState.Wide -> Pose(wide = 1.18f)
        BloubState.Notify -> Pose(inset = .1f, squash = 1f + .025f * wave)
        BloubState.Alert, BloubState.Exclaim -> Pose(tilt = shake * 12, wide = 1.13f, inset = .14f)
        BloubState.Sleep -> Pose(squash = breath(t, 5.6f, .03f), tilt = 2.5f, eyeOpen = .1f, alpha = .62f)
        BloubState.Failed -> Pose(tilt = 4 + 3f * sin(t * Tau / 1.6f) * (1 - t % 4f / 1.6f).coerceAtLeast(0f),
            sad = 1f, eyeDy = .4f, eyeOpen = .72f * lids, squash = .97f)
        BloubState.Happy -> {
            // Gather, hop, a smaller hop, settle.
            val at = t % 2.4f
            val hop = 1.6f * arc(at, .16f, .56f) + .7f * arc(at, .56f, .86f)
            val squash = when {
                at < .16f -> .93f
                hop > .1f -> 1.05f
                at in .5f..1f -> .96f
                else -> 1f
            }
            Pose(dy = -hop, eyeOpen = .38f, inset = .1f, squash = squash)
        }
        BloubState.Egg -> Pose(squash = 1.16f + .03f * wave)
        BloubState.Hexagon -> Pose(hex = 1f, tilt = 4f * wave)
        BloubState.Play -> Pose(play = 1f, dx = .45f * wave)
        BloubState.Comet -> Pose(inset = .28f, dx = 1.8f, dy = .6f * wave, tilt = 8f)
        BloubState.Orbit, BloubState.Swirl, BloubState.Burst -> Pose(inset = .25f, squash = breath(t, 4f, .018f))
    }
}

/**
 * One damped spring, advanced by its exact solution. It stays stable at any step, so the 8 fps list clock and the
 * hero clock follow the same curve.
 */
internal class Spring(var value: Float, private val speed: Float, private val damping: Float) {
    var velocity = 0f

    fun step(target: Float, dt: Float): Float {
        val d = value - target
        val decay = exp(-damping * speed * dt)
        if (damping >= 1f) {
            val b = velocity + speed * d
            value = target + decay * (d + b * dt)
            velocity = decay * (velocity - speed * b * dt)
        } else {
            val w = speed * sqrt(1 - damping * damping)
            val b = (velocity + damping * speed * d) / w
            val c = cos(w * dt)
            val s = sin(w * dt)
            value = target + decay * (d * c + b * s)
            velocity = decay * (velocity * c - (damping * velocity + speed * d) * speed / w * s)
        }
        return value
    }
}

/** Carries a body between poses: soft springs for the body, quicker eyes, and a coat that arrives last. */
internal class PlushMotion(start: Pose) {
    private val dx = Spring(start.dx, 13f, .55f)
    private val dy = Spring(start.dy, 15f, .6f)
    private val tilt = Spring(start.tilt, 11f, .5f)
    private val squash = Spring(start.squash, 14f, .42f)
    private val inset = Spring(start.inset, 14f, 1f)
    private val eyeDx = Spring(start.eyeDx, 20f, .6f)
    private val eyeDy = Spring(start.eyeDy, 20f, .6f)
    private val eyeOpen = Spring(start.eyeOpen, 48f, 1f)
    private val wide = Spring(start.wide, 16f, .6f)
    private val wink = Spring(start.wink, 30f, 1f)
    private val sad = Spring(start.sad, 12f, 1f)
    private val alpha = Spring(start.alpha, 9f, 1f)
    // Signed, so a hexagon passes through the plain body on its way to a triangle.
    private val polygon = Spring(start.hex - start.play, 12f, 1f)
    private val swayX = Spring(start.swayX, 8f, .35f)
    private val swayY = Spring(start.swayY, 9f, .35f)

    /** A tap presses the body down. It springs back on its own. */
    fun poke() {
        squash.velocity -= 2.4f
    }

    fun step(target: Pose, dt: Float): Pose {
        dx.step(target.dx, dt)
        dy.step(target.dy, dt)
        tilt.step(target.tilt, dt)
        squash.step(target.squash, dt)
        // Rotation is about the feet, so a turning body carries its middle sideways.
        val dragX = (-.07f * dx.velocity - .012f * tilt.velocity).coerceIn(-.5f, .5f)
        val dragY = (-.05f * dy.velocity + .3f * squash.velocity).coerceIn(-.5f, .5f)
        val shape = polygon.step(target.hex - target.play, dt).coerceIn(-1f, 1f)
        return Pose(
            dx.value, dy.value, tilt.value, squash.value.coerceIn(.8f, 1.25f),
            eyeDx.step(target.eyeDx, dt), eyeDy.step(target.eyeDy, dt), eyeOpen.step(target.eyeOpen, dt).coerceIn(.05f, 1.1f),
            wide.step(target.wide, dt), wink.step(target.wink, dt).coerceIn(.05f, 1f), sad.step(target.sad, dt),
            alpha.step(target.alpha, dt).coerceIn(0f, 1f), inset.step(target.inset, dt).coerceIn(0f, 1f),
            if (shape > .002f) shape else 0f, if (shape < -.002f) -shape else 0f,
            swayX.step(target.swayX + dragX, dt).coerceIn(-.7f, .7f), swayY.step(target.swayY + dragY, dt).coerceIn(-.7f, .7f),
        )
    }
}
