package bot.openbot.nativeapp.ui.avatar

import android.content.res.Resources
import android.graphics.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.PathParser
import androidx.core.graphics.withSave
import bot.openbot.nativeapp.data.AgentAvatar
import java.io.IOException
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
    private val fur = object : android.util.LruCache<FurKey, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: FurKey, value: Bitmap) = value.allocationByteCount
    }

    fun cached(key: FurKey): Bitmap? = fur.get(key)

    private var disk: FurDisk? = null

    // Startup and Compose use the same serial dispatcher. Never wait for disk in draw or icon calls.
    fun warm(store: FurDisk, procedural: Boolean) {
        disk = store
        val recent = store.recent().filter { it.classic != procedural }
        var budget = fur.maxSize()
        for (key in recent.take(32)) {
            val side = if (key.classic) FeltSide else key.size
            if (budget < side * side * 4) continue
            val image = cached(key) ?: restore(key) ?: continue
            budget -= image.allocationByteCount
        }
    }

    private fun restore(key: FurKey): Bitmap? = try {
        disk?.read(key) { BitmapFactory.decodeStream(it) }?.also { fur.put(key, it) }
    } catch (_: IOException) {
        null
    }

    fun load(key: FurKey) = cached(key) ?: restore(key) ?: body(key)

    fun persist(key: FurKey) {
        val image = cached(key) ?: return
        val store = disk ?: return
        try {
            if (!store.touch(key)) store.write(key) {
                if (!image.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("PNG encoding failed")
            }
        } catch (failure: IOException) {
            android.util.Log.w("Bloub", "Unable to persist fur", failure)
        }
    }

    @Synchronized fun body(key: FurKey): Bitmap {
        cached(key)?.let { return it }
        val classic = tinted(key.shape, key.color)
        val result = if (key.classic) classic else try {
            generateFur(key, classic, felt(key.shape))
        } catch (failure: RuntimeException) {
            android.util.Log.w("Bloub", "Falling back to classic fur", failure)
            return classic
        }
        fur.put(key, result)
        return result
    }

    private fun pixels(shape: String): IntArray {
        val source = source(shape)
        return IntArray(FeltSide * FeltSide).also { source.getPixels(it, 0, FeltSide, 0, 0, FeltSide, FeltSide) }
    }

    private fun felt(shape: String): Felt {
        val pixels = pixels(shape)
        return Felt(FeltSide, FloatArray(pixels.size) { (pixels[it] ushr 24) / 255f },
            FloatArray(pixels.size) { (pixels[it] ushr 16 and 255).toFloat() })
    }

    private fun tinted(shape: String, color: Int): Bitmap {
        val pixels = pixels(shape)
        val ramp = tintRamp(color)
        for (i in pixels.indices) pixels[i] = (pixels[i] and -0x1000000) or ramp[(pixels[i] ushr 16) and 255]
        return Bitmap.createBitmap(pixels, FeltSide, FeltSide, Bitmap.Config.ARGB_8888)
    }

    private fun source(shape: String) = if (shape == "goutte") droplet else bodies.getValue(shape).value

    // The droplet was added after the WebPs. Crop the circle's felt to its native outline.
    private val droplet by lazy {
        val brush = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
            shader = BitmapShader(bodies.getValue("cercle").value, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply {
                setLocalMatrix(Matrix().apply {
                    setScale(316f / FeltSide, 420f / FeltSide)
                    postTranslate(-158f, -210f)
                })
            }
        }
        Bitmap.createBitmap(FeltSide, FeltSide, Bitmap.Config.ARGB_8888).also {
            Canvas(it).apply {
                scale(FeltSide / 316f, FeltSide / 316f)
                translate(158f, 158f)
                drawPath(paths.getValue("goutte"), brush)
            }
        }
    }

    /** Decode the pieces every face needs, so the first composition does no asset work. */
    fun prepare() {
        paths
        plush
        horizontal
        vertical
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

internal fun tintShade(color: Int, level: Int): Int {
    var rgb = 0
    for (shift in 0..16 step 8) {
        val ink = linear((color ushr shift and 255) / 255.0)
        val v = min(1.0, ink * light[level])
        val t = v + (1 - v) * sheen[level]
        val srgb = if (t <= .0031308) 12.92 * t else 1.055 * t.pow(1 / 2.4) - .055
        rgb = rgb or ((255 * srgb).roundToInt() shl shift)
    }
    return rgb
}

internal fun tintRamp(color: Int) = IntArray(256) { tintShade(color, it) }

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

private const val MeshCells = 6

@Volatile private var cached: BloubArt? = null

internal class Bloub private constructor(
    private val art: BloubArt, private val shape: String, expression: String,
    private val flat: Boolean, private val color: Int,
) {
    companion object {
        private fun shared(resources: Resources) = cached ?: synchronized(BloubArt::class.java) {
            cached ?: BloubArt(resources).also { cached = it }
        }

        fun prepare(resources: Resources) = shared(resources).prepare()

        fun warm(resources: Resources, store: FurDisk, procedural: Boolean) = shared(resources).warm(store, procedural)

        /** Where the shape's drawn coat has ink, measured from the decoded art. For tests. */
        internal fun measure(resources: Resources, shape: String): List<Int> {
            val image = shared(resources).body(FurKey(shape, -1, 0))
            val covered = (0 until image.width * image.height).filter { android.graphics.Color.alpha(image.getPixel(it % image.width, it / image.width)) >= 8 }
            return listOf(covered.minOf { it % image.width }, covered.first() / image.width,
                covered.maxOf { it % image.width } + 1, covered.last() / image.width + 1)
        }

        fun load(resources: Resources, body: String?, color: Color): Bloub {
            val avatar = AgentAvatar.fromBody(body)
            return Bloub(shared(resources), avatar?.shape ?: legacyShape(body), avatar?.expression ?: "attentif",
                avatar?.flat == true, color.toArgb())
        }
    }

    fun key(pixels: Int, procedural: Boolean = false, density: Float = 1f) =
        if (flat || pixels <= 0) null else furKey(shape, color, pixels, procedural, density)
    fun loadBody(key: FurKey) = art.load(key)
    fun persist(key: FurKey) = art.persist(key)
    fun cachedBody(key: FurKey?) = key?.let(art::cached)
    fun render(key: FurKey?) = key?.let(art::body)

    private val path = art.paths.getValue(shape)
    private val eyes = (if (flat) art.flat else art.plush).getValue(shape to expression)
    // Check canonical widths before shape-specific scaling, as in Bloub sizesFor.
    private val narrow = !flat && art.plush.getValue("cercle" to expression).all { it.w <= 24f }
    private val canvasBounds = RectF(-158f, -158f, 158f, 158f)
    private val outline = RectF().also { path.computeBounds(it, true) }
    // Both coats fill the slot by the plush art's own ink, exactly as before the procedural coat existed.
    private val ink = (if (flat) null else feltInk(shape))?.let { RectF(it[0], it[1], it[2], it[3]) } ?: outline
    private val toInk = Matrix().apply { setRectToRect(outline, ink, Matrix.ScaleToFit.FILL) }
    private val mesh = FloatArray(2 * (MeshCells + 1) * (MeshCells + 1))
    private val clip = Path()
    private val motion = Matrix()
    private val posedInk = RectF()
    private val baseLight by lazy { furLight(furPalette(color), 316f, -158f) }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply { color = this@Bloub.color }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        if (flat) xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
    }

    fun draw(canvas: Canvas, side: Float, bitmap: Bitmap?, pose: Pose, tint: Color, preference: Float, dp: Float, reveal: Float = 1f) = canvas.withSave {
        val grid = 16
        val (scale, x, y) = avatarPlacement(ink.left, ink.top, ink.right, ink.bottom, side, preference * (1 - pose.inset))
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
        if (flat) saveLayer(ink, null)
        val morph = max(pose.hex, pose.play)
        if (morph > 0) {
            save()
            val sides = if (pose.hex > 0) 6 else 3
            val radius = ink.width().coerceAtLeast(ink.height()) * (1.5f - max(pose.hex, pose.play))
            clip.rewind()
            repeat(sides) { i ->
                val angle = Tau * i / sides
                val px = ink.centerX() + radius * kotlin.math.cos(angle)
                val py = ink.centerY() + radius * kotlin.math.sin(angle)
                if (i == 0) clip.moveTo(px, py) else clip.lineTo(px, py)
            }
            clip.close()
            clipPath(clip)
        }
        // Composite first so two overlapping layers never brighten a sleeping face.
        val fading = bitmap != null && reveal < 1f && pose.alpha < 1f
        val opacity = (255 * pose.alpha).toInt()
        if (fading) saveLayerAlpha(canvasBounds, opacity)
        bodyPaint.alpha = if (fading) 255 else opacity
        if (bitmap == null || reveal < 1f) {
            if (!flat) bodyPaint.shader = baseLight
            // The outline differs from the art. Fit it so the coat fades in without a size change.
            withSave {
                concat(toInk)
                drawPath(path, bodyPaint)
            }
            bodyPaint.shader = null
        }
        if (bitmap != null) {
            bodyPaint.alpha = (bodyPaint.alpha * reveal).toInt()
            if (pose.swayX == 0f && pose.swayY == 0f) drawBitmap(bitmap, null, canvasBounds, bodyPaint)
            else {
                // The pile trails the body: free at the rim, fixed where the eyes sit.
                val unit = side / grid / scale
                var at = 0
                for (row in 0..MeshCells) for (col in 0..MeshCells) {
                    val px = canvasBounds.width() * col / MeshCells - 158f
                    val py = canvasBounds.height() * row / MeshCells - 158f
                    val loose = ((px * px + py * py) / (110f * 110f)).coerceAtMost(1.4f)
                    mesh[at++] = px + pose.swayX * unit * loose
                    mesh[at++] = py + pose.swayY * unit * loose
                }
                drawBitmapMesh(bitmap, MeshCells, MeshCells, mesh, 0, null, 0, bodyPaint)
            }
        }
        if (fading) restore()
        if (morph > 0) {
            restore()
            val shrink = 1f - .52f * pose.play - .15f * pose.hex
            scale(shrink, shrink, ink.centerX(), ink.centerY())
        }
        eyePaint.color = tint.toArgb()
        eyePaint.alpha = opacity
        eyePaint.colorFilter = if (tint == Color.White) null else PorterDuffColorFilter(tint.toArgb(), PorterDuff.Mode.SRC_IN)
        translate(pose.eyeDx * side / grid / scale, pose.eyeDy * side / grid / scale)
        eyes.forEachIndexed { i, eye ->
            withSave {
                concat(eye.matrix)
                rotate(pose.sad * if (i == 0) -24f else 24f)
                val width = if (narrow) eyeWidth(dp) else 1f
                scale(pose.wide * width, pose.wide * pose.eyeOpen * (1 + .33f * (width - 1)) * if (i == 0) pose.wink else 1f)
                eye.draw(this, flat, eyePaint)
            }
        }
        if (flat) restore()
    }
}
