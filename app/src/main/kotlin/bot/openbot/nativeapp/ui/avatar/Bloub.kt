package bot.openbot.nativeapp.ui.avatar

import android.content.res.Resources
import android.graphics.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave
import bot.openbot.nativeapp.data.AgentAvatar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** Resting geometry sampled from Bloub 0.7.0 by tools/bloub.mjs. Motion stays on the inherited pose clock. */
private class BloubArt(resources: Resources) {
    private val assets = resources.assets
    private fun bitmap(name: String) = assets.open("bloub/$name.webp").use {
        checkNotNull(BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = 4 }))
    }
    private val bodies = AgentAvatar.shapes.associateWith { lazy { bitmap("forme-$it") } }
    private val silhouettes = bodies.mapValues { (_, source) -> lazy {
        val image = source.value
        val pixels = IntArray(image.width * image.height)
        image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
        var left = image.width
        var right = 0
        var top = image.height
        var bottom = 0
        for (y in 0 until image.height) for (x in 0 until image.width) {
            if ((pixels[y * image.width + x] ushr 24) < 8) continue
            left = min(left, x)
            right = max(right, x + 1)
            top = min(top, y)
            bottom = max(bottom, y + 1)
        }
        fun horizontal(x: Int) = 316f * x / image.width - 158f
        fun vertical(y: Int) = 316f * y / image.height - 158f
        RectF(horizontal(left), vertical(top), horizontal(right), vertical(bottom))
    } }

    fun silhouette(shape: String) = silhouettes.getValue(shape).value
    private val tinted = object : android.util.LruCache<Pair<String, Int>, Bitmap>(4 * 1024 * 1024) {
        override fun sizeOf(key: Pair<String, Int>, value: Bitmap) = value.byteCount
    }

    fun body(shape: String, color: Int): Bitmap {
        val key = shape to color
        tinted.get(key)?.let { return it }
        val source = bodies.getValue(shape).value
        val pixels = IntArray(source.width * source.height)
        val ramp = tintRamp(color)
        source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
        for (i in pixels.indices) {
            val pixel = pixels[i]
            pixels[i] = (pixel and -0x1000000) or ramp[(pixel ushr 16) and 255]
        }
        return Bitmap.createBitmap(pixels, source.width, source.height, Bitmap.Config.ARGB_8888)
            .also { tinted.put(key, it) }
    }
    val horizontal by lazy { bitmap("fred-oeil0-x") }
    val vertical by lazy { bitmap("fred-oeil0-y") }
    val paths by lazy {
        assets.open("bloub/paths.txt").bufferedReader().useLines { lines ->
            lines.associate { it.substringBefore(' ') to PathParser.createPathFromPathData(it.substringAfter(' ')) }
        }
    }
    val plush by lazy { geometry("poses") }
    val flat by lazy { geometry("flat") }
    private fun geometry(name: String) = assets.open("bloub/$name.csv").bufferedReader().useLines { lines ->
        lines.associate { line ->
            val fields = line.split(',')
            (fields[0] to fields[1]) to fields.drop(2).map(String::toFloat).chunked(8).map { Eye(it, this) }
        }
    }
}

// plush-felt.ts uses a linear-light tint with a highlight above 55% grey.
private fun linear(c: Double) = if (c <= .04045) c / 12.92 else ((c + .055) / 1.055).pow(2.4)
private val light = DoubleArray(256) { (linear(it / 255.0) / linear(.55)).pow(.6) }
private val sheen = DoubleArray(256) { .08 * max(0.0, (it / 255.0 - .55) / .45).pow(2) }

internal fun tintRamp(color: Int): IntArray {
    val ramp = IntArray(256)
    for (shift in 0..16 step 8) {
        val ink = linear((color ushr shift and 255) / 255.0)
        for (i in ramp.indices) {
            val v = min(1.0, ink * light[i])
            val t = v + (1 - v) * sheen[i]
            val srgb = if (t <= .0031308) 12.92 * t else 1.055 * t.pow(1 / 2.4) - .055
            ramp[i] = ramp[i] or ((255 * srgb).roundToInt() shl shift)
        }
    }
    return ramp
}

private class Eye(values: List<Float>, private val art: BloubArt) {
    val w = values[0]
    val h = values[1]
    val matrix = Matrix().apply {
        setValues(floatArrayOf(values[2], values[4], values[6], values[3], values[5], values[7], 0f, 0f, 1f))
    }
    val capsule = RectF(-w / 2, -h / 2, w / 2, h / 2)
    val short = min(w, h)
    private val horizontal = w >= h
    private class Piece(val source: Rect, val dest: RectF)

    // Keep the rounded ends intact and mirror strips of the straight middle for longer eyes.
    private fun slices(image: Bitmap) = buildList {
        val extra = (max(w, h) - short) / 2
        val width = short * 3.823213f
        val height = short * 3.537812f
        val radius = (if (horizontal) width else height) / 2
        val cross = (if (horizontal) height else width) / 2
        val bar = short / 2
        val length = 2 * (radius + bar)
        fun piece(a: Float, b: Float, from: Float, to: Float) {
            fun px(value: Float) = (value / length * if (horizontal) image.width else image.height).roundToInt()
            if (horizontal) add(Piece(Rect(px(from), 0, px(to), image.height), RectF(a, -cross, b, cross)))
            else add(Piece(Rect(0, px(from), image.width, px(to)), RectF(-cross, a, cross, b)))
        }
        fun pair(a: Float, b: Float, from: Float, to: Float) {
            piece(a, b, from, to)
            piece(-b, -a, length - to, length - from)
        }
        val step = max(bar, extra / 3)
        val inset = if (step == bar) min(bar, extra) else 0f
        pair(-extra - radius, -extra + inset, 0f, radius + inset)
        for (index in (if (step == bar) 1 else 0)..2) {
            val a = -extra + index * step
            if (a >= 0) break
            val b = min(0f, a + step)
            val start = radius + (index % 2) * bar
            pair(a, b, start, start + (b - a) * bar / step)
        }
    }

    private val pieces by lazy { slices(if (horizontal) art.horizontal else art.vertical) }
    fun draw(canvas: Canvas, flat: Boolean, paint: Paint) {
        if (flat) canvas.drawRoundRect(capsule, short / 2, short / 2, paint)
        else {
            val image = if (horizontal) art.horizontal else art.vertical
            for (piece in pieces) canvas.drawBitmap(image, piece.source, piece.dest, paint)
        }
    }
}

@Volatile private var cached: BloubArt? = null

internal class Bloub private constructor(art: BloubArt, avatar: AgentAvatar, tintColor: Color) {
    companion object {
        fun load(resources: Resources, body: String?, color: Color): Bloub? {
            val avatar = AgentAvatar.fromBody(body) ?: return null
            val art = cached ?: synchronized(BloubArt::class.java) {
                cached ?: BloubArt(resources).also { cached = it }
            }
            return Bloub(art, avatar, color)
        }
    }

    private val bitmap = if (avatar.flat) null else art.body(avatar.shape, tintColor.toArgb())
    private val path = if (avatar.flat) art.paths.getValue(avatar.shape) else null
    private val eyes = (if (avatar.flat) art.flat else art.plush).getValue(avatar.shape to avatar.expression)
    private val canvasBounds = RectF(-158f, -158f, 158f, 158f)
    private val ink = path?.let { RectF().also { bounds -> it.computeBounds(bounds, true) } } ?: art.silhouette(avatar.shape)
    private val motion = Matrix()
    private val posedInk = RectF()
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = tintColor.toArgb() }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        if (avatar.flat) xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    fun draw(canvas: Canvas, side: Float, face: PlushFace, pose: Pose, grid: Int, tint: Color, preference: Float) = canvas.withSave {
        val (scale, x, y) = avatarPlacement(ink.left, ink.top, ink.right, ink.bottom, side, preference)
        if (pose.dx != 0f || pose.dy != 0f || pose.tilt != 0f || pose.squash != 1f) {
            // Fit the moving silhouette inside the same slot, including the top of a jump.
            val footX = side / 2
            motion.setScale(1f / pose.squash, pose.squash, footX, side)
            motion.postRotate(pose.tilt, footX, side)
            motion.postTranslate(pose.dx * side / grid, pose.dy * side / grid)
            posedInk.set(ink.left * scale + x, ink.top * scale + y, ink.right * scale + x, ink.bottom * scale + y)
            motion.mapRect(posedInk)
            val (fit, dx, dy) = fitAvatarPose(posedInk.left, posedInk.top, posedInk.right, posedInk.bottom, side)
            translate(dx, dy)
            scale(fit, fit)
            concat(motion)
        }
        translate(x, y)
        scale(scale, scale)
        if (bitmap == null) saveLayer(ink, null)
        bodyPaint.alpha = (255 * pose.alpha).toInt()
        if (bitmap != null) drawBitmap(bitmap, null, canvasBounds, bodyPaint) else drawPath(checkNotNull(path), bodyPaint)
        eyePaint.color = tint.toArgb()
        eyePaint.alpha = bodyPaint.alpha
        eyePaint.colorFilter = if (tint == Color.White) null else PorterDuffColorFilter(tint.toArgb(), PorterDuff.Mode.SRC_IN)
        translate(pose.eyeDx * side / grid / scale, pose.eyeDy * side / grid / scale)
        eyes.forEachIndexed { i, eye ->
            withSave {
                concat(eye.matrix)
                val wide = if (face == PlushFace.Wide) 1.18f else 1f
                val height = when {
                    face == PlushFace.Happy -> .35f
                    face == PlushFace.Wink && i == 0 -> .1f
                    else -> wide
                }
                scale(wide, height * pose.eyeOpen)
                eye.draw(this, bitmap == null, eyePaint)
            }
        }
        if (bitmap == null) restore()
    }
}
