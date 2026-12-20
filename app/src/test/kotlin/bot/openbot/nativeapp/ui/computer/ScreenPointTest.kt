package bot.openbot.nativeapp.ui.computer

import androidx.compose.ui.geometry.Offset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenPointTest {
    @Test fun jitterStaysInsideSlopAndScrollStartsWithOnlyTheExcess() {
        val down = Offset(20f, 30f)
        for (x in listOf(24f, 16f, 24f, 16f, 20f)) {
            assertEquals(Offset.Zero, pastSlop(down, Offset(x, 30f), 5f))
        }
        near(Offset(3f, 4f), pastSlop(down, Offset(26f, 38f), 5f))
    }

    private fun near(expected: Offset, actual: Offset?) {
        assertEquals(expected.x, actual!!.x, 0.001f); assertEquals(expected.y, actual.y, 0.001f)
    }

    @Test fun letterboxedCentreAndCorner() {
        // A 1600x900 screen in a 400x400 box: shown 400x225, 87.5 above and below.
        near(Offset(0.5f, 0.5f), screenPoint(Offset(200f, 200f), 400f, 400f, 1600, 900, 1f, Offset.Zero))
        near(Offset(0f, 0f), screenPoint(Offset(0f, 87.5f), 400f, 400f, 1600, 900, 1f, Offset.Zero))
        assertNull(screenPoint(Offset(200f, 40f), 400f, 400f, 1600, 900, 1f, Offset.Zero))
    }

    @Test fun zoomAndPanAreUndone() {
        // Zoomed 2x about the centre: a tap 100 px right of centre is 50 px right on the unzoomed picture.
        near(Offset(0.625f, 0.5f), screenPoint(Offset(300f, 200f), 400f, 400f, 1600, 900, 2f, Offset.Zero))
        // Panned 100 px right: the centre of the box now shows what was 50 px left of centre.
        near(Offset(0.375f, 0.5f), screenPoint(Offset(200f, 200f), 400f, 400f, 1600, 900, 2f, Offset(100f, 0f)))
    }
}
