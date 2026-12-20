package bot.openbot.nativeapp.ui.home

import kotlin.math.abs

// LazyRow offsets are logical (including in RTL), with zero at the padded start.
internal fun carouselOffset(offset: Int, width: Int, spacing: Int): Float =
    (offset.toFloat() / (width + spacing).coerceAtLeast(1)).coerceIn(-1f, 1f)

internal fun shouldSettle(velocityDp: Float, offset: Int, width: Int): Boolean =
    abs(velocityDp) >= 250f && offset != 0 && abs(offset) < width * .35f
