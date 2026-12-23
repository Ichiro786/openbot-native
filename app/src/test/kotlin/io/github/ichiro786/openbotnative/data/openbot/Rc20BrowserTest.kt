package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.data.openbot.BrowserViewEnded
import bot.openbot.nativeapp.data.openbot.ConnectionError
import bot.openbot.nativeapp.data.openbot.ConnectionFailure
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** A host that keeps what the v0.95 codec keeps, answering from the codec's own output. */
class Rc20BrowserTest {
    private val fixture = Json.parseToJsonElement(
        checkNotNull(javaClass.getResource("/openbot-v095-browser.json")).readText()).jsonObject
    private val url = "https://duckduckgo.com/?q=youtube"

    private class Host(private val fixture: JsonObject) {
        val tabs = mutableListOf<JsonObject>()
        val bodies = mutableListOf<JsonObject>()
        var fail: Pair<Int, String>? = null
        val session = IntegrationSession(OpenBotRpc { _, request, _ ->
            val path = request.jsonObject.text("path")
            fail?.let { (status, text) -> return@OpenBotRpc reply(status, buildJsonObject { put("error", text) }) }
            when (path) {
                "/v1/browser/tabs" -> reply(200, JsonArray(tabs.toList()))
                "/v1/browser/open" -> {
                    val body = request.jsonObject.getValue("body").jsonObject.also(bodies::add)
                    val tab = fixture.getValue(if (body.text("ownerBotId") != null) "opened" else "openedOwnerless").jsonObject
                    tabs += tab
                    reply(201, tab)
                }
                else -> error("Unexpected $path")
            }
        })
        private fun reply(status: Int, body: JsonElement) = buildJsonObject { put("status", status); put("body", body) }
    }

    @Test fun aSearchOpensATabTheBotOwnsAndTheListShows() = runBlocking {
        val host = Host(fixture)
        val opened = host.session.openBrowserTab("crown", "AGENT:crown", checkNotNull(browserUrl("youtube")))
        assertEquals("youtube at DuckDuckGo", opened.label)
        assertEquals("duckduckgo.com", opened.host)
        assertEquals(listOf(opened), host.session.browserTabs("crown", "AGENT:crown"))
        assertTrue(host.session.browserTabs("rook", "AGENT:rook").isEmpty())
    }

    @Test fun theOpenBodyUsesTheOnlyOwnerKeyTheWireKeeps() {
        val body = browserOpenBody("crown", "AGENT:crown", url)
        assertEquals(setOf("url", "ownerThreadId", "ownerBotId", "focus"), body.keys)
        assertEquals("crown", body.text("ownerBotId"))
        // What the host received from rc19's body: no owner at all.
        assertFalse("ownerAgentId" in fixture.getValue("openWithOwnerAgentId").jsonObject)
        assertEquals("crown", fixture.getValue("openWithOwnerBotId").jsonObject.text("ownerAgentId"))
    }

    @Test fun appChatKeysAreNeverSentAsConversationIds() {
        assertNull(browserThread("AGENT:crown"))
        assertNull(browserThread("CHANNEL:room"))
        assertNull(browserThread(null))
        assertEquals("0198-thread", browserThread("0198-thread"))
    }

    @Test fun aTabTheBotDoesNotOwnIsAnErrorAndNotSilence() = runBlocking {
        val session = IntegrationSession(OpenBotRpc { _, _, _ ->
            buildJsonObject { put("status", 201); put("body", fixture.getValue("openedOwnerless")) }
        })
        val error = runCatching { session.openBrowserTab("crown", null, url) }.exceptionOrNull() as Exception
        assertTrue(browserError(error).contains("didn't give the tab to this bot"))
    }

    @Test fun ownerFilterReadsBothOwnerKeysAndFallsBackToTheThread() {
        fun tab(json: String) = browserTab(Json.parseToJsonElement(json).jsonObject)
        assertTrue(tab("""{"id":"a","title":"","url":"","ownerBotId":"crown"}""").belongsTo("crown", null))
        assertTrue(tab("""{"id":"a","title":"","url":"","ownerAgentId":"crown"}""").belongsTo("crown", null))
        assertTrue(tab("""{"id":"a","ownerThreadId":"t1"}""").belongsTo("crown", "t1"))
        assertFalse(tab("""{"id":"a","ownerThreadId":null,"ownerBotId":null}""").belongsTo("crown", null))
        assertFalse(tab("""{"id":"a","ownerThreadId":"t1","ownerBotId":"rook"}""").belongsTo("crown", "t1"))
        assertEquals("New tab", tab("""{"id":"a","title":"","url":"about:blank"}""").label)
    }

    @Test fun openFailuresKeepTheHostsReason() = runBlocking {
        val host = Host(fixture)
        host.fail = 500 to "The browser can have up to 12 open tabs."
        val error = runCatching { host.session.openBrowserTab("crown", null, url) }.exceptionOrNull() as Exception
        assertEquals("The browser can have up to 12 open tabs.", browserError(error))
        assertTrue(browserError(RpcFailure.Http(500)).contains("HTTP 500"))
        assertTrue(browserError(ConnectionFailure(ConnectionError.TIMEOUT)).contains("too long"))
        assertEquals("Browser view is protected during authentication.", browserError(BrowserViewEnded("Browser view is protected during authentication.")))
        assertEquals("a b", "a\n\u0000 b".hostText())
        assertNull(" \n".hostText())
    }

    @Test fun anOpenedTabJoinsTheListAtOnceAndClosingPicksTheNeighbour() {
        val a = BrowserTab("a", "A", ""); val b = BrowserTab("b", "B", ""); val c = BrowserTab("c", "C", "")
        assertEquals(listOf(a), null.with(a))
        assertEquals(listOf(a.copy(title = "A2"), b), listOf(a, b).with(a.copy(title = "A2")))
        assertEquals("c", listOf(a, b, c).neighbour("b"))
        assertEquals("b", listOf(a, b, c).neighbour("c"))
        assertNull(listOf(a).neighbour("a"))
    }

    @Test fun theViewAsksForAPageThatFillsThePhone() {
        val size = checkNotNull(browserViewport(411f, 700f))
        assertEquals(411f / 700f, size.width.toFloat() / size.height, 0.003f)
        assertTrue(size.width in 320..767)
        assertEquals("?frameAck=1&viewport=${size.width}x${size.height}", browserViewOptions(size, emptySet()).query())
        assertEquals("", browserViewOptions(size, setOf("browser-view-viewport", "browser-view-frame-point")).query())
        assertNull(browserViewport(0f, 700f))
        assertEquals(320, checkNotNull(browserViewport(200f, 400f)).width)
    }
}
