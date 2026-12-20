package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.*
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

class OutboxTest {
    private fun item(n: Int) = Outgoing("bot", null, "t", "message $n", null, "send-$n", n.toLong())

    /** A workspace that keeps one message per sendId, as the real one does. */
    private class Workspace {
        val taken = linkedMapOf<String, String>()
        var dropAnswerOnce = mutableSetOf<String>()
        var down = false
        fun send(o: Outgoing) {
            if (down) throw HttpError(503, null, Power.Asleep)
            taken.putIfAbsent(o.sendId, o.text)
            if (dropAnswerOnce.remove(o.sendId)) throw IOException("the answer was lost")
        }
    }

    @Test fun sendsEachOnceInOrderAcrossLostAnswersAndSleep() = runBlocking<Unit> {
        val home = Workspace()
        val outbox = Outbox()
        (1..3).forEach { assertTrue(outbox.add(item(it))) }
        assertFalse(outbox.add(item(2)), "the same send isn't queued twice")
        home.down = true
        val reports = mutableListOf<Flushed>()
        assertFalse(outbox.flush({ home.send(it) }, { reports += it }))
        assertEquals(3, outbox.items.size, "nothing leaves while the home sleeps")
        home.down = false
        home.dropAnswerOnce += "send-2"
        assertFalse(outbox.flush({ home.send(it) }, { reports += it }))
        assertEquals(listOf("send-2", "send-3"), outbox.items.map { it.sendId }, "a send whose answer was lost stays at the front")
        assertTrue(outbox.flush({ home.send(it) }, { reports += it }))
        assertTrue(outbox.isEmpty)
        assertEquals(listOf("send-1", "send-2", "send-3"), home.taken.keys.toList(), "each message reached the workspace once, in order")
        assertEquals(listOf("send-1", "send-2", "send-3"), reports.filterIsInstance<Flushed.Sent>().map { it.item.sendId })
    }

    @Test fun aRefusalForGoodIsReportedAndSkipped() = runBlocking<Unit> {
        val outbox = Outbox(listOf(item(1), item(2)))
        val reports = mutableListOf<Flushed>()
        assertTrue(outbox.flush({ if (it.sendId == "send-1") throw HttpError(409, null) }, { reports += it }))
        assertIs<Flushed.Refused>(reports[0])
        assertIs<Flushed.Sent>(reports[1])
        assertFalse(Outbox.refusedForGood(HttpError(429, null)))
        assertFalse(Outbox.refusedForGood(HttpError(401, null)))
        assertFalse(Outbox.refusedForGood(HttpError(503, null)))
        assertFalse(Outbox.refusedForGood(IOException("timeout")))
    }

    @Test fun restartDuringSend() = runBlocking {
        val first = Outgoing("b", null, "t", "hi", null, "1", 0, followUp = "queue")
        val second = first.copy(sendId = "2")
        val box = Outbox(listOf(first))
        val job = launch(start = CoroutineStart.UNDISPATCHED) { box.flush({ awaitCancellation() }, {}) }
        box.add(second)
        val restarted = Outbox.decode(box.encode())
        job.cancelAndJoin()
        assertEquals(listOf(first, second), restarted.items)
        restarted.flush({ if (it == first) throw HttpError(400, null) }, {})
        val again = Outbox.decode(restarted.encode())
        assertEquals(listOf(first.copy(failed = true)), again.items)
        assertTrue(again.flush({ error("refused message resent") }, {}))
    }

    @Test fun survivesBeingWrittenDown() {
        val outbox = Outbox(listOf(item(1), item(2)))
        assertEquals(outbox.items, Outbox.decode(outbox.encode()).items)
        assertTrue(Outbox.decode("not json").isEmpty)
        assertTrue(Outbox.decode(null).isEmpty)
    }
}
