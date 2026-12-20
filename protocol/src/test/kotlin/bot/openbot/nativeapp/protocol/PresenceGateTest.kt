package bot.openbot.nativeapp.protocol

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PresenceGateTest {
    @Test fun firstPingIsDue() = assertTrue(PresenceGate().due(null, 0))

    @Test fun samePlaceIsThrottled() {
        val gate = PresenceGate()
        assertTrue(gate.due("t1", 1_000))
        assertFalse(gate.due("t1", 30_000))
        assertTrue(gate.due("t1", 1_000 + PresenceGate.EVERY_MS))
    }

    @Test fun openingAnotherChatPingsAtOnce() {
        val gate = PresenceGate()
        assertTrue(gate.due(null, 0))
        assertTrue(gate.due("t1", 10))
        assertTrue(gate.due("t2", 20))
        assertFalse(gate.due("t2", 30))
    }
}
