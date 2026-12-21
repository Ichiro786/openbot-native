package bot.openbot.nativeapp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class HomeLayoutTest {
    @Test fun botIdsCannotAliasRoomKeys() {
        val ids = listOf("a", "room-a", "bot:room-a")
        val keys = ids.map { HomeLayout.botKey(it) } + "room-a"
        assertEquals(4, keys.distinct().size)
        assertEquals(ids, keys.mapNotNull { HomeLayout.botId(it) })
    }

    @Test fun withNothingSavedTheWorkspaceOrderStands() {
        assertEquals(listOf("a", "b", "room-r"), HomeLayout().arranged(listOf("a", "b", "room-r")))
    }

    @Test fun aSavedOrderHoldsAndNewEntriesComeFirst() {
        val layout = HomeLayout(order = listOf("room-r", "b", "a"))
        assertEquals(listOf("room-r", "b", "a"), layout.arranged(listOf("a", "b", "room-r")))
        assertEquals(listOf("c", "room-r", "a"), layout.arranged(listOf("a", "c", "room-r")), "a new bot shows on top; a gone one is skipped")
    }

    @Test fun movingOneGroupLeavesTheOtherWhereItWas() {
        val all = listOf("p1", "p2", "a", "b", "room-r")
        val pinnedMoved = HomeLayout().moved(all, listOf("p2", "p1"))
        assertEquals(listOf("p2", "p1", "a", "b", "room-r"), pinnedMoved.order)
        val chatsMoved = pinnedMoved.moved(all, listOf("room-r", "a", "b"))
        assertEquals(listOf("p2", "p1", "room-r", "a", "b"), chatsMoved.order)
        assertEquals(listOf("p2", "p1"), chatsMoved.arranged(listOf("p1", "p2")))
    }

    @Test fun aRoomThatIsGoneLosesItsPin() {
        val layout = HomeLayout(pinnedRooms = setOf("r", "gone")).moved(listOf("a", "room-r"), listOf("room-r", "a"))
        assertEquals(setOf("r"), layout.pinnedRooms)
        assertEquals(setOf("r", "s"), layout.pin("s", true).pinnedRooms)
        assertEquals(emptySet(), layout.pin("r", false).pinnedRooms)
    }
}
