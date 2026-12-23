package bot.openbot.nativeapp.ui.avatar

internal const val BloubTileFill = .92f

/** Side of the plush WebPs after inSampleSize = 4. */
internal const val FeltSide = 192

/**
 * Where each plush WebP has ink (alpha >= 8), as left, top, right, bottom in [FeltSide] pixels. Slots are filled by
 * these bounds. The vector outlines are not a substitute: the octopus art is 9% narrower than its outline, so sizing
 * by a padded outline shrank it to 79% of its slot. BotAvatarTest re-measures the shipped art.
 */
internal val feltBounds = mapOf(
    "cercle" to listOf(32, 33, 160, 163), "galet" to listOf(34, 43, 157, 156),
    "squircle" to listOf(35, 35, 157, 161), "capsule" to listOf(30, 54, 160, 141),
    "triangle" to listOf(35, 29, 158, 148), "hexagone" to listOf(32, 36, 161, 159),
    "nuage" to listOf(36, 47, 155, 156), "carre" to listOf(36, 38, 155, 159),
    "losange" to listOf(27, 28, 165, 167), "pentagone" to listOf(32, 30, 161, 160),
    "fantome" to listOf(46, 40, 147, 151), "meduse" to listOf(32, 47, 160, 135),
    "poulpe" to listOf(42, 37, 151, 143),
)

/** [feltBounds] in the 316-unit artwork space centred on zero. Null for the droplet, which has no WebP. */
internal fun feltInk(shape: String): FloatArray? =
    feltBounds[shape]?.let { b -> FloatArray(4) { 316f * b[it] / FeltSide - 158f } }

internal data class AvatarPlacement(val scale: Float, val x: Float, val y: Float)

internal fun avatarPlacement(
    left: Float, top: Float, right: Float, bottom: Float, side: Float, preference: Float,
): AvatarPlacement {
    val scale = side * (.91f * preference).coerceAtMost(.96f) / maxOf(right - left, bottom - top)
    return AvatarPlacement(scale, (side - (left + right) * scale) / 2, (side - (top + bottom) * scale) / 2)
}

internal fun fitAvatarPose(left: Float, top: Float, right: Float, bottom: Float, side: Float): AvatarPlacement {
    val margin = side * .02f
    val scale = minOf(1f, (side - 2 * margin) / maxOf(right - left, bottom - top))
    fun shift(start: Float, end: Float): Float {
        val span = (end - start) * scale
        val centered = (start + end - span) / 2
        return centered.coerceIn(margin, maxOf(margin, side - margin - span)) - start * scale
    }
    return AvatarPlacement(scale, shift(left, right), shift(top, bottom))
}
