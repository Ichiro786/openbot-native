package bot.openbot.nativeapp.ui.settings

import androidx.compose.ui.graphics.Color
import bot.openbot.nativeapp.ui.search.highlightSearchMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase3UiParityTest {

    @Test
    fun wavHeaderWrapsPcmCorrectly() {
        val pcm = ByteArray(320) { 1 }
        val wav = wrapPcmAsWav(pcm, sampleRate = 16_000, channels = 1, bitsPerSample = 16)
        assertEquals(44 + 320, wav.size)
        assertEquals("RIFF", String(wav.copyOfRange(0, 4)))
        assertEquals("WAVE", String(wav.copyOfRange(8, 12)))
        assertEquals("data", String(wav.copyOfRange(36, 40)))
    }

    @Test
    fun searchMatchHighlightingFindsAllOccurrences() {
        val annotated = highlightSearchMatch("Nova and nova bot", "nova", Color.Cyan)
        assertEquals("Nova and nova bot", annotated.text)
        assertEquals(2, annotated.spanStyles.size)
        assertEquals(0, annotated.spanStyles[0].start)
        assertEquals(4, annotated.spanStyles[0].end)
        assertEquals(9, annotated.spanStyles[1].start)
        assertEquals(13, annotated.spanStyles[1].end)

        val empty = highlightSearchMatch("No match", "", Color.Cyan)
        assertTrue(empty.spanStyles.isEmpty())
    }
}
