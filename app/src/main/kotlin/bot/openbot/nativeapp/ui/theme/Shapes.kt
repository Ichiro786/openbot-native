package bot.openbot.nativeapp.ui.theme

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath

/** The scalloped "cookie" outlines of Material 3 Expressive, drawn from a rounded star polygon. */
class CookieShape(private val points: Int, private val depth: Float) : Shape {
    private val polygon = RoundedPolygon.star(
        numVerticesPerRadius = points,
        innerRadius = 1f - depth * 2,
        rounding = CornerRounding(0.5f, 1f),
        innerRounding = CornerRounding(0.5f, 1f),
    )

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val path = polygon.toPath().asComposePath()
        val bounds = path.getBounds()
        val matrix = Matrix()
        matrix.translate(size.width / 2, size.height / 2)
        matrix.scale(size.width / bounds.width, size.height / bounds.height)
        matrix.translate(-bounds.center.x, -bounds.center.y)
        path.transform(matrix)
        return Outline.Generic(path)
    }
}

val Cookie9 = CookieShape(9, 0.055f)
val Cookie4 = CookieShape(4, 0.07f)
