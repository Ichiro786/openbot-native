package bot.openbot.nativeapp.ui.avatar

internal const val BloubTileFill = .92f

internal data class AvatarPlacement(val scale: Float, val x: Float, val y: Float)

internal fun avatarPlacement(
    left: Float, top: Float, right: Float, bottom: Float, side: Float, preference: Float,
): AvatarPlacement {
    val scale = side * (.91f * preference).coerceAtMost(.96f) / maxOf(right - left, bottom - top)
    return AvatarPlacement(scale, (side - (left + right) * scale) / 2, (side - (top + bottom) * scale) / 2)
}
