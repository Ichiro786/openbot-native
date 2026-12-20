package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.protocol.BrowserTab
import bot.openbot.nativeapp.protocol.Controller
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveViewTest {
    private val example = BrowserTab("1", "Example Domain", "https://example.com/", active = true)

    @Test fun controlNeedsLivePixelsEvenAfterTakingTheBrowser() {
        val view = LiveView(status = LiveStatus.Live, controller = Controller.You)
        assertEquals(false, view.usable)
        val visible = view.copy(hasFrame = true)
        assertEquals(true, visible.usable)
        assertEquals(false, visible.copy(status = LiveStatus.Connecting).usable)
        assertEquals(false, visible.copy(controller = Controller.Agent).usable)
    }

    @Test fun aLinkInThePageMovesTheAddressWhileTheTabListLags() {
        val view = LiveView().withTabs(listOf(example)).copy(url = "https://www.iana.org/help/example-domains")
        val lagging = view.withTabs(listOf(example))
        assertEquals("https://www.iana.org/help/example-domains", lagging.address)
    }

    @Test fun anotherTabInFrontTakesItsAddress() {
        val other = BrowserTab("2", "Google", "https://www.google.com/", active = true)
        val view = LiveView().withTabs(listOf(example)).copy(url = "https://www.iana.org/")
        assertEquals("https://www.google.com/", view.withTabs(listOf(example.copy(active = false), other)).address)
    }

    @Test fun withoutAnAddressEventTheTabListGivesIt() {
        assertEquals("https://example.com/", LiveView(tabs = listOf(example)).address)
    }
}
