package bot.openbot.nativeapp.ui.settings

import bot.openbot.nativeapp.protocol.Provider
import bot.openbot.nativeapp.protocol.SignIn
import org.junit.Assert.assertEquals
import org.junit.Test

class ProviderNeedTest {
    private fun provider(ready: Boolean = false, reason: String? = null, signedIn: Boolean? = null, keyed: Boolean = false, installable: Boolean = false) =
        Provider("p", "P", "d", ready, reason, "1.0", signedIn, keyed, installable, SignIn.None, false, null, 3, null, false)

    @Test
    fun eachProviderIsGroupedByWhatItStillNeeds() {
        assertEquals(Need.None, provider(ready = true).need())
        assertEquals(Need.Key, provider(keyed = true, reason = "No key").need())
        assertEquals(Need.Install, provider(reason = "`p` CLI not found", installable = true).need())
        assertEquals(Need.SignIn, provider(reason = "Signed out", signedIn = false).need())
        assertEquals(Need.Other, provider(reason = "Rate limited").need())
    }

    @Test
    fun theStatusLineSaysWhatIsReadyOrMissing() {
        assertEquals("Ready · 1.0 · 3 models", providerStatus(provider(ready = true)))
        assertEquals("Not installed · the workspace can install it", providerStatus(provider(reason = "isn't installed", installable = true)))
        assertEquals("Rate limited", providerStatus(provider(reason = "Rate limited")))
    }
}
