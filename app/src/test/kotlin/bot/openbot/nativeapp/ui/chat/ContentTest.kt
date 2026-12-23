package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.protocol.Message
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ContentTest {
    @Test
    fun attachmentLinesAreSplitFromText() {
        val text = "Look at this\n\n<attached-image path=\"/data/a b.png\" name=\"a &quot;b&quot;.png\" />\n<attached-file path=\"/x/report.pdf\" name=\"report.pdf\" />"
        val split = splitAttachments(text)
        assertEquals("Look at this", split.text)
        assertEquals(listOf(FileRef("/data/a b.png", "a \"b\".png")), split.images)
        assertEquals(listOf(FileRef("/x/report.pdf", "report.pdf")), split.files)
    }

    @Test
    fun attachmentMarkupInsideCodeStaysText() {
        val text = "```\n<attached-file path=\"/x\" name=\"y\" />\n```"
        val split = splitAttachments(text)
        assertEquals(text, split.text)
        assertEquals(emptyList<FileRef>(), split.files)
    }

    @Test
    fun pastedTextIsLiftedOut() {
        val split = splitAttachments("hi\n<pasted-text index=\"1\">\nline one\nline two\n</pasted-text>")
        assertEquals("hi", split.text)
        assertEquals(listOf("line one\nline two"), split.pastes)
    }

    @Test
    fun namesAreCleaned() {
        val split = splitAttachments("<attached-file path=\"/a/b/../evil‮name.txt\" />")
        assertEquals("evil name.txt", split.files.single().name)
    }

    @Test
    fun composedMessagesRoundTrip() {
        val images = listOf(FileRef("/u/1.png", "photo <1>.png"))
        val files = listOf(FileRef("/u/n\"ote.txt", "n\"ote.txt"))
        val split = splitAttachments(composeMessage("  hello  ", images, files))
        assertEquals("hello", split.text)
        assertEquals(images, split.images)
        assertEquals(files, split.files)
    }

    @Test
    fun decodingIsOnePass() {
        assertEquals("&lt;", decodeAttribute("&amp;lt;"))
        assertEquals("a\tb\nc", decodeAttribute("a&#9;b&#10;c"))
        assertEquals("&amp;lt;", encodeAttribute("&lt;"))
    }

    private fun msg(id: String, text: String, role: String = "bot", at: Long = 1_000L, replyToId: String? = null) = Message.from(buildJsonObject {
        put("id", id); put("text", text); put("role", role); put("kind", "text"); put("at", at)
        if (replyToId != null) put("replyToId", replyToId)
    })!!

    @Test
    fun quotedReplyUsesIndexedMapLookup() {
        val target = msg("m1", "**Hello** world", role = "bot", at = 1_000L)
        val reply = msg("m2", "Follow up", role = "user", at = 2_000L, replyToId = "m1")
        val missing = msg("m3", "Orphan", role = "user", at = 3_000L, replyToId = "gone")
        val list = listOf(target, reply, missing)
        val byId = list.associateBy { it.id }

        val resolved = quotedReply(reply, list, botName = "OpenBot", byId = byId)!!
        assertTrue(resolved.found)
        assertEquals("OpenBot", resolved.author)
        assertEquals("Hello world", resolved.snippet)

        val fallback = quotedReply(missing, list, botName = "OpenBot", byId = byId)!!
        assertFalse(fallback.found)
        assertEquals("Original message unavailable", fallback.snippet)
    }
}
