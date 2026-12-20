package bot.openbot.nativeapp.ui.avatar

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import bot.openbot.nativeapp.R

enum class PlushFace { Idle, Wide, Wink, Happy }

/** Decorative stills from OpenBot's plush-loader.tsx and primitives.css. See app/src/main/assets/licenses. */
@Composable
fun PlushMascot(face: PlushFace, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(1f)) {
        Image(painterResource(R.drawable.plush_body_lilac), null, Modifier.matchParentSize())
        for (left in listOf(true, false)) {
            val eye = if (left) R.drawable.plush_eye_left else R.drawable.plush_eye_right
            Image(painterResource(eye), null, Modifier.matchParentSize().graphicsLayer {
                transformOrigin = TransformOrigin(if (left) .356f else .644f, .481f)
                scaleX = if (face == PlushFace.Wide) 1.18f else 1f
                scaleY = when {
                    face == PlushFace.Happy -> .35f
                    face == PlushFace.Wink && left -> .1f
                    else -> scaleX
                }
                translationY = if (face == PlushFace.Happy) -.015f * size.height else 0f
            })
        }
    }
}
