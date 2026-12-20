package bot.openbot.nativeapp.data

import androidx.compose.ui.text.input.TextFieldValue
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.ui.chat.ComposerState
import bot.openbot.nativeapp.ui.chat.uploadErrorMessage
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamGuardAndComposerTest {

    private fun assistantMessage(id: String, text: String) = Message(
        id = id,
        role = "bot",
        kind = "text",
        at = 1_000L,
        text = text,
        parentId = null,
        sendId = null,
        from = null,
        tool = null,
        card = null,
        attachments = emptyList(),
        raw = JsonObject(emptyMap()),
    )

    @Test
    fun completedTurnNeverReentersLiveStreamingOnSseReplay() {
        val guard = StreamGuard()
        assertTrue(guard.onTurnStarted("t1", "turn-1"))
        assertTrue(guard.onContentDelta("t1", "turn-1", "m1", "Hello ", isWorking = true))
        assertEquals("Hello ", guard.liveSnapshot()["t1"])
        assertTrue(guard.onContentDelta("t1", "turn-1", "m1", "world", isWorking = true))
        assertEquals("Hello world", guard.liveSnapshot()["t1"])

        guard.onTurnEnded("t1", "turn-1")
        assertTrue(guard.onMessageAdded("t1", assistantMessage("m1", "Hello world"), patch = false))
        assertTrue(guard.liveSnapshot().isEmpty())

        // Simulated SSE reconnect replaying the same completed turn & deltas
        assertFalse(guard.onTurnStarted("t1", "turn-1"))
        assertFalse(guard.onContentDelta("t1", "turn-1", "m1", "Hello ", isWorking = false))
        assertFalse(guard.onContentDelta("t1", null, "m1", "Hello ", isWorking = false))
        assertTrue(guard.liveSnapshot().isEmpty())

        // A genuinely new turn streams normally
        assertTrue(guard.onTurnStarted("t1", "turn-2"))
        assertTrue(guard.onContentDelta("t1", "turn-2", "m2", "Next reply", isWorking = true))
        assertEquals("Next reply", guard.liveSnapshot()["t1"])
    }

    @Test
    fun snapshotReloadClearsStaleLiveBuffersAndBlocksReplayedPrefix() {
        val guard = StreamGuard()
        guard.onTurnStarted("t1", "turn-old")
        guard.onContentDelta("t1", "turn-old", null, "Partial", isWorking = true)
        assertEquals("Partial", guard.liveSnapshot()["t1"])

        // Full snapshot reload settles m1 and clears all live buffers
        guard.onSnapshot(mapOf("t1" to listOf(assistantMessage("m1", "Completed answer"))))
        assertTrue(guard.liveSnapshot().isEmpty())
        assertTrue(guard.isMessageSettled("t1", "m1"))

        // Legacy frame without turnId/messageId replaying settled reply prefix while idle is dropped
        assertFalse(guard.onContentDelta("t1", null, null, "Completed", isWorking = false))
        assertTrue(guard.liveSnapshot().isEmpty())
    }

    @Test
    fun composerBlocksSendWhenUploadFailedInsteadOfSilentlyDropping() {
        val state = ComposerState()
        state.text = TextFieldValue("Check this photo")
        assertTrue(state.canSend)

        // Uploading in progress blocks send
        val pending = Upload(id = "u1", name = "photo.jpg", mime = "image/jpeg", size = 1024, image = true, sourceUri = "content://photo/1")
        state.uploads += pending
        assertTrue(state.busyUploading)
        assertFalse(state.canSend)

        // Failed upload blocks send even though text is non-blank (prevents silent drop)
        state.uploads[0] = pending.copy(failed = "image exceeds 10485760 bytes")
        assertFalse(state.busyUploading)
        assertTrue(state.hasFailedUploads)
        assertFalse(state.canSend)

        // After retry succeeds, send is re-enabled and outgoing() carries the image attachment
        state.uploads[0] = pending.copy(path = "/tmp/photo.jpg", failed = null)
        assertFalse(state.hasFailedUploads)
        assertTrue(state.canSend)
        val outgoing = state.outgoing()
        assertTrue(outgoing.contains("Check this photo"))
        assertTrue(outgoing.contains("<attached-image path=\"/tmp/photo.jpg\" name=\"photo.jpg\" />"))
    }

    @Test
    fun uploadErrorMessageExtractsServerErrorText() {
        val err = HttpError(413, JsonObject(mapOf("error" to JsonPrimitive("image exceeds 10485760 bytes"))))
        assertEquals("image exceeds 10485760 bytes", uploadErrorMessage(err))
        assertEquals("Permission denied reading this file", uploadErrorMessage(SecurityException("denied")))
    }

    @Test fun editRestoresDraftAndUploadResult() {
        val state = ComposerState()
        val reply = assistantMessage("first", "hello")
        state.insert("unsent")
        state.replyTo = reply
        state.uploads += Upload("upload", "notes", "text/plain", 6)
        state.startEdit(assistantMessage("second", "old text"))
        state.updateUpload("upload") { it.copy(failed = "Disconnected") }
        state.cancelEdit()
        assertEquals("unsent", state.text.text)
        assertEquals(reply, state.replyTo)
        assertTrue(state.hasFailedUploads)
        assertFalse(state.canSend)
        state.updateUpload("upload") { it.copy(path = "notes", failed = null) }
        assertTrue(state.canSend)
        state.clear()
        assertFalse(state.canSend)
        assertNull(state.replyTo)
    }
}
