package bot.openbot.nativeapp

import bot.openbot.nativeapp.data.OpenBotAppearance
import bot.openbot.nativeapp.data.AgentAvatar
import org.junit.Assert.*
import org.junit.Test

class OpenBotAppearanceTest {
    @Test fun seedCompatibility() {
        assertEquals("capsule", AgentAvatar("pip").shape)
        assertEquals("squircle", AgentAvatar("🚀").shape)
        assertEquals("galet", AgentAvatar("a").shape) // legacy goutte replacement
        val named = AgentAvatar("pip:meduse:flat:13")
        assertTrue(named.flat)
        assertEquals("meduse", named.shape)
        assertFalse(AgentAvatar("pip:flat:13:face:0").flat)
    }

    @Test fun preserveDefaultMotionAndRejectInvalidSizes() {
        val defaults = OpenBotAppearance()
        assertFalse(defaults.colorOsMotion)
        assertEquals(100, defaults.avatarPercent)
        assertEquals(55, defaults.backdropPercent)
        for (size in listOf(75, 82, 135)) {
            assertThrows(IllegalArgumentException::class.java) { defaults.copy(avatarPercent = size) }
        }
        assertThrows(IllegalArgumentException::class.java) { defaults.copy(backdropPercent = 9) }
    }
}
