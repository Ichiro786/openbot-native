package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RoomsTest {
    private fun bot(id: String, name: String) = Bot.from(WireJson.parseToJsonElement("{\"id\":\"$id\",\"name\":\"$name\",\"threadId\":\"t-$id\"}").jsonObject)!!

    @Test fun aPartialReorderMovesOnlyTheNamedBots() {
        val all = listOf("a", "p1", "b", "p2", "c", "p3")
        assertEquals(listOf("a", "p3", "b", "p1", "c", "p2"), reordered(all, listOf("p3", "p1", "p2")))
        assertEquals(all, reordered(all, listOf("p1", "p2", "p3")))
        assertEquals(listOf("a", "p2", "b", "p1", "c", "p3"), reordered(all, listOf("p2", "p1", "gone")))
    }

    @Test fun mentionsAreMembersNamedWithAnAt() {
        val members = listOf(bot("n", "Nova"), bot("np", "Nova Prime"), bot("q", "Quill"))
        assertEquals(listOf("q", "n"), mentioned("@quill and @Nova, look", members))
        assertEquals(listOf("np"), mentioned("@Nova Prime please", members), "a longer name wins over one it starts with")
        assertEquals(listOf("np", "n"), mentioned("@Nova Prime and @Nova", members))
        assertTrue(mentioned("mail me at x@Nova.dev or say Nova", members).isEmpty())
        assertTrue(mentioned("@Novak", members).isEmpty())
    }

    @Test fun directAddressDoesNotRouteIncidentalReferences() {
        val members = listOf(bot("d", "Dusky"), bot("r", "Rook"))
        assertEquals(listOf("d"), mentioned("dusky can you coordinate?", members))
        assertEquals(listOf("r"), mentioned("Rook, review this", members))
        assertTrue(mentioned("Dusky said it worked", members).isEmpty())
        assertEquals(listOf("r"), mentioned("Dusky, ask @Rook", members))
    }

    @Test fun whoAnswersRoundTrips() {
        assertEquals("dusk", Responder.Auto.toJson().str("by"))
        listOf(Responder.Everyone, Responder.Mentions, Responder.Auto, Responder.Member("q"), Responder.Member("q", leader = true)).forEach {
            assertEquals(it, Responder.from(it.toJson()))
        }
        assertNull(Responder.from(WireJson.parseToJsonElement("{\"kind\":\"member\"}").jsonObject))
        val room = Room.from(WireJson.parseToJsonElement("{\"id\":\"r\",\"name\":\"Crew\",\"threadId\":\"t\",\"memberIds\":[\"n\",\"q\"],\"defaultResponder\":{\"kind\":\"member\",\"botId\":\"q\",\"leader\":true},\"dm\":false}").jsonObject)!!
        assertEquals(Responder.Member("q", leader = true), room.responder)
        assertFalse(room.direct)
    }

    @Test fun anOutboxFromBeforeMentionsStillReads() {
        val old = "[{\"botId\":null,\"roomId\":\"r\",\"threadId\":\"t\",\"text\":\"hi\",\"replyToId\":null,\"sendId\":\"s\",\"at\":1}]"
        assertEquals(emptyList(), Outbox.decode(old).items.single().mentions)
        val withMentions = Outbox(listOf(Outgoing(null, "r", "t", "@Quill hi", null, "s2", 2, listOf("q"))))
        assertEquals(listOf("q"), Outbox.decode(withMentions.encode()).items.single().mentions)
    }
}
