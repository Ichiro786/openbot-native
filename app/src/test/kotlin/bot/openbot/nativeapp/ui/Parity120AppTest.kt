package bot.openbot.nativeapp.ui

import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.ui.chat.PROMPT_CARDS
import bot.openbot.nativeapp.ui.computer.opensBrowserDirectly
import bot.openbot.nativeapp.ui.computer.ownsCloudDesktop
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test

class Parity120AppTest {
    private fun bot(computer: String, vpsAlias: String? = null): Bot {
        val raw = buildJsonObject {
            put("id", "b1"); put("computer", computer)
            if (vpsAlias != null) put("vpsAlias", vpsAlias)
        }
        return Bot.from(raw)!!
    }

    @Test fun promptCards() {
        assertEquals(listOf("weather", "scores", "stocks"), PROMPT_CARDS.map { it.id })
        assertTrue(PROMPT_CARDS.all { it.prompt.isNotBlank() })
    }

    @Test fun nasDesktopRouting() {
        assertTrue(ownsCloudDesktop(bot("cloud", "nas"), false))
        assertTrue(ownsCloudDesktop(bot("cloud"), true))
        assertFalse(opensBrowserDirectly(bot("cloud", "nas"), cloudHome = false))
        assertFalse(opensBrowserDirectly(bot("cloud"), cloudHome = false, vpsConfigured = true))
        assertTrue(opensBrowserDirectly(bot("cloud"), cloudHome = false, vpsConfigured = false))
    }
}
