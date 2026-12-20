package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.protocol.Attachment
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.Outbox
import bot.openbot.nativeapp.protocol.Outgoing
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1UiParityTest {

    private fun msg(
        id: String,
        role: String = "bot",
        kind: String = "text",
        text: String = "",
        from: String? = null,
        attachments: List<Attachment> = emptyList(),
        raw: JsonObject = JsonObject(emptyMap()),
    ) = Message(
        id = id,
        role = role,
        kind = kind,
        at = 1_700_000_000_000L,
        text = text,
        parentId = null,
        sendId = raw["sendId"]?.let { (it as? JsonPrimitive)?.content },
        from = from,
        tool = raw["tool"] as? JsonObject,
        card = raw["card"] as? JsonObject,
        attachments = attachments,
        raw = raw,
    )

    @Test
    fun messageMediaMergesStructuredAndInlineAttachmentsWithoutDuplicates() {
        val m = msg(
            id = "m-1",
            text = "Here are your files\n\n<attached-image path=\"/api/attachments/a.png\" name=\"a.png\" />",
            attachments = listOf(
                Attachment(kind = "image", path = "/api/attachments/a.png", mime = "image/png", name = "a.png"),
                Attachment(kind = "image", path = "/api/attachments/b.webp", mime = "image/webp", name = "chart.webp"),
                Attachment(kind = "file", path = "/tmp/report.pdf", mime = "application/pdf", name = "report.pdf", bytes = 4096),
                Attachment(kind = "audio", path = "/api/attachments/voice-1.m4a", mime = "audio/mp4", durationMs = 12_500, text = "Summary of findings"),
            ),
        )
        val media = messageMedia(m)
        assertEquals("Here are your files", media.text)
        assertEquals(2, media.images.size)
        assertEquals("/api/attachments/a.png", media.images[0].path)
        assertEquals("/api/attachments/b.webp", media.images[1].path)
        assertEquals("chart.webp", media.images[1].name)
        assertEquals(1, media.files.size)
        assertEquals("report.pdf", media.files[0].name)
        assertEquals(1, media.audio.size)
        assertEquals(12_500L, media.audio[0].durationMs)
        assertEquals("Summary of findings", media.audio[0].text)

        val audioOnly = msg(
            id = "m-audio",
            attachments = listOf(Attachment(kind = "audio", path = "/api/attachments/v.ogg", mime = "audio/ogg")),
        )
        assertEquals("Voice note", preview(audioOnly))
    }

    @Test
    fun quotedReplyResolvesFoundAndMissingTargetsGracefully() {
        val original = msg(id = "m-1", role = "user", text = "Ship the release today")
        val botReply = msg(
            id = "m-2",
            role = "bot",
            text = "On it!",
            raw = buildJsonObject { put("replyToId", "m-1") },
        )
        val found = quotedReply(botReply, listOf(original, botReply), botName = "Nova")
        assertNotNull(found)
        assertTrue(found!!.found)
        assertEquals("You", found.author)
        assertEquals("Ship the release today", found.snippet)

        val deletedTargetReply = msg(
            id = "m-3",
            role = "user",
            text = "Following up on that",
            raw = buildJsonObject { put("replyToId", "m-deleted") },
        )
        val missing = quotedReply(deletedTargetReply, listOf(original, botReply, deletedTargetReply), botName = "Nova")
        assertNotNull(missing)
        assertFalse(missing!!.found)
        assertNull(missing.author)
        assertEquals("Original message unavailable", missing.snippet)
    }

    @Test
    fun richCardsAreNeverFoldedIntoToolSteps() {
        val step = msg(id = "s-1", kind = "activity", text = "Searching")
        val signIn = msg(
            id = "c-1",
            kind = "activity",
            raw = buildJsonObject {
                put("signIn", buildJsonObject {
                    put("url", "https://example.com")
                    put("site", "example.com")
                    put("place", "browser")
                })
            },
        )
        val failed = msg(
            id = "e-1",
            kind = "error",
            text = "Rate limit exceeded",
            raw = buildJsonObject {
                put("tool", buildJsonObject {
                    put("name", "turn")
                    put("ok", false)
                    put("terminal", true)
                })
            },
        )
        val entries = timeline(listOf(step, signIn, failed))
        assertEquals(3, entries.size)
        assertTrue(entries[0] is Entry.Steps)
        assertTrue(entries[1] is Entry.One)
        assertEquals("c-1", entries[1].first.id)
        assertTrue(entries[2] is Entry.One)
        assertEquals("e-1", entries[2].first.id)
    }

    @Test
    fun outboxPreservesReplyToIdAndMentionsAcrossRetry() = runTest {
        val outbox = Outbox()
        val item = Outgoing(
            botId = null,
            roomId = "room-1",
            threadId = "t-room",
            text = "@Nova check this",
            replyToId = "m-quoted",
            sendId = "send-42",
            at = 1000L,
            mentions = listOf("bot-nova"),
        )
        outbox.add(item)

        val captured = mutableListOf<Outgoing>()
        var attempts = 0
        outbox.flush(
            send = {
                attempts++
                if (attempts == 1) throw java.io.IOException("offline")
                captured += it
            },
            report = {},
        )
        // First flush kept item queued because of transient IOException; second flush succeeds with metadata intact
        assertEquals(1, outbox.items.size)
        outbox.flush(send = { captured += it }, report = {})
        assertEquals(0, outbox.items.size)
        assertEquals(1, captured.size)
        assertEquals("m-quoted", captured[0].replyToId)
        assertEquals(listOf("bot-nova"), captured[0].mentions)
        assertEquals("send-42", captured[0].sendId)

        // Optimistic message raw JSON retains replyToId and mentions for failed-send retry
        val optimistic = msg(
            id = "local-send-42",
            role = "user",
            text = "@Nova check this",
            raw = buildJsonObject {
                put("pending", true)
                put("sendId", "send-42")
                put("replyToId", "m-quoted")
                put("mentions", JsonArray(listOf(JsonPrimitive("bot-nova"))))
            },
        )
        assertEquals("m-quoted", optimistic.replyToId)
        assertEquals(listOf("bot-nova"), optimistic.mentions)
    }
}
