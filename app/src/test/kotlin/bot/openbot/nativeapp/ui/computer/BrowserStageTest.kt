package bot.openbot.nativeapp.ui.computer

import androidx.compose.ui.geometry.Offset
import io.github.ichiro786.openbotnative.data.openbot.BrowserTab
import org.junit.Assert.*
import org.junit.Test

class BrowserStageTest {
    private fun near(a: Offset, b: Offset) { assertEquals(a.x, b.x, 0.01f); assertEquals(a.y, b.y, 0.01f) }

    @Test fun aPageThatFitsFillsTheBoxAndTouchesMapStraightThrough() {
        val g = StageGeometry(1080f, 1800f, 540f, 900f)
        assertEquals(1f, g.minZoom, 0.001f)
        near(Offset.Zero, g.topLeft(g.start(1f), 1f))
        near(Offset(0.5f, 0.25f), checkNotNull(g.toPage(Offset(540f, 450f), Offset.Zero, 1f)))
        near(Offset(0f, -50f), g.scroll(Offset(0f, 100f), 1f))
    }

    @Test fun aWidePageStillFillsAPortraitBoxFromItsLeftEdge() {
        val g = StageGeometry(1080f, 1800f, 1280f, 800f)
        val pan = g.start(1f)
        near(Offset.Zero, g.topLeft(pan, 1f))
        assertEquals(1800f, 800f * g.cover, 0.01f)
        assertTrue(1280f * g.cover > 1080f)
        // Pinching all the way out shows the whole page.
        assertEquals(1080f, 1280f * g.cover * g.minZoom, 0.1f)
        assertNull(g.toPage(Offset(540f, 10f), g.bounded(pan, g.minZoom), g.minZoom))
    }

    @Test fun panStopsAtTheEdgesAndZoomKeepsThePlaceUnderTheFingers() {
        val g = StageGeometry(1000f, 1000f, 1000f, 1000f)
        assertEquals(Offset.Zero, g.bounded(Offset(300f, 300f), 1f))
        assertEquals(Offset(500f, -500f), g.bounded(Offset(9000f, -9000f), 2f))
        val at = Offset(250f, 250f)
        val before = checkNotNull(g.toPage(at, Offset.Zero, 1f))
        near(before, checkNotNull(g.toPage(at, g.zoomed(at, Offset.Zero, Offset.Zero, 1f, 2f), 2f)))
    }

    @Test fun theTappedFieldStaysInViewAboveTheKeyboard() {
        val g = StageGeometry(1080f, 900f, 540f, 900f)
        val field = Offset(0.5f, 0.9f)
        val y = g.topLeft(g.centred(field, 1f), 1f).y + field.y * 900f * g.cover
        assertTrue(y in 0f..900f)
    }

    @Test fun theStatusLineAlwaysSaysWhatIsHappening() {
        val tab = BrowserTab("t", "YouTube", "https://www.youtube.com/")
        fun status(online: Boolean = true, doing: String? = null, tab: BrowserTab? = null, controlling: Boolean = false,
            asked: Boolean = false, previewOnly: Boolean = false, shown: Boolean = true) =
            browserStatus("Crown", online, doing, tab, controlling, false, asked, previewOnly, shown)
        assertEquals("Offline", status(online = false))
        assertEquals("Opening youtube.com…", status(doing = "Opening youtube.com…"))
        assertEquals("No page open", status())
        assertEquals("You're in control · youtube.com", status(tab = tab, controlling = true, asked = true))
        assertEquals("Crown needs you", status(tab = tab, asked = true))
        assertEquals("Connecting…", status(tab = tab, shown = false))
        assertEquals("Still pictures · youtube.com", status(tab = tab, previewOnly = true))
        assertEquals("View only · youtube.com", status(tab = tab))
    }
}
