package bot.openbot.nativeapp.ui.avatar

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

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

/** Distances in sixteenths of the slot. Interpolate from the last displayed pose on interruption. */
internal data class Pose(
    val dx: Float = 0f, val dy: Float = 0f, val tilt: Float = 0f, val squash: Float = 1f,
    val eyeDx: Float = 0f, val eyeDy: Float = 0f, val eyeOpen: Float = 1f,
    val wide: Float = 1f, val wink: Float = 1f, val sad: Float = 0f, val alpha: Float = 1f,
    val inset: Float = 0f, val hex: Float = 0f, val play: Float = 0f,
) {
    fun toward(other: Pose, fraction: Float): Pose {
        if (fraction <= 0f) return this
        if (fraction >= 1f) return other
        fun mix(a: Float, b: Float) = a + (b - a) * fraction
        val polygon = mix(hex - play, other.hex - other.play)
        return Pose(mix(dx, other.dx), mix(dy, other.dy), mix(tilt, other.tilt), mix(squash, other.squash),
            mix(eyeDx, other.eyeDx), mix(eyeDy, other.eyeDy), mix(eyeOpen, other.eyeOpen),
            mix(wide, other.wide), mix(wink, other.wink), mix(sad, other.sad), mix(alpha, other.alpha),
            mix(inset, other.inset), polygon.coerceAtLeast(0f), (-polygon).coerceAtLeast(0f))
    }
}

internal const val Tau = (2 * PI).toFloat()

internal fun BloubState.sample(t: Float): Pose {
    val wave = sin(t * Tau)
    val breath = 1f + .018f * sin(t * Tau / 4)
    val shake = sin(t * Tau * 3) * (1 - t % 2.5f * 2).coerceAtLeast(0f)
    return when (this) {
        BloubState.Idle -> Pose(squash = breath, eyeDx = .37f * sin(t * 1.4f), eyeDy = .2f * sin(t * 2),
            eyeOpen = (.09f + abs(t % 4.7f - 3.5f) * 8).coerceAtMost(1f))
        BloubState.Thinking -> Pose(eyeDx = .85f * sin(t * 2), eyeDy = -.45f, inset = .16f, dy = 1f)
        BloubState.Listening -> Pose(squash = 1.04f, eyeDy = -.55f, eyeDx = .5f * sin(t * 3), wide = 1.1f)
        BloubState.Working -> Pose(dy = -.5f * abs(wave), wide = 1.1f, inset = .12f)
        BloubState.Waiting -> Pose(tilt = shake * 8, wide = 1.1f, inset = .08f)
        BloubState.Wink -> Pose(wink = .1f, tilt = -5f)
        BloubState.Wide -> Pose(wide = 1.18f)
        BloubState.Notify -> Pose(inset = .1f, squash = 1f + .025f * wave)
        BloubState.Alert, BloubState.Exclaim -> Pose(tilt = shake * 12, wide = 1.13f, inset = .14f)
        BloubState.Sleep -> Pose(squash = breath, eyeOpen = .1f, alpha = .62f, inset = .1f)
        BloubState.Failed -> Pose(tilt = 5 + shake * 10, sad = 1f, eyeDy = .4f, eyeOpen = .72f)
        BloubState.Happy -> Pose(dy = -1.7f * abs(wave), eyeOpen = .38f, inset = .22f, squash = 1f + .05f * wave)
        BloubState.Egg -> Pose(squash = 1.16f + .03f * wave)
        BloubState.Hexagon -> Pose(hex = 1f, tilt = 4f * wave)
        BloubState.Play -> Pose(play = 1f, dx = .45f * wave)
        BloubState.Comet -> Pose(inset = .28f, dx = 1.8f, dy = .6f * wave, tilt = 8f)
        BloubState.Orbit, BloubState.Swirl, BloubState.Burst -> Pose(inset = .25f, squash = breath)
    }
}
