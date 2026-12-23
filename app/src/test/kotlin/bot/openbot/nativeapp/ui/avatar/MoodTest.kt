package bot.openbot.nativeapp.ui.avatar

import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.WireJson
import bot.openbot.nativeapp.ui.home.mood
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which of the eight states a bot shows, from what the workspace says about it. */
class MoodTest {
    private fun bot(activity: String?, busy: Boolean = false): Bot {
        val task = buildString {
            append("""{"threadId":"t1","title":"x"""")
            if (activity != null) append(""","activity":"$activity"""")
            if (busy) append(""","busy":true""")
            append("}")
        }
        return Bot.from(WireJson.parseToJsonElement("""{"id":"b1","name":"Scout","threadId":"t1","tasks":[$task]}""").jsonObject)!!
    }

    private val online = WorkspaceState(link = Link.Online("relay"))

    @Test fun statesFromTheWorkspace() {
        assertEquals(Mood.Idle, bot(null).mood(online))
        assertEquals(Mood.Working, bot("working").mood(online))
        assertEquals(Mood.Working, bot(null, busy = true).mood(online))
        assertEquals(Mood.Working, bot(null).mood(online.copy(working = setOf("t1"))))
        assertEquals(Mood.Waiting, bot("waiting-on-you").mood(online))
        assertEquals(Mood.Error, bot("dead").mood(online))
        assertEquals(Mood.Error, bot("no-signal").mood(online))
        assertEquals(Mood.Sleeping, bot("parked.computer").mood(online))
        assertEquals(Mood.Sleeping, bot("working").mood(online.copy(link = Link.Asleep)))
    }

    @Test fun everyMoodHasADistinctAnimation() {
        val sets = Mood.entries.map { it.state }.toSet()
        assertTrue(sets.size == Mood.entries.size)
        Mood.entries.forEach { assertTrue(it.state in BloubState.entries) }
    }
}
