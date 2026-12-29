package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.ui.chat.ReplyHandoff
import bot.openbot.nativeapp.ui.chat.RevealClock
import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class Rc22Test {
    private val fixture = checkNotNull(javaClass.getResourceAsStream("/rc22-team.json")).bufferedReader().use {
        Json.parseToJsonElement(it.readText()).jsonObject
    }
    private val chat = ChatKey(TargetKind.AGENT, "agent-1")
    private val delta = checkNotNull(parseConversationDelta(
        ((SyncCodec.decode(fixture.record("delta")) as Event).message as Other).payload.jsonObject
    ))
    private val replies = TeamReplies()

    private fun page(text: String, status: String, revision: Long): List<JsonObject> {
        val row = JsonObject(fixture.record("partial") + mapOf(
            "id" to JsonPrimitive(delta.messageId), "itemType" to JsonPrimitive("final_answer"),
            "status" to JsonPrimitive(status), "text" to JsonPrimitive(text)
        ))
        val meta = JsonObject(fixture.record("meta") + ("revision" to JsonPrimitive(revision)))
        val agent = Upsert(chat.id, "1", buildJsonObject { put("id", chat.id); put("name", "Agent") })
        val state = ServerState(
            collections = mapOf(SyncNames.AGENTS to mapOf(chat.id to agent)),
            chats = mapOf(chat to LogState(mapOf(delta.messageId!! to LogRow(delta.messageId, "1", row)), meta = meta))
        )
        val partial = mutableMapOf<String, JsonObject>()
        val home = state.home(live = partial)
        val working = if (state.working(chat.id)) setOf(chat.thread) else emptySet()
        replies.reconcile(state, working, partial)
        assertEquals(status == "streaming", working.isNotEmpty())
        return home.bots.single().rows("messages")
    }

    @Test fun replayAndLaggingPageNeverRewindOrDoubleTheFinalBubble() {
        assertTrue(page("", "streaming", 2).isEmpty())
        assertFalse(replies.append(delta.copy(publicThread = "detached")))
        assertTrue(replies.append(delta))
        assertFalse(replies.append(delta))
        assertTrue(replies.append(delta.copy(revision = 4, delta = " world")))
        assertTrue(page("Hello", "streaming", 3).isEmpty())
        assertEquals("Hello world", replies.snapshot()[chat.thread])
        assertEquals("Hello world", page("Hello world", "completed", 5).single().text("text"))
        assertTrue(replies.snapshot().isEmpty())
        assertFalse(replies.append(delta.copy(revision = 6)))
    }

    @Test fun equalRevisionPrefixAndRevokedAccessCannotBringBackOldText() {
        page("", "streaming", 2)
        assertTrue(replies.append(delta))
        page("Hel", "streaming", 3)
        assertEquals("Hello", replies.snapshot()[chat.thread])
        replies.reconcile(ServerState(unavailable = setOf(SyncNames.AGENTS)), emptySet(), emptyMap())
        assertTrue(replies.snapshot().isEmpty())
        assertFalse(replies.append(delta.copy(revision = 4)))
    }

    @Test fun questionPauseDoesNotRetireTheTurn() {
        page("", "streaming", 2)
        assertTrue(replies.append(delta))
        val state = ServerState(chats = mapOf(chat to LogState(meta = fixture.record("meta"))))
        replies.reconcile(state, emptySet(), emptyMap())
        assertTrue(replies.snapshot().isEmpty())
        assertTrue(replies.append(delta.copy(messageId = "after-answer", revision = 4)))
    }

    @Test fun networkReturnAfterLossCountsAsChangeButFirstAndDuplicateCallbacksDoNot() {
        val tracker = bot.openbot.nativeapp.NetworkChanges<String>()
        assertFalse(tracker.available("wifi"))
        assertFalse(tracker.available("wifi"))
        tracker.lost("wifi")
        assertTrue(tracker.available("cell"))
        tracker.lost("wifi")
        assertFalse(tracker.available("cell"))
        assertTrue(tracker.available("wifi"))
    }

    @Test fun distinctMessagesNeverConcatenateAndStopRejectsLateFrames() {
        assertTrue(replies.append(delta))
        assertTrue(replies.append(delta.copy(messageId = "next", revision = 4, delta = "Again")))
        assertEquals("Again", replies.snapshot()[chat.thread])
        replies.stop(chat.thread, delta.turnId)
        assertFalse(replies.append(delta.copy(revision = 5)))
        assertTrue(replies.append(delta.copy(turnId = "next-turn", revision = 6)))
        replies.reset()
        assertTrue(replies.snapshot().isEmpty())
    }

    @Test fun rejectedStopRetainsDeltasAndNeverClearsAnotherChatsNotice() {
        val stops = TurnStops()
        val thread = chat.thread
        assertTrue(replies.append(delta))
        val target = checkNotNull(stops.begin(thread, checkNotNull(delta.turnId)))
        assertNull(stops.begin(thread, target.id))
        assertTrue(replies.append(delta.copy(revision = 4, delta = " again")))
        assertTrue(replies.snapshot(stops).isEmpty())
        assertEquals(Turn.DONE, stops.notice(thread, Turn.WORKING))
        assertEquals(Turn.NEEDS, stops.notice(thread, Turn.NEEDS))
        assertEquals(Turn.WORKING, stops.notice("AGENT:two", Turn.WORKING))
        assertEquals(setOf("AGENT:two"), stops.visible(setOf(thread, "AGENT:two")))
        assertTrue(stops.reject(target))
        assertEquals("Hello again", replies.snapshot(stops)[thread])
        assertEquals(Turn.WORKING, stops.notice(thread, Turn.WORKING))
    }

    @Test fun oldStopCannotSuppressOrCancelTheNextTurn() {
        val stops = TurnStops()
        val first = checkNotNull(stops.begin(chat.thread, "old"))
        stops.reconcile(ServerState(chats = mapOf(chat to LogState(meta = fixture.record("meta")))))
        assertFalse(stops.hides(chat.thread, "old"))
        assertTrue(replies.append(delta))
        replies.stop(chat.thread, "old")
        assertEquals("Hello", replies.snapshot(stops)[chat.thread])
        val second = checkNotNull(stops.begin(chat.thread, checkNotNull(delta.turnId)))
        assertFalse(stops.reject(first))
        assertTrue(stops.hides(chat.thread, second.id))
        stops.reset()
        assertFalse(stops.hides(chat.thread, second.id))
    }

    @Test fun leadingMentionOnlyRoutesToAnUnambiguousMember() = runTest {
        val members = mapOf("agent-1" to "Nova", "agent-2" to "Nova Lee")
        assertEquals("agent-2", channelRecipient("@Nova Lee hello", members))
        assertNull(channelRecipient("Help @Nova", members))
        assertNull(channelRecipient("@Nova", members + ("agent-3" to "Nova")))
        assertNull(channelRecipient("@everyone", members))
        val expected = fixture.record("channel")
        val rpc = OpenBotRpc { _, payload, _ ->
            assertEquals(expected, payload.jsonObject.record("body"))
            Json.parseToJsonElement("""{"status":200,"body":{"id":"room"}}""")
        }
        val text = expected.string("text")
        Sends().send(rpc, ChatKey(TargetKind.CHANNEL, "room"), text, "send-1", null,
            recipient = channelRecipient(text, members))
    }

    @Test fun queuedDeliveryIsShownOnceAndActionsMatchHostCodecs() = runTest {
        val queued = fixture.record("queued")
        val agent = Upsert(chat.id, "1", buildJsonObject { put("id", chat.id); put("name", "Agent") })
        val state = ServerState(
            collections = mapOf(SyncNames.AGENTS to mapOf(chat.id to agent)),
            chats = mapOf(chat to LogState(mapOf("steer" to LogRow("steer", "1", queued))))
        )
        val rows = state.home().bots.single().rows("messages").map {
            checkNotNull(bot.openbot.nativeapp.protocol.Message.from(it))
        }
        assertTrue(bot.openbot.nativeapp.ui.chat.timeline(rows).isEmpty())
        val waiting = queuedDeliveries(rows, "turn-1").single()
        val rpc = OpenBotRpc { _, payload, _ ->
            val path = payload.jsonObject.string("path")
            assertTrue(path.startsWith("/v1/agents/agent-1/queue/"))
            assertEquals(fixture.record(path.substringAfterLast('/')), payload.jsonObject.record("body"))
            Json.parseToJsonElement("""{"status":204,"body":{}}""")
        }
        rpc.queueCommand(chat.id, waiting.queueId, true, waiting.expectedTurn)
        rpc.queueCommand(chat.id, waiting.queueId, false, null)
        assertTrue(runCatching { rpc.queueCommand(chat.id, waiting.queueId, true, null) }.isFailure)
    }

    @Test fun realCalendarGapsRouteOnlyToTheOwner() {
        val body = fixture.record("calendar")
        val window = routineWindow(body, java.time.Instant.parse("2026-12-24T10:00:00Z").toEpochMilli())
        assertEquals(chat.thread, window.recent.single().thread)
        assertEquals("Daily · Failed", window.recent.single().name)
        assertEquals(java.time.Instant.parse("2026-12-25T09:00:00Z").toEpochMilli(), window.upcoming.single().time)
        assertTrue(routineWindow(JsonObject(body - "routines"), 0).recent.isEmpty())
        assertThrows(RpcFailure.Malformed::class.java) {
            routineWindow(JsonObject(body + ("tooLarge" to JsonPrimitive(true))), 0)
        }
    }

    @Test fun memoryReceiptIsSystemOnlyAndListsWhatChanged() {
        val row = fixture.record("memory")
        val receipt = checkNotNull(row.memoryReceipt())
        assertEquals("1 saved · 1 updated", receipt.text("detail"))
        assertEquals(setOf("kind", "detail", "changes"), receipt.keys)
        assertEquals(listOf("saved", "updated"), receipt.rows("changes").map { it.text("action") })
        assertNull(JsonObject(row + ("author" to JsonPrimitive("assistant"))).memoryReceipt())
        assertNull(JsonObject(row + ("status" to JsonPrimitive("streaming"))).memoryReceipt())
        assertNull(JsonObject(row - "memoryChanges").memoryReceipt())
    }

    @Test fun handoffSurvivesEmptyTypingPlaceholderAndIgnoresUnrelatedText() {
        val handoff = ReplyHandoff()
        handoff.shown("Hello")
        handoff.shown("")
        assertEquals(5, handoff.take("Hello world"))
        assertEquals(0, handoff.take("Hello again"))
        handoff.shown("Unrelated")
        assertEquals(0, handoff.take("New"))
    }

    @Test fun highRefreshClockKeepsFractionalProgressAcrossBursts() {
        for (hz in listOf(90, 120)) {
            val clock = RevealClock(0)
            var visible = 0
            var emits = 0
            var target = ""
            for (frame in 1..hz) {
                if (frame % 3 == 1) target += "word123 "
                val shown = clock.advance(target, frame * (1_000_000_000L / hz))
                assertTrue(shown >= visible)
                if (shown > visible) emits++
                visible = shown
            }
            println("hz=$hz shown=$visible emits=$emits target=${target.length}")
            assertTrue(target.length - visible < 40)
            assertTrue(emits <= 42)
        }
    }

    @Test fun mandatoryInlineMetaNeedsOneSubscriptionAndSupportsCompressedEvents() = runTest {
        val sync = LiveSync(ServerKey("user", "server"))
        val writes = mutableListOf<SyncFrame>()
        val rpc = OpenBotRpc { _, _, _ -> error("inline") }
        val host = buildJsonObject { put("status", 200); put("body", fixture.record("compatibility")) }
        sync.authenticated(rpc, host) { writes += it }
        assertEquals("0.95.0", sync.hostVersion)
        val summary = IntegrationSession(rpc, sync.offeredFeatures, sync.absentCapabilities,
            hostVersion = sync.hostVersion).diagnostics(null, false, null)
        assertTrue("Team 10" in summary)
        assertTrue("Firebase not configured" in summary)
        assertTrue("Routine calendar · Available" in summary)
        assertTrue("sign-in-relay-deep-link-v1" in sync.offeredFeatures)
        assertFalse("https://" in summary)
        writes.clear()
        sync.open(chat)
        sync.open(chat)
        assertTrue((writes.single() as Control).message is LogSubscribe)
        assertTrue("frame-deflate-v1" in capabilities)
        assertTrue("conversation-delta-item-type-v1" in capabilities)
    }
}
