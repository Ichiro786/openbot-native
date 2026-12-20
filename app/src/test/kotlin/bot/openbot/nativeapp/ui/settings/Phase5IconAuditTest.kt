package bot.openbot.nativeapp.ui.settings

import bot.openbot.nativeapp.protocol.PluginKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Phase5IconAuditTest {

    @Test
    fun iconResolverBuildsCorrectQueriesAndCacheKeys() {
        val composio = AppIconResolver.queriesFor("googlecalendar", "calendar.google.com", PluginKind.Composio)
        assertEquals(2, composio.size)
        assertEquals("app:googlecalendar", composio[0].cacheKey)
        assertEquals("domain:calendar.google.com", composio[1].cacheKey)

        val remote = AppIconResolver.queriesFor("linear", "linear.app", PluginKind.RemoteMcp)
        assertEquals("domain:linear.app", remote[0].cacheKey)
        assertEquals("app:linear", remote[1].cacheKey)

        val custom = AppIconResolver.queriesFor("mcp:my-tool", null, PluginKind.CustomMcp, remoteUrl = "https://www.acme.dev/mcp")
        assertEquals(1, custom.size)
        assertEquals("domain:acme.dev", custom[0].cacheKey)

        assertNull(AppIconResolver.extractHost("not a url"))
        assertEquals("G", AppIconResolver.monogram("Google Calendar"))
        assertEquals("", AppIconResolver.monogram("   "))
    }
}
