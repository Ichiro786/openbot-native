package bot.openbot.nativeapp

import bot.openbot.nativeapp.data.accountProfile
import bot.openbot.nativeapp.data.initials
import bot.openbot.nativeapp.protocol.openbot.decodeStoredSession
import org.junit.Assert.assertEquals
import org.junit.Test

class OpenBotAccountProfileTest {
    @Test fun thePairedSessionSuppliesTheDisplayIdentityAndAvatar() {
        val session = decodeStoredSession(
            """{"apiUrl":"https://example.org","sessionToken":"test","user":{"id":"u","email":"ada@example.org","name":"Ada Lovelace","avatarUrl":"/v1/avatars/u?v=2"},"host":{"hostId":"h","fingerprint":"${"a".repeat(43)}"}}"""
        )
        val profile = session.user.accountProfile(session.api)
        assertEquals("Ada Lovelace", profile.name)
        assertEquals("ada@example.org", profile.email)
        assertEquals("https://example.org/v1/avatars/u?v=2", profile.avatarUrl)
        assertEquals("AL", profile.initials())
    }
}
