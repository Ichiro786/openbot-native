package bot.openbot.nativeapp.ui

import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.WireJson
import bot.openbot.nativeapp.ui.chat.Act
import bot.openbot.nativeapp.ui.chat.actsFor
import bot.openbot.nativeapp.ui.chat.codeIn
import bot.openbot.nativeapp.ui.chat.lastUserBefore
import bot.openbot.nativeapp.ui.chat.linksIn
import bot.openbot.nativeapp.ui.chat.replyOffset
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MessageActsTest {
    private fun message(id: String, role: String, text: String = "hi") =
        Message.from(WireJson.parseToJsonElement("{\"id\":\"$id\",\"role\":\"$role\",\"kind\":\"text\",\"text\":\"$text\"}").jsonObject)!!

    @Test fun aBotsLastReplyOffersEverything() {
        val acts = actsFor(message("b2", "bot"), "hi", botChat = true, lastBotText = "b2", busy = false, pinnedId = null, online = true)
        assertEquals(listOf(Act.Reply, Act.Copy, Act.Select, Act.Share, Act.ReadAloud, Act.Regenerate, Act.DeleteDown, Act.Pin, Act.Branch, Act.Report), acts)
    }

    @Test fun onlyTheLastReplyRegeneratesAndNotWhileWorking() {
        assertTrue(Act.Regenerate !in actsFor(message("b1", "bot"), "hi", true, "b2", false, null, true))
        assertTrue(Act.Regenerate !in actsFor(message("b2", "bot"), "hi", true, "b2", true, null, true))
    }

    @Test fun yourMessagesEditAndRoomsNeitherEditNorTruncate() {
        val mine = actsFor(message("u1", "user"), "hi", true, null, false, "u1", true)
        assertEquals(listOf(Act.Reply, Act.Copy, Act.Select, Act.Share, Act.Edit, Act.DeleteDown, Act.Unpin, Act.Branch), mine)
        val room = actsFor(message("u1", "user"), "hi", false, null, false, null, true)
        assertTrue(Act.Edit !in room && Act.DeleteDown !in room && Act.Pin in room)
        // In a room only a member's message branches (into a chat with that bot); the person's own does not.
        assertTrue(Act.Branch !in room)
    }

    @Test fun offlineAndUnsentMessagesOnlyCopy() {
        assertEquals(listOf(Act.Copy, Act.Select, Act.Share, Act.ReadAloud, Act.Report), actsFor(message("b", "bot"), "hi", true, "b", false, null, false))
        assertEquals(listOf(Act.Copy, Act.Select), actsFor(message("local-x", "user"), "hi", true, null, false, null, true))
    }

    @Test fun regenerateResendsTheMessageBeforeTheReply() {
        val list = listOf(message("u1", "user", "first"), message("b1", "bot"), message("u2", "user", "second"), message("b2", "bot"))
        assertEquals("u2", lastUserBefore(list, list[3])?.id)
        assertEquals("u1", lastUserBefore(list, list[1])?.id)
    }

    @Test fun linksAndCodeAreFound() {
        assertEquals(listOf("https://github.com/Ichiro786/openbot-native", "http://x.io"), linksIn("See https://github.com/Ichiro786/openbot-native. Or (http://x.io), https://github.com/Ichiro786/openbot-native"))
        assertEquals(listOf("val a = 1", "b"), codeIn("x\n```kotlin\nval a = 1\n```\ny\n```\nb\n```"))
    }

    @Test fun theReplyPullResistsPastItsThreshold() {
        assertEquals(0f, replyOffset(-20f, 45f, 180f))
        assertEquals(30f, replyOffset(30f, 45f, 180f))
        val past = replyOffset(200f, 45f, 180f)
        assertTrue(past in 45f..180f && past < 200f)
        assertTrue(replyOffset(10_000f, 45f, 180f) <= 180f)
    }
}
