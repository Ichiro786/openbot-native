package bot.openbot.nativeapp.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import bot.openbot.nativeapp.ui.theme.LocalOpenBot

/** The Material 3 Expressive loading indicator: a shape that morphs between a soft cookie and a rounded star while it turns. */
@Composable
fun LoadingIndicator(modifier: Modifier = Modifier.size(48.dp), color: Color = MaterialTheme.colorScheme.primary) {
    val morph = remember {
        Morph(
            RoundedPolygon.star(9, innerRadius = 0.86f, rounding = CornerRounding(0.4f, 1f), innerRounding = CornerRounding(0.4f, 1f)),
            RoundedPolygon.star(5, innerRadius = 0.62f, rounding = CornerRounding(0.3f, 1f), innerRounding = CornerRounding(0.3f, 1f)),
        )
    }
    val still = LocalOpenBot.current.reducedMotion
    val transition = rememberInfiniteTransition(label = "loader")
    val progress = transition.animateFloat(0f, 1f, infiniteRepeatable(tween(650), RepeatMode.Reverse), label = "morph")
    val turn = transition.animateFloat(0f, 360f, infiniteRepeatable(tween(1300, easing = LinearEasing)), label = "turn")
    val androidPath = remember { android.graphics.Path() }
    val composePath = remember(androidPath) { androidPath.asComposePath() }
    val matrix = remember { Matrix() }
    Canvas(modifier.semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
        androidPath.rewind()
        morph.toPath(if (still) 0.5f else progress.value, androidPath)
        matrix.reset()
        matrix.translate(size.width / 2, size.height / 2)
        matrix.scale(size.minDimension * 0.42f, size.minDimension * 0.42f)
        composePath.transform(matrix)
        rotate(if (still) 0f else turn.value) { drawPath(composePath, color) }
    }
}
