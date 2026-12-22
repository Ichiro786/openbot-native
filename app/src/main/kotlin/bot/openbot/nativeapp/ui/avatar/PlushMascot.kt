package bot.openbot.nativeapp.ui.avatar

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.unit.IntSize
import bot.openbot.nativeapp.R

enum class PlushFace { Idle, Wide, Wink, Happy }

// These three nodpi stills are identical across themes and configurations.
internal class PlushArt(resources: Resources) {
    val body = ImageBitmap.imageResource(resources, R.drawable.plush_body_lilac)
    val left = ImageBitmap.imageResource(resources, R.drawable.plush_eye_left)
    val right = ImageBitmap.imageResource(resources, R.drawable.plush_eye_right)
}

@Volatile private var cachedArt: PlushArt? = null
internal fun plushArt(resources: Resources): PlushArt = cachedArt ?: synchronized(PlushArt::class.java) {
    cachedArt ?: PlushArt(resources).also { cachedArt = it }
}

// Preserve the fur's highlights and shadows. Legacy body choices vary the tint strength.
internal fun plushFilter(body: String?, color: Color): ColorFilter {
    val strength = .55f + (Avatars.body(body).hashCode() and 255) / 1024f
    val matrix = ColorMatrix().apply {
        setToSaturation(0f)
        for (row in 0..2) {
            val channel = when (row) { 0 -> color.red; 1 -> color.green; else -> color.blue }
            this[row, 4] = (channel - .5f) * strength * 200f
        }
    }
    return ColorFilter.colorMatrix(matrix)
}

/** Decorative stills from OpenBot's plush-loader.tsx and primitives.css. See app/src/main/assets/licenses. */
@Composable
fun PlushMascot(face: PlushFace, modifier: Modifier = Modifier) {
    val art = plushArt(LocalResources.current)
    Canvas(modifier.aspectRatio(1f)) { drawPlush(art, face, null) }
}

@Composable
internal fun PlushMascot(face: PlushFace, modifier: Modifier, body: String?, color: Color, grid: Int, eyes: Color,
    preference: Float, pose: () -> Pose) {
    val art = plushArt(LocalResources.current)
    val resources = LocalResources.current
    val bloub = remember(body, color, resources) { Bloub.load(resources, body, color) }
    val filter = remember(body, color) { plushFilter(body, color) }
    Canvas(modifier) { drawPlush(art, face, filter, grid = grid, eyes = eyes, pose = pose(), bloub = bloub, preference = preference) }
}

internal fun DrawScope.drawPlush(
    art: PlushArt, face: PlushFace, filter: ColorFilter?, side: Float = size.minDimension,
    grid: Int = 16, eyes: Color = Color.White, pose: Pose = Rest, bloub: Bloub? = null, preference: Float = 1f,
) {
    if (side <= 0f) return
    val unit = side / grid
    val bounds = IntSize(side.toInt(), side.toInt())
    val foot = Offset(side / 2, side)
    val eyeColor = pose.eyeTint ?: eyes
    val eyeFilter = if (eyeColor == Color.White) null else ColorFilter.tint(eyeColor)
    val left = (size.width - side) / 2
    val top = (size.height - side) / 2
    if (bloub != null) {
        translate(left, top) { bloub.draw(drawContext.canvas.nativeCanvas, side, face, pose, grid, eyeColor, preference) }
        if (pose.mark == null) return
    }
    withTransform({
        translate(left + pose.dx * unit, top + pose.dy * unit)
        rotate(pose.tilt, foot)
        scale(1f / pose.squash, pose.squash, foot)
    }) {
        if (bloub == null) {
            drawImage(art.body, dstSize = bounds, alpha = pose.alpha, colorFilter = filter)
            for (i in 0..1) {
                val wide = if (face == PlushFace.Wide) 1.18f else 1f
                val height = when {
                    face == PlushFace.Happy -> .35f
                    face == PlushFace.Wink && i == 0 -> .1f
                    else -> wide
                }
                val pivot = Offset(side * (if (i == 0) .356f else .644f), side * .481f)
                withTransform({
                    translate(pose.eyeDx * unit, pose.eyeDy * unit - if (face == PlushFace.Happy) .015f * side else 0f)
                    scale(wide, height * pose.eyeOpen, pivot)
                }) {
                    drawImage(if (i == 0) art.left else art.right, dstSize = bounds, alpha = pose.alpha, colorFilter = eyeFilter)
                }
            }
        }
        pose.mark?.let { (at, tint) -> drawRect(tint, at * unit, Size(unit, unit), alpha = pose.markAlpha) }
    }
}
