package bot.openbot.nativeapp.ui.avatar

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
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

/** Decorative stills from OpenBot's plush-loader.tsx and primitives.css. See app/src/main/assets/licenses. */
@Composable
fun PlushMascot(face: PlushFace, modifier: Modifier = Modifier) {
    val art = plushArt(LocalResources.current)
    Canvas(modifier.aspectRatio(1f)) {
        drawImage(art.body, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
        for (i in 0..1) {
            val wide = if (face == PlushFace.Wide) 1.18f else 1f
            val height = when {
                face == PlushFace.Happy -> .35f
                face == PlushFace.Wink && i == 0 -> .1f
                else -> wide
            }
            val pivot = Offset(size.width * if (i == 0) .356f else size.width * .644f, size.height * .481f)
            withTransform({ scale(wide, height, pivot) }) {
                drawImage(if (i == 0) art.left else art.right, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            }
        }
    }
}
