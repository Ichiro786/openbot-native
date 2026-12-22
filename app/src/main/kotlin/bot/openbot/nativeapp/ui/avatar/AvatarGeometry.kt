package bot.openbot.nativeapp.ui.avatar

internal const val BloubTileFill = .92f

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
