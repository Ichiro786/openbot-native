package bot.openbot.nativeapp.ui.home

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.IntOffset
import bot.openbot.nativeapp.ui.common.menuPosition
import org.junit.Assert.assertEquals
import org.junit.Test

class Rc5HomeTest {
    @Test fun aPressNearTheBottomOpensAboveTheFinger() {
        val anchor = Rect(286f, 580f, 286f, 580f)
        assertEquals(IntOffset(86, 374), menuPosition(anchor, 320, 640, 200, 200, 12f, 6f, false))
    }

    @Test fun aPressAtTheLeftEdgeClampsInsideTheWindow() {
        val anchor = Rect(0f, 100f, 0f, 100f)
        assertEquals(IntOffset(12, 106), menuPosition(anchor, 320, 640, 200, 200, 12f, 6f, false))
    }

    @Test fun swipesUsePhysicalDirectionAcrossLayouts() {
        assertEquals(BotSwipe.Delete, botSwipe(fromStart = false, rtl = false))
        assertEquals(BotSwipe.Archive, botSwipe(fromStart = true, rtl = false))
        assertEquals(BotSwipe.Delete, botSwipe(fromStart = true, rtl = true))
    }

    @Test fun homeFacesFitTheirContainersAtReferenceSizes() {
        assertEquals(72, PinnedBotFace.value.toInt())
        assertEquals(84, PinnedCardFace.value.toInt())
        assertEquals(56, RowBotFace.value.toInt())
    }
}
