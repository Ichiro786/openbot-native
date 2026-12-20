package bot.openbot.nativeapp.ui.common

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class RowAnchorsTest {
    private val anchors = RowAnchors()
    private val key = chatBoundsKey("nick", null)
    private val card = RowAnchors.Target(BackMotion.Row(10f, 50f, 200f, 168f, 32f), Color.Blue)
    private val row = RowAnchors.Target(BackMotion.Row(0f, 400f, 360f, 72f, 0f), Color.Black)

    @Test fun botAndRoomWithSameIdHaveDistinctTargets() {
        assertEquals("chat/bot/nick", key)
        assertEquals("chat/room/nick", chatBoundsKey(null, "nick"))
    }

    @Test fun largestVisibleThenLatestWinsAndDisposalOnlyRemovesItsOwner() {
        var area = 0f
        val first = anchors.register(key) { RowAnchors.Measurement(card, 100f) }
        val second = anchors.register(key) { RowAnchors.Measurement(row, area) }
        assertEquals(card, anchors.target(key))
        area = 99f
        assertEquals(card, anchors.target(key))
        area = 100f
        assertEquals(row, anchors.target(key))
        second()
        assertEquals(card, anchors.target(key))
        first()
        assertEquals(card, anchors.target(key))
    }

    @Test fun onlyKnownOffscreenRowsGetAnEstimatedEndpoint() {
        anchors.updateKeys(listOf("above", key, "below"))
        anchors.register(key) { RowAnchors.Measurement(row, 100f) }
        fun edge(id: String) = anchors.edge(id, 400f, 800f, 72f, Color.Black)
        assertEquals(0f, edge("above")!!.row.y, 0f)
        assertEquals(728f, edge("below")!!.row.y, 0f)
        assertEquals(null, edge("missing"))
    }

    @Test fun cachedOriginSurvivesUnplacedReplacementThenFollowsLiveRow() {
        val dispose = anchors.register(key) { RowAnchors.Measurement(card, 1f) }
        assertEquals(card, anchors.target(key))
        var live: RowAnchors.Measurement? = null
        anchors.register(key) { live }
        dispose()
        assertEquals(card, anchors.target(key))
        live = RowAnchors.Measurement(row, 0f)
        assertEquals(row, anchors.target(key))
    }
}
