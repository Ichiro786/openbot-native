package io.github.ichiro786.openbotnative.protocol.openbot

import bot.openbot.nativeapp.protocol.openbot.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SyncCodecTest {
    @Test fun framesRoundTrip() {
        val row = LogRow("k", "1", JsonPrimitive("private"))
        val refs = listOf(Reference("r", JsonNull))
        val log = "agent-messages.v1:a"
        val controls = listOf(Subscribe("future.v9:A_b", listOf(KeyVersion("k", "v")), true),
            Unsubscribe(log), Barrier("id"), LogSubscribe(log, null, 200), Older(log, "p", "private", 1), SnapshotRequest,
            TeamTyping(null, true), DirectTyping("a", false), WorkflowSpot(null, null, null))
        val events = listOf(Changes("agents.v1", listOf(Upsert("a", "v", JsonNull)), listOf("b"), false),
            Barrier("id"), Unavailable("queue.v1:a"),
            LogChanges(log, listOf(row), listOf("d"), "private", true, null, true, refs, JsonObject(emptyMap())),
            Page(log, "p", listOf(row), "private", false, refs), Other(JsonPrimitive("private")))
        for (frame in controls.map(::Control) + events.map { Event(1, it) } + listOf(Ack(0), Reset(5))) {
            assertEquals(frame, SyncCodec.decode(SyncCodec.encode(frame)))
            assertFalse(frame.toString().contains("private"))
        }
        assertEquals(Subscribe("a", emptyList()), (SyncCodec.decode(
            """{"version":2,"type":"event-control","control":{"type":"sync-subscribe","collection":"a","have":[],"extra":1}}"""
        ) as Control).message)
    }

    @Test fun rejectsInvalidAndOversize() {
        val long = "x".repeat(129)
        for (message in listOf(Unsubscribe("A"), Unsubscribe("a:"), Unsubscribe("a:$long"),
            Unsubscribe("x".repeat(65)), Barrier("bad.id"), Barrier("x".repeat(65)),
            Subscribe("a", listOf(KeyVersion("", "v"))), Subscribe("a", listOf(KeyVersion("k", "x".repeat(33)))),
            Subscribe("a", List(2001){ KeyVersion("k", "v") }), LogSubscribe("a", "", 200),
            Older("a", "p", "c", 0), LogSubscribe("a", null, 201), LogSubscribe("a", "x".repeat(1025), 1)))
            assertThrows(ProtocolError::class.java) { SyncCodec.encode(Control(message)) }
        for (payload in listOf(
            """{"type":"sync-changes","collection":"a","upserts":[{"key":"private","version":"v"}],"deletes":[],"synced":true}""",
            """{"type":"sync-log-page","log":"a","id":"p","rows":[],"done":"true"}""",
            """{"type":"sync-log-changes","log":"a","rows":[],"deletes":[],"cursor":"a","reset":true,"synced":true,"meta":null}""",
            """{"type":"runtime-snapshot","snapshot":{}}""")) {
            val failure = assertThrows(ProtocolError::class.java) {
                SyncCodec.decode("""{"version":2,"type":"event","sequence":1,"payload":$payload}""")
            }
            assertFalse(failure.toString().contains("private"))
        }
        val huge = buildJsonObject { put("k", "ü".repeat(524288)) }
        assertThrows(ProtocolError::class.java) {
            SyncCodec.encode(Event(1, LogChanges("a", emptyList(), emptyList(), "a", false, null, true, meta=huge)))
        }
    }

    @Test fun snapshotAndEventBounds() {
        val snapshot = """{"bots":[],"activeTurns":[],"work":[],"latestMessages":[],"attentionComplete":true,
            "pendingPrompts":[],"pendingApprovals":[],"pendingBrowserTakeovers":[],"failedTurns":[]}"""
        fun decode(body: String) = SyncCodec.decode(
            """{"version":2,"type":"event","sequence":1,"payload":{"type":"runtime-snapshot","snapshot":$body}}"""
        )
        assertEquals(RuntimeSnapshot(Json.parseToJsonElement(snapshot).jsonObject), (decode(snapshot) as Event).message)
        assertThrows(ProtocolError::class.java) { decode(snapshot.replaceFirst("[]", """[{"id":"x"}]""")) }
        assertThrows(ProtocolError::class.java) { decode(snapshot.replace("Prompts\":[]", "Prompts\":[{}]")) }
        for (value in listOf("1e999", "[".repeat(33) + "0" + "]".repeat(33), List(10001) { 0 }.toString()))
            assertThrows(ProtocolError::class.java) {
                SyncCodec.decode("""{"version":2,"type":"event","sequence":1,"payload":$value}""")
            }
    }
}
