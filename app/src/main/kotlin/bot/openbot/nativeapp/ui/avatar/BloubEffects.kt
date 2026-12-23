package bot.openbot.nativeapp.ui.avatar

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import kotlin.math.cos
import kotlin.math.sin

private val Badge = Color(0xff2585ff)
private val Gold = Color(0xffffcf59)
private val Alarm = Color(0xffff594c)

internal fun DrawScope.effects(state: BloubState, t: Float, side: Float, alpha: Float) {
    fun point(x: Float, y: Float) = Offset(side * x, side * y)
    fun line(a: Offset, b: Offset, color: Color = Color.White, width: Float = .035f) =
        drawLine(color, a, b, side * width, StrokeCap.Round, alpha = alpha)
    val beat = sin(Tau * t)
    val center = point(.5f, .5f)
    when (state) {
        // Thought bubbles rise into the free corner, clear of the head.
        BloubState.Thinking -> repeat(3) { i ->
            val pulse = sin(Tau * t * .7f - i * 1.1f)
            drawCircle(Color.White, side * (.022f + .012f * i + .006f * pulse), point(.79f + .065f*i, .21f - .07f*i - .008f*pulse),
                alpha * (.75f + .25f * pulse))
        }
        BloubState.Notify, BloubState.Waiting -> {
            val radius = side * (.096f + .016f * beat)
            val at = point(.8f, .17f)
            drawCircle(Color.White, radius + .022f * side, at, alpha)
            drawCircle(if (state == BloubState.Notify) Badge else Gold, radius, at, alpha)
        }
        BloubState.Alert, BloubState.Exclaim -> {
            val x = .8f + .025f * beat
            drawCircle(Alarm, side * .128f, point(x, .17f), alpha)
            line(point(x, .1f), point(x, .17f))
            drawCircle(Color.White, .021f * side, point(x, .23f), alpha)
        }
        BloubState.Sleep -> repeat(2) { i ->
            val rise = (t * .3f + .5f * i) % 1
            val a = point(.74f + .1f * rise, .2f - .15f * rise)
            val w = point(.05f + .05f * rise, 0f)
            val h = point(0f, .055f + .05f * rise)
            val fade = alpha * sin(rise * Tau / 2)
            fun stroke(from: Offset, to: Offset) = drawLine(Color.White, from, to, side * .024f, StrokeCap.Round, alpha = fade)
            stroke(a, a + w)
            stroke(a + w, a + h)
            stroke(a + h, a + h + w)
        }
        BloubState.Orbit, BloubState.Swirl -> {
            val orbit = state == BloubState.Orbit
            rotate(if (orbit) -20f else t * 150f, center) {
                val y = if (orbit) .17f else .45f
                val top = point(.03f, .5f - y)
                val bounds = Size(.94f * side, 2*y*side)
                repeat(2) { i ->
                    drawArc(if (i == 0) Gold else Color.White, 180f*i, if (orbit) 180f else 130f,
                        false, top, bounds, alpha, Stroke(.022f * side, cap = StrokeCap.Round))
                }
                if (orbit) drawCircle(Gold, .042f * side, center + point(.45f*cos(t*4), y*sin(t*4)), alpha)
            }
        }
        // Sparkles in the corners, where the body leaves room.
        BloubState.Happy -> repeat(6) { i ->
            val angle = Tau * (if (i < 3) -.155f + .03f * i else -.405f + .03f * (i - 3))
            val direction = point(cos(angle), sin(angle))
            val pulse = (t * 1.3f + (i % 3) * .2f) % 1
            val start = center + direction * (.5f + .06f * pulse)
            line(start, start + direction * .05f, if (i % 2 == 0) Gold else Color.White, .026f*sin(pulse*Tau/2) + .002f)
        }
        BloubState.Burst -> repeat(10) { i ->
            val angle = Tau * i / 10
            val direction = point(cos(angle), sin(angle))
            val pulse = (t + (i % 2) * .22f) % 1
            val start = center + direction * (.34f + .12f*pulse)
            line(start, start + direction * .06f, if (i % 2 == 0) Gold else Color.White, .03f*sin(pulse*Tau/2) + .002f)
        }
        BloubState.Comet -> repeat(3) { i ->
            val y = .45f + .1f * i + .04f * beat
            line(point(.09f + .06f*sin(t*8+i), y), point(.3f, y - .04f), if (i == 1) Gold else Color.White)
        }
        BloubState.Working -> rotate(90f*t, point(.81f, .15f)) {
            line(point(.81f, .06f), point(.81f, .24f), Gold)
            line(point(.72f, .15f), point(.9f, .15f), Gold)
        }
        else -> Unit
    }
}
