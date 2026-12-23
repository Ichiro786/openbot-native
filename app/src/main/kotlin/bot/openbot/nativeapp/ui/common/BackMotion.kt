package bot.openbot.nativeapp.ui.common

/** Fractions of page size at seek progress p, from rest (0) to committed (1). */
internal object BackMotion {
    private fun out(p: Float) = p * (2f - p)
    fun scale(p: Float) = 1f - .02f * out(p)
    fun shift(p: Float) = p
    fun alpha(@Suppress("UNUSED_PARAMETER") p: Float) = 1f
    fun corner(p: Float) = smooth(p, 0f, .15f)

    private fun smooth(p: Float, start: Float, end: Float): Float {
        val t = ((p - start) / (end - start)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    fun previousScale(p: Float) = .96f + .04f * out(p)
    fun previousShift(p: Float) = -.06f * (1f - out(p))
    /** Home's floating search bar: it waits until the chat has shrunk away from the bottom, where the composer was. */
    fun floating(p: Float) = smooth(p, .6f, .92f)
    fun scrim(p: Float, dark: Boolean) = (if (dark) .5f else .32f) * (1f - p)

    class Target<T : Any> {
        var last: T? = null
            private set
        private var started = false
        private var from: T? = null
        private var blendStart = 0f

        fun resolve(visible: T?): T? {
            if (visible != null) last = visible
            return last
        }

        // Both layer and cover can sample the same frame. Blend by gesture progress, not call count.
        fun pose(p: Float, next: T?, render: (T?) -> Pose): Pose {
            if (started && blendStart == 0f && next != null && next != last && p < 1f) {
                from = last
                blendStart = p
            }
            started = true
            val end = render(resolve(next))
            if (blendStart == 0f) return end
            if (p >= blendStart + .18f || p == 1f) {
                blendStart = 0f
                return end
            }
            val t = smooth(p, blendStart, minOf(1f, blendStart + .18f))
            return render(from).blend(end, t)
        }
    }

    data class Row(val x: Float, val y: Float, val width: Float, val height: Float, val radius: Float) {
        fun isVisible(visibleWidth: Float, visibleHeight: Float) =
            width > 0f && height > 0f && visibleWidth > 0f && visibleHeight > 0f

        fun clamped(w: Float, h: Float) = copy(
            x = x.coerceIn(0f, maxOf(0f, w - width)),
            y = y.coerceIn(0f, maxOf(0f, h - height)),
            width = minOf(width, w), height = minOf(height, h),
        )
    }

    data class Pose(
        val x: Float, val y: Float, val scale: Float, val width: Float, val height: Float,
        val radius: Float, val cover: Float, val alpha: Float,
    ) {
        fun blend(to: Pose, t: Float): Pose {
            fun mix(a: Float, b: Float) = a + (b - a) * t
            return Pose(mix(x, to.x), mix(y, to.y), mix(scale, to.scale),
                mix(width, to.width), mix(height, to.height), mix(radius, to.radius),
                mix(cover, to.cover), mix(alpha, to.alpha))
        }
    }

    fun fallbackPose(p: Float, width: Float, height: Float, cornerPx: Float): Pose {
        val scale = 1f - .12f * out(p)
        return Pose(
            x = width * (1f - scale) / 2f, y = height * (1f - scale) / 2f,
            scale = scale, width = width * scale, height = height * scale,
            radius = cornerPx * corner(p) * scale, cover = 0f, alpha = 1f - smooth(p, .55f, 1f),
        )
    }

    // Uniformly fill the crop, even for a tall carousel card on a landscape page.
    fun containerPose(p: Float, width: Float, height: Float, row: Row, cornerPx: Float, rtl: Boolean): Pose {
        val m = smooth(p, 0f, 1f)
        val follow = width * .1f * (4f * p * (1f - p))
        val round = smooth(p, .15f, 1f)
        val w = width * (1f - m) + row.width * m
        val h = height * (1f - m) + row.height * m
        return Pose(
            x = row.x * m + if (rtl) -follow else follow,
            y = row.y * m,
            scale = maxOf(w / width, h / height),
            width = w, height = h,
            radius = cornerPx * corner(p) * (1f - round) + row.radius * round,
            cover = smooth(p, .55f, .82f),
            alpha = 1f - smooth(p, .84f, 1f),
        )
    }
}
