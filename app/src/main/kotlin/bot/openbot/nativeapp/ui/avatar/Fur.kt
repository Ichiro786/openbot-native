package bot.openbot.nativeapp.ui.avatar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Part of every memory and disk key. Bump it whenever either coat's pixels change. */
internal const val FurVersion = 3

internal data class FurKey(val shape: String, val color: Int, val size: Int, val version: Int = FurVersion) {
    /** The original plush texture has one size. Procedural coats use the buckets below. */
    val classic get() = size == 0

    // Keep the grain fixed while dragging the colour wheel.
    fun random() = Random(shape.hashCode() * 31 + size)
}

internal fun furKey(shape: String, color: Int, pixels: Int, procedural: Boolean, density: Float = 1f) =
    FurKey(shape, color, when {
        !procedural -> 0
        pixels <= 96 -> 128
        pixels <= 160 || pixels <= 40f * density -> 224
        pixels <= 256 -> 352
        else -> 512
    })

/** Warm light tips and cool shaded roots keep neutral coats from looking like plain noise. */
private fun furInk(rgb: Int, warmth: Int): Int {
    val r = ((rgb shr 16 and 255) + warmth).coerceIn(0, 255)
    val b = ((rgb and 255) - warmth).coerceIn(0, 255)
    return -0x1000000 or (r shl 16) or (rgb and 0xff00) or b
}

/** Shade, the untouched ink at midtone, and light. */
internal fun furPalette(color: Int) =
    intArrayOf(furInk(tintShade(color, 104), -4), color, furInk(tintShade(color, 174), 4))

internal fun furLight(colors: IntArray, n: Float, origin: Float = 0f) =
    RadialGradient(origin + .42f*n, origin + .36f*n, .49f*n,
        intArrayOf(colors[2], colors[1], colors[0]), floatArrayOf(0f, .62f, 1f), Shader.TileMode.CLAMP)

/** The plush WebP's coverage (0..1) and grey level (0..255). It supplies the silhouette and the lighting. */
internal class Felt(val side: Int, val alpha: FloatArray, val level: FloatArray)

/** Lengths are fractions of the bitmap. [rim] is 0 inside the body and 1 at its edge. */
internal class Strand(val x: Float, val y: Float, val dx: Float, val dy: Float, val bend: Float,
    val level: Float, val width: Float, val rim: Float)

internal const val PileLength = .032f
internal const val RimLength = .017f
private const val Contrast = 40f

/** Two box passes: the coverage gradient gives a combing direction even around concave outlines. */
private fun blur(source: FloatArray, side: Int, radius: Int): FloatArray {
    var from = source
    repeat(2) { axis ->
        val to = FloatArray(from.size)
        val stride = if (axis == 0) 1 else side
        val lane = if (axis == 0) side else 1
        for (a in 0 until side) {
            fun at(i: Int) = from[a * lane + i.coerceIn(0, side - 1) * stride]
            var sum = 0f
            for (i in -radius..radius) sum += at(i)
            for (i in 0 until side) {
                to[a * lane + i * stride] = sum / (2 * radius + 1)
                sum += at(i + radius + 1) - at(i - radius)
            }
        }
        from = to
    }
    return from
}

/**
 * Short plush pile over the original felt. Every strand takes the felt's own grey level where it is rooted, so the
 * coat keeps the classic colour and light. Strands lie outward at the rim and fall slightly down inside it.
 */
internal fun furStrands(key: FurKey, felt: Felt): List<Strand> {
    val m = felt.side
    val soft = blur(felt.alpha, m, 7)
    val random = key.random()
    // One jittered root per cell. The cap bounds the work for hero bitmaps.
    val cells = (key.size * .68f).toInt().coerceAtMost(200)
    val step = 1f / cells
    return buildList {
        for (row in 0 until cells) for (col in 0 until cells) {
            val x = (col + random.nextFloat()) * step
            val y = (row + random.nextFloat()) * step
            val i = (y * m).toInt().coerceAtMost(m - 1)
            val j = (x * m).toInt().coerceAtMost(m - 1)
            if (felt.alpha[i*m + j] < .6f) continue
            val rim = 1f - ((soft[i*m + j] - .5f) * 2).coerceIn(0f, 1f)
            val gx = soft[i*m + (j - 2).coerceAtLeast(0)] - soft[i*m + (j + 2).coerceAtMost(m - 1)]
            val gy = soft[(i - 2).coerceAtLeast(0)*m + j] - soft[(i + 2).coerceAtMost(m - 1)*m + j]
            val slope = hypot(gx, gy) + 1e-4f
            val u = x - .5f
            val v = y - .5f
            val far = hypot(u, v) + .06f
            val edge = (rim * 1.6f).coerceAtMost(1f)
            val outX = (1 - edge) * u / far + edge * gx / slope
            val outY = (1 - edge) * (v / far + .35f) + edge * gy / slope
            val curl = .275f * (sin(31*u + 4*sin(13*v)) + sin(27*v + 3*sin(17*u))) + .55f * (random.nextFloat() - .5f)
            val dx = outX - curl * outY
            val dy = outY + curl * outX
            val length = (PileLength + (RimLength - PileLength) * rim) * (.55f + .45f * random.nextFloat()) /
                (hypot(dx, dy) + 1e-4f)
            val tone = Contrast * (random.nextFloat() + random.nextFloat() - 1)
            // Unpremultiplied edge texels are far brighter than the coat.
            val level = felt.level[i*m + j].let { if (rim < .5f) it else it.coerceAtMost(190f) }
            add(Strand(x, y, dx * length, dy * length, if (curl < 0) -.18f else .18f, level + tone,
                maxOf(1f / key.size, step) * (.8f + .5f * random.nextFloat()), rim))
        }
    }
}

internal fun generateFur(key: FurKey, base: Bitmap, felt: Felt): Bitmap {
    val n = key.size.toFloat()
    val bitmap = Bitmap.createBitmap(key.size, key.size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.drawBitmap(base, null, RectF(0f, 0f, n, n), Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    val ramp = tintRamp(key.color)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    for (s in furStrands(key, felt)) {
        val x = s.x * n
        val y = s.y * n
        val dx = s.dx * n
        val dy = s.dy * n
        fun ink(level: Float, warmth: Int) = furInk(ramp[level.toInt().coerceIn(40, 235)], warmth)
        // A broad root and a finer, bent tip read as soft pile instead of needles.
        paint.strokeWidth = s.width * n
        paint.color = ink(s.level - 2, -3)
        paint.alpha = 130
        canvas.drawLine(x, y, x + .6f*dx, y + .6f*dy, paint)
        paint.strokeWidth = .6f * s.width * n
        paint.color = ink(s.level + 18, 3)
        paint.alpha = 135
        canvas.drawLine(x + .5f*dx, y + .5f*dy, x + dx - s.bend*dy, y + dy + s.bend*dx, paint)
    }
    return bitmap
}
