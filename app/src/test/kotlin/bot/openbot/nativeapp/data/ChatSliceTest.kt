package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.protocol.Snapshot
import bot.openbot.nativeapp.protocol.WireJson
import bot.openbot.nativeapp.ui.chat.ChatOpenCostTest
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatSliceTest {
    @Test fun coldThreadWaitsForItsOwner() {
        val target = bot.openbot.nativeapp.OpenTarget(threadId = "t1")
        assertEquals(null, target.resolve(WorkspaceState()))
        assertEquals(null, target.resolve(WorkspaceState(loaded = true)))
        val snapshot = WorkspaceState(loaded = true, bots = workspace().bots)
        assertEquals("bot1", target.resolve(snapshot)?.botId)
    }

    private fun workspace() = Snapshot.from(WireJson.parseToJsonElement(ChatOpenCostTest.workspaceJson(bots = 4, messages = 6)).jsonObject)

    @Test fun aChatIgnoresOtherBotsChanges() {
        val snap = workspace()
        val base = WorkspaceState(loaded = true, bots = snap.bots, working = setOf("t0"))
        val slice = base.forChat("bot1", null)
        assertEquals(listOf("bot1"), slice.bots.map { it.id })
        assertTrue(slice.working.isEmpty())
        // Another bot starts working and is renamed: the open chat's slice is unchanged, so it doesn't recompose.
        val busier = base.copy(working = setOf("t0", "t2"), bots = base.bots.map { if (it.id == "bot2") it.copy(name = "Renamed") else it })
        assertEquals(slice, busier.forChat("bot1", null))
        // Its own thread working does change it.
        assertEquals(setOf("t1"), base.copy(working = setOf("t1")).forChat("bot1", null).working)
    }

    @Test fun reconnectKeepsUnchangedMessagesAndLists() {
        val first = workspace().bots.first().messages!!
        val again = workspace().bots.first().messages!!
        assertNotSame(first, again)
        assertSame("an identical transcript keeps its list, so remember(messages) holds", first, reuseMessages(first, again))
        val grown = again + again.last().copy(id = "new")
        val merged = reuseMessages(first, grown)!!
        assertSame(first[0], merged[0])
        assertEquals("new", merged.last().id)
        val edited = again.mapIndexed { i, m -> if (i == 2) m.copy(text = "edited") else m }
        val kept = reuseMessages(first, edited)!!
        assertSame(first[1], kept[1]); assertEquals("edited", kept[2].text)
    }

    private fun msg(id: String, sendId: String? = null) = bot.openbot.nativeapp.protocol.Message(
        id = id, role = if (sendId != null) "user" else "bot", kind = "text", at = 1L, text = id,
        parentId = null, sendId = sendId, from = null, tool = null, card = null,
        attachments = emptyList(), raw = kotlinx.serialization.json.JsonObject(emptyMap()),
    )

    @Test fun reconcileTranscriptKeepsOlderHistoryStreamedTailAndLocalSends() {
        val m1 = msg("m1"); val m2 = msg("m2"); val m3 = msg("m3"); val m4 = msg("m4")
        val localPending = msg("local-s1", sendId = "s1")
        val localConfirmed = msg("m5", sendId = "s1")

        // Loaded older [m1, m2] + m3 + newly streamed m4 + pending local-s1 while async snapshot [m2, m3] was in flight
        val previous = listOf(m1, m2, m3, m4, localPending)
        val reconciled = reconcileTranscript(
            previous,
            previousHasMore = true,
            incoming = listOf(m2, m3),
            incomingHasMore = false,
            heldAtStartIds = setOf("m1", "m2", "m3"),
        )
        assertEquals(listOf("m1", "m2", "m3", "m4", "local-s1"), reconciled.messages?.map { it.id })
        assertTrue(reconciled.hasMore)

        // Authoritative frame (heldAtStartIds == null) does NOT resurrect remotely truncated/deleted tail [m3, m4]
        val truncated = reconcileTranscript(previous, previousHasMore = true, incoming = listOf(m2), incomingHasMore = false)
        assertEquals(listOf("m1", "m2", "local-s1"), truncated.messages?.map { it.id })
        assertTrue(truncated.hasMore)

        // Incoming confirms local-s1 with canonical m5 and adds m6: no duplicate local-s1
        val confirmed = reconcileTranscript(listOf(m2, m3, localPending), previousHasMore = false, incoming = listOf(m2, m3, localConfirmed, msg("m6")), incomingHasMore = false)
        assertEquals(listOf("m2", "m3", "m5", "m6"), confirmed.messages?.map { it.id })

        // Empty incoming preserves pending local sends and discards stale non-local messages
        val cleared = reconcileTranscript(listOf(m1, m2, localPending), previousHasMore = true, incoming = emptyList(), incomingHasMore = false)
        assertEquals(listOf("local-s1"), cleared.messages?.map { it.id })

        // Edited/branched tail replaces old [m3, m4] when incoming ends with new reply m3b
        val branched = reconcileTranscript(listOf(m1, m2, m3, m4), previousHasMore = true, incoming = listOf(m2, msg("m3b")), incomingHasMore = false)
        assertEquals(listOf("m1", "m2", "m3b"), branched.messages?.map { it.id })

        // Partial frame omitting messages preserves previous transcript & hasMore; same list reference keeps fast path
        val omitted = reconcileTranscript(listOf(m1, m2), previousHasMore = true, incoming = null, incomingHasMore = false)
        assertEquals(listOf("m1", "m2"), omitted.messages?.map { it.id })
        assertTrue(omitted.hasMore)
        val sameList = listOf(m1, m2)
        val fastPath = reconcileTranscript(sameList, previousHasMore = true, incoming = sameList, incomingHasMore = false)
        assertSame(sameList, fastPath.messages)
        assertEquals(false, fastPath.hasMore)

        // Patch for an unloaded older message does not append it to the bottom of the transcript
        val patchedUnloaded = mergeTranscriptMessage(listOf(m2, m3), msg("m0"), patch = true)
        assertEquals(listOf("m2", "m3"), patchedUnloaded?.map { it.id })
    }
}
