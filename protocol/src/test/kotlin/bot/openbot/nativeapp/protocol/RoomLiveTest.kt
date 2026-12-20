package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoomLiveTest {
    private fun room(json: String): Room = Room.from(Json.parseToJsonElement(json).jsonObject)!!

    @Test fun speakersFromTheWire() {
        val r = room("""{"id":"g","name":"Launch","threadId":"t","memberIds":["a","b"],"speakers":[{"botId":"a","since":1},{"botId":"b"}],"busyBotIds":["a","b"]}""")
        assertEquals(listOf("a", "b"), r.speakers)
    }

    @Test fun speakersFallBackToBusyBot() {
        assertEquals(listOf("a"), room("""{"id":"g","threadId":"t","busyBotId":"a"}""").speakers)
        assertEquals(emptyList(), room("""{"id":"g","threadId":"t","busyBotId":null,"speakers":[]}""").speakers)
    }

    @Test fun waitsInThisConversationOnly() {
        val r = room("""{"id":"g","threadId":"t","queue":[{"botId":"b","threadId":"t","state":"queued","position":1,"of":2,"waitingForBotId":"a"},{"botId":"c","threadId":"other","state":"queued"}]}""")
        assertEquals(listOf(RoomWait("b", false, 1, "a")), r.waits)
    }

    @Test fun heldMembers() {
        assertEquals(setOf("a"), room("""{"id":"g","threadId":"t","holds":{"a":{"at":1}}}""").held)
    }

    @Test fun everyoneCommandBecomesMention() {
        assertEquals("@everyone ship it", everyoneCommand("/everyone ship it"))
        assertEquals("@everyone", everyoneCommand("/everyone"))
        assertEquals("/everyoneish", everyoneCommand("/everyoneish"))
        assertEquals("hello /everyone", everyoneCommand("hello /everyone"))
        assertTrue(mentionsEveryone("ok @everyone, go"))
        assertFalse(mentionsEveryone("mail@everyone.com"))
    }

    @Test fun noticeTextIsClean() {
        assertEquals("Shipped the fix see PR and code [code]", NoticeText.clean("**Shipped** the fix\n\n- see [PR](https://x.y/1)\n\nand `code` ```kt\nval a = 1\n```"))
        assertEquals("Title a quote", NoticeText.clean("## Title\n> a quote"))
        assertEquals("aaaa…", NoticeText.clean("aaaaaaaaaa", max = 5))
    }

    @Test fun noticeLayoutNamesSenderAndRoom() {
        val l = NoticeText.layout("mention", "Rook", "Launch", "Rook in Launch", "@you can you check **this**?")
        assertEquals("Rook", l.sender); assertEquals("Launch", l.conversation); assertTrue(l.mentionsYou)
        assertEquals("@you can you check this?", l.text)
        val fromTitle = NoticeText.layout("done", null, null, "Nova in Design", "Done")
        assertEquals("Nova", fromTitle.sender); assertEquals("Design", fromTitle.conversation); assertFalse(fromTitle.mentionsYou)
        assertNull(NoticeText.layout("done", "Nova", null, "Nova finished", "ok").conversation)
        assertTrue(NoticeText.layout("done", "Nova", null, null, "hey @Sam look", listOf("Sam")).mentionsYou)
    }
}
