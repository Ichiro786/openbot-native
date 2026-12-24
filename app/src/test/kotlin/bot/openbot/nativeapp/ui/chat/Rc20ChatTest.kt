package bot.openbot.nativeapp.ui.chat

import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Delivered
import bot.openbot.nativeapp.data.accepted
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.ScrollAnchor
import bot.openbot.nativeapp.ui.common.BackMotion
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class Rc20ChatTest {
    private fun message(id: String, role: String, text: String, send: String? = null, pending: Boolean = false) =
        checkNotNull(Message.from(buildJsonObject {
            put("id", id); put("role", role); put("text", text); put("sendId", send); if (pending) put("pending", true)
        }))

    @Test fun anAcceptedMessageStaysUntilTheHostShowsIt() {
        val local = message("local-s1", "user", "Yo open browser", "s1", pending = true)
        val sent = Delivered("AGENT:crown", local.accepted(), setOf("m1"), at = 1_000)
        assertNull(sent.message.raw["pending"])
        assertEquals("s1", sent.message.sendId)
        // The receipt came back and the log has not caught up: rc19 dropped the bubble here and the chat jumped.
        assertFalse(sent.settled(listOf(message("m1", "user", "Yo open browser")), 1_200))
        assertFalse(sent.settled(listOf(message("m2", "bot", "Yo open browser")), 1_200))
        assertTrue(sent.settled(listOf(message("m2", "user", "Yo open browser", "s1")), 1_200))
        assertFalse(sent.settled(listOf(message("m3", "user", "Yo open browser", "s2")), 1_200))
        // Rooms do not echo the client's ID.
        assertTrue(sent.settled(listOf(message("m3", "user", "Yo open browser ")), 1_200))
        assertTrue(sent.settled(emptyList(), 1_000 + Delivered.PATIENCE))
    }

    @Test fun theAppsOwnScrollNeverUnpinsAndAFingerAlwaysDoes() {
        assertTrue(ScrollAnchor.nextPinned(true, userScrolling = false, firstVisibleIndex = 6, firstVisibleOffset = 20))
        assertFalse(ScrollAnchor.nextPinned(true, userScrolling = true, firstVisibleIndex = 1, firstVisibleOffset = 0))
        assertFalse(ScrollAnchor.nextPinned(false, userScrolling = false, firstVisibleIndex = 3, firstVisibleOffset = 0))
    }

    @Test fun messagesSlideOnlyToMakeRoomForThePersonsOwn() {
        assertTrue(messagesSlide(newestIsUser = true, liveText = false))
        assertFalse(messagesSlide(newestIsUser = true, liveText = true))
        assertFalse(messagesSlide(newestIsUser = false, liveText = false))
    }

    @Test fun theTranscriptClearsTheHeaderAndTheComposer() {
        assertEquals(116.dp, ChatInsets.top(header = 100.dp, statusBar = 40.dp))
        assertTrue(ChatInsets.top(header = 0.dp, statusBar = 40.dp) > 100.dp)
        assertEquals(148.dp, ChatInsets.bottom(140.dp))
        assertEquals(0.dp, ChatInsets.bottom(0.dp))
        assertTrue(ChatInsets.HeaderGap >= 12.dp && ChatInsets.Fade >= 24.dp)
    }

    @Test fun theButtonHasOneJobAtATime() {
        assertEquals(ComposerAction.Idle, composerAction(working = false, canSend = false, savingEdit = false))
        assertEquals(ComposerAction.Send, composerAction(working = false, canSend = true, savingEdit = false))
        assertEquals(ComposerAction.Stop, composerAction(working = true, canSend = false, savingEdit = false))
        assertEquals(ComposerAction.Send, composerAction(working = true, canSend = true, savingEdit = false))
        assertEquals(ComposerAction.Idle, composerAction(working = true, canSend = false, savingEdit = true))
    }

    @Test fun homesSearchBarWaitsForTheChatToLeaveItsPlace() {
        assertEquals(0f, BackMotion.floating(0f), 0f)
        assertEquals(0f, BackMotion.floating(0.6f), 0f)
        assertEquals(1f, BackMotion.floating(1f), 0f)
    }
}
