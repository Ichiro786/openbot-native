package bot.openbot.nativeapp.ui.avatar

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Region
import android.graphics.Shader
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

internal data class FurKey(val shape: String, val color: Int, val size: Int) {
    // Keep the grain fixed while dragging the colour wheel.
    fun random() = Random(shape.hashCode() * 31 + size)
}

internal fun furKey(shape: String, color: Int, pixels: Int) =
    FurKey(shape, color, when {
        pixels <= 96 -> 128
        pixels <= 160 -> 224
        pixels <= 256 -> 352
        else -> 512
    })

/** Rotate toward adjacent RGB channels, with cool shadows and warm tips even on grey fur. */
internal fun furPalette(color: Int): IntArray {
    val r = color shr 16 and 255
    val g = color shr 8 and 255
    val b = color and 255
    fun rgb(x: Float, y: Float, z: Float): Int {
        fun byte(v: Float) = v.toInt().coerceIn(0, 255)
        return -0x1000000 or (byte(x) shl 16) or (byte(y) shl 8) or byte(z)
    }
    return intArrayOf(
        rgb(.48f*r + .18f*b + 8, .48f*g + .18f*r + 4, .48f*b + .18f*g + 30),
        color,
        rgb(.53f*r + .19f*g + 86, .53f*g + .19f*b + 68, .53f*b + .19f*r + 55),
        rgb(212 - .38f*r, 226 - .38f*g, 255 - .38f*b),
    )
}

internal fun generateFur(key: FurKey, path: Path): Bitmap {
    val n = key.size
    val bitmap = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val mask = Path()
    path.transform(Matrix().apply {
        setScale(n / 316f, n / 316f)
        postTranslate(n / 2f, n / 2f)
    }, mask)
    val region = Region().apply { setPath(mask, Region(0, 0, n, n)) }
    val colors = furPalette(key.color)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    paint.shader = RadialGradient(.39f*n, .34f*n, .47f*n,
        intArrayOf(colors[2], colors[1], colors[0]), null, Shader.TileMode.CLAMP)
    canvas.drawPath(mask, paint)
    paint.shader = null
    paint.style = Paint.Style.STROKE
    paint.strokeCap = Paint.Cap.ROUND
    val hair = Path()
    val random = key.random()
    // One jittered root per cell. Only roots are masked, leaving the tips free at the edge.
    val cells = n.coerceAtMost(240)
    val step = n.toFloat() / cells
    for (row in 0 until cells) for (col in 0 until cells) {
        val x = (col + random.nextFloat()) * step
        val y = (row + random.nextFloat()) * step
        if (!region.contains(x.toInt(), y.toInt())) continue
        val u = x / n - .5f
        val v = y / n - .5f
        val length = n * (.012f + .034f * random.nextFloat())
        val curl = .42f * sin(48*u + 5*sin(17*v)) + .55f * (random.nextFloat() - .5f)
        val scale = length / hypot(u, v).coerceAtLeast(.08f)
        val dx = scale * (u - curl*v)
        val dy = scale * (v + curl*u)
        val light = (.5f - .75f*u - v).coerceIn(.08f, .92f)
        val pick = random.nextFloat()
        paint.color = colors[when {
            pick < .065f -> 3
            pick < .38f -> 1
            pick < .38f + .62f * light -> 2
            else -> 0
        }]
        paint.alpha = 50 + random.nextInt(110)
        paint.strokeWidth = (.65f + random.nextFloat() * .7f) * step.coerceAtMost(1.4f)
        hair.rewind()
        hair.moveTo(x, y)
        hair.quadTo(x + .5f*dx - curl*dy, y + .5f*dy + curl*dx, x + dx, y + dy)
        canvas.drawPath(hair, paint)
    }
    return bitmap
}
