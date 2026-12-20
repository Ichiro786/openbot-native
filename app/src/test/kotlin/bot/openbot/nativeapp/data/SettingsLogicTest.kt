package bot.openbot.nativeapp.data

import org.junit.Assert.*
import org.junit.Test

class SettingsLogicTest {
    @Test fun searchMatchesAcrossTerms() {
        assertTrue(matchesSetting(" KEY  pro ", "Providers", "API keys"))
        assertTrue(matchesSetting(" ", "Appearance"))
        assertFalse(matchesSetting("key voice", "Providers", "API keys"))
    }

    @Test fun credentialValidation() {
        assertNotNull(emailError("user@"))
        assertNull(emailError(" first+tag@example.org "))
        assertNotNull(keyError(" "))
        assertNotNull(keyError("a b"))
        assertNotNull(keyError("x".repeat(4097)))
        assertNull(keyError(" sk-example "))
    }

    @Test fun draftsAreIsolated() {
        val key = draftKey("a", "b", null, "c:d")
        assertNotEquals(key, draftKey("a", null, "b", "c:d"))
        assertNotEquals(key, draftKey("a", "b:c", null, "d"))
        assertNotEquals(key, draftKey("x", "b", null, "c:d"))
        assertNotEquals(key, draftKey("a", "b", null, "c"))
    }
}
