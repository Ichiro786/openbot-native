package bot.openbot.nativeapp

import org.junit.Assert.assertEquals
import org.junit.Test
import bot.openbot.nativeapp.data.Workspace.TurnUpdate
import bot.openbot.nativeapp.data.turnPercent

class ShareAndTurnTest {
    @Test fun sparseEventsKeepMeasuredProgress() {
        val initial = TurnUpdate("Working", "Compile", 35)
        val thinking = TurnUpdate("Thinking").merge(initial)
        assertEquals(initial.copy(status = "Thinking"), thinking)
        val changed = TurnUpdate("Writing", "Test").merge(thinking)
        assertEquals(TurnUpdate("Working", "Test", 0), TurnUpdate("Working", percent = 0).merge(changed))
    }

    @Test fun turnBoundariesClearProgress() {
        val previous = TurnUpdate("Writing", "Compile", 35)
        for (status in listOf("Done", "Stopped")) {
            assertEquals(TurnUpdate(status), TurnUpdate(status).merge(previous))
        }
        assertEquals(TurnUpdate("Working"), TurnUpdate("Working").merge(previous, newTurn = true))
    }

    @Test fun progressRequiresValidCounts() {
        assertEquals(null, turnPercent(null, 3))
        assertEquals(null, turnPercent(0, 0))
        assertEquals(null, turnPercent(-1, 5))
        assertEquals(null, turnPercent(6, 5))
        assertEquals(0, turnPercent(0, 1))
        assertEquals(33, turnPercent(1, 3))
        assertEquals(100, turnPercent(Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test fun sharingReservesOneSlotWhenPinsFillTheLauncher() {
        assertEquals(0, shareLimit(0, 1))
        assertEquals(1, shareLimit(4, 6))
        assertEquals(4, shareLimit(6, 2))
        assertEquals(6, shareLimit(6, 0))
    }

    @Test fun chipsUseWholeWords() {
        assertEquals("Reply", turnChip("Needs you"))
        assertEquals("Search", turnChip("Searching the web"))
        assertEquals("Tool", turnChip("Using a tool"))
        assertEquals("Read", turnChip("Reading a page"))
        assertEquals("Stopped", turnChip("Stopped"))
    }
}
