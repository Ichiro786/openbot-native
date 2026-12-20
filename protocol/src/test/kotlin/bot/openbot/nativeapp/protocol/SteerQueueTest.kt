package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class SteerQueueTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text).jsonObject

    @Test fun frameCarriesWholeQueues() {
        val frame = Frame.parse(json("""{"kind":"bot.queued","queues":{"t1":[{"queueId":"q1","text":"also check the tests","why":"Waits for the reply"}],"t2":[]}}"""))
        assertIs<Frame.Queued>(frame)
        assertEquals(listOf(QueuedItem("q1", "also check the tests", "Waits for the reply")), frame.queues["t1"])
        assertTrue("t2" !in frame.queues)
    }

    @Test fun snapshotReadsQueues() {
        val snap = Snapshot.from(json("""{"bots":[],"groups":[],"sections":[],"botQueuedMessages":{"t9":[{"queueId":"q2","text":"x"},{"text":"no id"}]}}"""))
        assertEquals(listOf(QueuedItem("q2", "x", null)), snap.queued["t9"])
    }

    @Test fun outboxKeepsFollowUpAndReadsOldItems() {
        val box = Outbox(listOf(Outgoing("b", null, "t", "hi", null, "s1", 1, followUp = FollowUp.STEER)))
        assertEquals(FollowUp.STEER, Outbox.decode(box.encode()).items.single().followUp)
        val old = Outbox.decode("""[{"botId":"b","roomId":null,"threadId":"t","text":"hi","replyToId":null,"sendId":"s2","at":1}]""")
        assertEquals(null, old.items.single().followUp)
    }
}
