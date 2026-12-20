package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.protocol.Message
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class ArrivalsTest {
    private val opened = 1_767_258_000_000L

    private fun message(id: String, at: Long) = Message.from(buildJsonObject {
        put("id", id); put("at", at); put("kind", "text"); put("role", "bot"); put("text", id)
    })!!

    @Test
    fun onlyMessagesThatCameLiveAfterTheLastShownOneAreNew() {
        val shown = listOf(message("a", opened - 3_600_000), message("b", opened - 60_000))
        val initial = shown.mapTo(HashSet()) { it.id }
        val now = listOf(message("old", opened - 7_200_000)) + shown + message("reply", opened + 5_000)
        assertEquals(setOf("reply"), arrivals(now, initial, opened, now = opened + 6_000))
    }

    @Test
    fun aBacklogFetchedAfterAReconnectIsNotPlayedBack() {
        val shown = listOf(message("a", opened - 3_600_000))
        val later = shown + message("missed1", opened - 1_800_000) + message("missed2", opened - 900_000)
        assertEquals(emptySet<String>(), arrivals(later, shown.mapTo(HashSet()) { it.id }, opened, now = opened + 2_000))
    }

    @Test
    fun nothingIsNewBeforeTheChatHasLoaded() {
        assertEquals(emptySet<String>(), arrivals(listOf(message("a", opened)), null, opened))
        assertEquals(emptySet<String>(), arrivals(null, emptySet(), opened))
    }
}
