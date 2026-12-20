package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

/** Return after typed text must reach the page in a request of its own, after the text (BROWSER.md, "Return from the phone"). */
class BrowserReturnTest {
    private fun queued(vararg bodies: List<JsonObject>) = mutableListOf<JsonObject>().apply { bodies.forEach { list -> list.forEach { BrowserInput.coalesce(this, it) } } }

    private fun events(element: kotlinx.serialization.json.JsonElement): List<JsonObject> {
        val o = element.jsonObject
        return if (o.str("type") == "input_batch") (o["events"] as JsonArray).map { it.jsonObject } else listOf(o)
    }

    @Test fun returnNeverRidesBehindTextInOneBatch() {
        val queue = queued(BrowserInput.text("pixel art"), BrowserInput.key(BrowserInput.Key.Enter))
        val first = events(BrowserInput.take(queue, 64)!!)
        assertEquals(listOf("char"), first.map { it.str("eventType") })
        val second = events(BrowserInput.take(queue, 64)!!)
        assertEquals(listOf("keyDown", "keyUp"), second.map { it.str("eventType") })
        assertTrue(BrowserInput.commitKey(second.first()))
        assertNull(BrowserInput.take(queue, 64))
    }

    @Test fun tabIsACommitKeyButArrowsBatchAsBefore() {
        assertTrue(BrowserInput.commitKey(BrowserInput.key(BrowserInput.Key.Tab).first()))
        assertFalse(BrowserInput.commitKey(BrowserInput.key(BrowserInput.Key.Tab).last()))
        val queue = queued(BrowserInput.text("a"), BrowserInput.key(BrowserInput.Key.Left), BrowserInput.key(BrowserInput.Key.Backspace))
        assertEquals(5, events(BrowserInput.take(queue, 64)!!).size)
    }

    @Test fun textAfterReturnStillBatchesWithIt() {
        val queue = queued(BrowserInput.key(BrowserInput.Key.Enter), BrowserInput.text("next"))
        val first = events(BrowserInput.take(queue, 64)!!)
        assertEquals(listOf("keyDown", "keyUp", "char"), first.map { it.str("eventType") })
    }

    @Test fun typingIsRecognised() {
        assertTrue(BrowserInput.typing(BrowserInput.text("x").first()))
        assertFalse(BrowserInput.typing(BrowserInput.key(BrowserInput.Key.Enter).first()))
    }
}
