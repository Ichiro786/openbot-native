package bot.openbot.nativeapp.ui.common

import org.junit.Assert.assertEquals
import org.junit.Test

class DragColumnTest {
    private val heights = listOf(100, 60, 100, 40)

    @Test fun aRowLandsOncePastHalfOfItsNeighbour() {
        assertEquals(0, dropIndex(0, 29f, heights))
        assertEquals(1, dropIndex(0, 31f, heights))
        assertEquals(2, dropIndex(0, 60f + 51f, heights))
        assertEquals(3, dropIndex(0, 10_000f, heights))
    }

    @Test fun upwardsToo() {
        assertEquals(3, dropIndex(3, -49f, heights))
        assertEquals(2, dropIndex(3, -51f, heights))
        assertEquals(0, dropIndex(3, -10_000f, heights))
    }
}
