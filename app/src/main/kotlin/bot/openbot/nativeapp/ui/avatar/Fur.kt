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

internal const val FurVersion = 2

internal data class FurKey(val shape: String, val color: Int, val size: Int, val version: Int = FurVersion) {
    val classic get() = size == 0
    val maxLength get() = if (size <= 224) .008f else .014f
    val maxAlpha get() = if (size <= 224) 44 else 72

    // Keep the grain fixed while dragging the colour wheel.
    fun random() = Random(shape.hashCode() * 31 + size)
}

internal fun furKey(shape: String, color: Int, pixels: Int, density: Float = 1f) =
    FurKey(shape, color, when {
        pixels <= 96 -> 128
        pixels <= 160 || pixels <= 40f * density -> 224
        pixels <= 256 -> 352
        else -> 512
    })

// Preserve the original ink at midtone. Small cool and warm shifts keep neutral pile visible.
internal fun furPalette(color: Int): IntArray {
    fun shade(level: Int, red: Int, blue: Int): Int {
        val rgb = tintShade(color, level)
        val r = ((rgb shr 16) + red).coerceIn(0, 255)
        val b = ((rgb and 255) + blue).coerceIn(0, 255)
        return -0x1000000 or (r shl 16) or (rgb and 0xff00) or b
    }
    return intArrayOf(shade(104, -2, 6), color, shade(174, 6, -3), shade(128, 2, 10))
}

internal fun furLight(colors: IntArray, n: Float, origin: Float = 0f) =
    RadialGradient(origin + .42f*n, origin + .36f*n, .49f*n,
        intArrayOf(colors[2], colors[1], colors[0]), floatArrayOf(0f, .62f, 1f), Shader.TileMode.CLAMP)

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
    paint.shader = furLight(colors, n.toFloat())
    // Rounded translucent rim follows even concave outlines.
    paint.style = Paint.Style.FILL_AND_STROKE
    paint.strokeJoin = Paint.Join.ROUND
    paint.strokeWidth = n * key.maxLength
    paint.alpha = key.maxAlpha
    canvas.drawPath(mask, paint)
    paint.alpha = 255
    paint.style = Paint.Style.FILL
    canvas.drawPath(mask, paint)
    paint.shader = null
    paint.style = Paint.Style.STROKE
    paint.strokeCap = Paint.Cap.ROUND
    val random = key.random()
    // One jittered root per cell. Only roots are masked, leaving the tips free at the edge.
    val cells = (n * 1.2f).toInt().coerceAtMost(320)
    val step = n.toFloat() / cells
    for (row in 0 until cells) for (col in 0 until cells) {
        val x = (col + random.nextFloat()) * step
        val y = (row + random.nextFloat()) * step
        if (!region.contains(x.toInt(), y.toInt())) continue
        val u = x / n - .5f
        val v = y / n - .5f
        val length = n * key.maxLength * (.35f + .65f * random.nextFloat())
        val curl = .42f * sin(48*u + 5*sin(17*v)) + .55f * (random.nextFloat() - .5f)
        val scale = length / hypot(u - curl*v, v + curl*u).coerceAtLeast(.08f)
        val dx = scale * (u - curl*v)
        val dy = scale * (v + curl*u)
        val light = (.5f - .35f*u - .45f*v).coerceIn(.08f, .92f)
        val pick = random.nextFloat()
        paint.color = colors[when {
            pick < .04f -> 3
            pick < .38f -> 1
            pick < .38f + .62f * light -> 2
            else -> 0
        }]
        paint.strokeWidth = (.65f + random.nextFloat() * .55f) * step.coerceAtMost(1.25f)
        paint.alpha = key.maxAlpha / 3
        canvas.drawLine(x, y, x + dx, y + dy, paint)
        paint.alpha = random.nextInt(key.maxAlpha / 2, key.maxAlpha)
        canvas.drawLine(x, y, x + .55f*dx, y + .55f*dy, paint)
    }
    return bitmap
}
