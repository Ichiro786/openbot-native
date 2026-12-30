package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.data.openbot.ConnectionError
import bot.openbot.nativeapp.data.openbot.ConnectionFailure
import bot.openbot.nativeapp.protocol.Outgoing
import io.github.ichiro786.openbotnative.data.openbot.RpcFailure
import org.junit.Assert.*
import org.junit.Test

class DeliveryRulesTest {
    private fun item(id: String, thread: String = "AGENT:a") = Outgoing("a", null, thread, id, null, id, 0)

    @Test fun aTemporaryRefusalIsNotTheMessagesFault() {
        for (status in listOf(408, 425, 429, 500, 502, 503)) assertEquals(SendFailure.LATER, sendFailure(RpcFailure.Http(status)))
        for (status in listOf(400, 403, 404, 409, 413)) assertEquals(SendFailure.FINAL, sendFailure(RpcFailure.Http(status)))
        assertEquals(SendFailure.LATER, sendFailure(ConnectionFailure(ConnectionError.TIMEOUT)))
        assertEquals(SendFailure.LATER, sendFailure(ConnectionFailure(ConnectionError.RPC, "busy", retryable = true)))
        assertEquals(SendFailure.FINAL, sendFailure(ConnectionFailure(ConnectionError.RPC, "refused")))
        assertEquals(SendFailure.LINK, sendFailure(ConnectionFailure(ConnectionError.PEER)))
        assertEquals(SendFailure.FINAL, sendFailure(RpcFailure.Malformed()))
    }

    @Test fun aHeldMessageKeepsItsPlaceAndLetsOtherChatsPass() {
        val queue = Deliveries()
        val items = listOf(item("1"), item("2"), item("3", "AGENT:b"))
        assertEquals("1", queue.next(items, emptySet(), 0)?.sendId)
        assertTrue(queue.hold("1", 0, busy = false))
        assertEquals("3", queue.next(items, emptySet(), 0)?.sendId)
        assertNull("2 must not overtake 1", queue.next(items.take(2), emptySet(), 0))
        val wait = checkNotNull(queue.wait(0))
        assertTrue(wait in 1..3_000)
        assertEquals("1", queue.next(items, emptySet(), wait)?.sendId)
    }

    @Test fun aNewLinkSendsHeldMessagesAtOnce() {
        val queue = Deliveries()
        queue.hold("1", 0, busy = true)
        assertNull(queue.next(listOf(item("1")), emptySet(), 0))
        queue.release()
        assertEquals("1", queue.next(listOf(item("1")), emptySet(), 0)?.sendId)
    }

    @Test fun aFailedMessageDoesNotHoldTheChat() {
        assertEquals("2", Deliveries().next(listOf(item("1"), item("2")), setOf("1"), 0)?.sendId)
    }

    @Test fun thePersonIsAskedAfterManyRefusals() {
        val queue = Deliveries()
        var now = 0L
        var tries = 0
        while (queue.hold("1", now, busy = false)) {
            tries++
            now += checkNotNull(queue.wait(now))
        }
        assertTrue("$tries tries in ${now / 60_000} minutes", tries >= 8 && now in 5 * 60_000L..20 * 60_000L)
    }

    @Test fun refusalsNeverEndTheTriesAndBusyServersGetMinutes() {
        for (error in listOf(ConnectionError.AUTH, ConnectionError.PERMISSION_DENIED, ConnectionError.ACCESS_REMOVED))
            assertTrue(Reconnects().next(ConnectionFailure(error), false) in 4 * 60_000L..6 * 60_000L)
        val busy = Reconnects()
        repeat(6) { assertTrue(busy.next(ConnectionFailure(ConnectionError.RATE_LIMITED), false) in 60_000L..300_000L) }
        val plain = Reconnects()
        assertTrue(plain.next(ConnectionFailure(ConnectionError.PEER), false) < 1_500)
        repeat(8) { plain.next(ConnectionFailure(ConnectionError.PEER), false) }
        assertTrue(plain.next(ConnectionFailure(ConnectionError.PEER), false) <= 30_000)
        assertTrue("Slower in the background", plain.next(ConnectionFailure(ConnectionError.PEER), true) > 60_000)
        plain.reset()
        assertTrue(plain.next(ConnectionFailure(ConnectionError.PEER), false) < 1_500)
    }
}
