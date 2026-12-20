package bot.openbot.nativeapp.ui.chat

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.MessageRef
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Updates0246AppTest {

    @Test
    fun composerStatePicksRemovesAndRestoresRefsAcrossEdit() {
        val state = ComposerState()
        state.text = TextFieldValue("Check @Lau", TextRange(10))
        assertEquals("Lau", state.mentionQuery())

        val artRef = MessageRef(kind = "artifact", id = "a1", label = "Launch Plan")
        state.insertRef(artRef)
        assertEquals("Check @Launch Plan ", state.text.text)
        assertEquals(listOf(artRef), state.activeRefs())

        // Removing the token from text drops it from activeRefs
        state.text = TextFieldValue("Check something else", TextRange(20))
        assertTrue(state.activeRefs().isEmpty())

        // Re-adding and editing preserves priorRefs on cancelEdit
        state.insertRef(artRef)
        assertEquals(1, state.activeRefs().size)
        val editTarget = Message.from(buildJsonObject {
            put("id", "m1"); put("role", "user"); put("kind", "text"); put("at", 1L); put("text", "Old msg")
        })!!
        state.startEdit(editTarget)
        assertTrue(state.refs.isEmpty())
        state.cancelEdit()
        assertEquals(listOf(artRef), state.activeRefs())

        // removeRef strips both ref and token without clobbering surrounding text or longer tags
        state.text = TextFieldValue("Check @Launch Planning and then @Launch Plan today", TextRange(50))
        state.removeRef(artRef)
        assertTrue(state.refs.isEmpty())
        assertEquals("Check @Launch Planning and then today", state.text.text)
        assertEquals(TextRange(32), state.text.selection)
        assertNull(state.mentionQuery())
    }

    @Test
    fun previewFormatsArtifactAndDocumentCards() {
        val art = Message.from(buildJsonObject {
            put("id", "m-a"); put("role", "bot"); put("kind", "text"); put("at", 1L); put("text", "link")
            put("artifact", buildJsonObject { put("id", "a1"); put("title", "Tracker"); put("change", "created") })
        })!!
        assertEquals("Created Tracker", preview(art))

        val doc = Message.from(buildJsonObject {
            put("id", "m-d"); put("role", "bot"); put("kind", "text"); put("at", 2L); put("text", "doc")
            put("document", buildJsonObject { put("botId", "b1"); put("id", "d1"); put("title", "Budget"); put("change", "updated") })
        })!!
        assertEquals("Updated Budget", preview(doc))
    }
}
