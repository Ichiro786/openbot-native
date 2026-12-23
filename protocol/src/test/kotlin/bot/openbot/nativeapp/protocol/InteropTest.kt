package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import java.io.File
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** Against `tools/phone-fixture.ts`, an isolated workspace: run with `-Dopenbot.fixture=<its json>`. */
class InteropTest {
    private val fixture: JsonObject? = System.getProperty("theme.fixture")?.takeIf { it.isNotEmpty() }?.let { WireJson.parseToJsonElement(File(it).readText()).jsonObject }
    private val device = DeviceInfo("Interop test phone", "native-test", UUID.randomUUID().toString())

    /** The companion link redeems once; every test that needs it shares the phone it paired. */
    private suspend fun companion(f: JsonObject): Paired = paired ?: run {
        val payload = assertNotNull(Links.parseMobileLink(f.str("companionLink")!!))
        val local = payload.copy(via = payload.via.filterIsInstance<Route.Local>())
        assertTrue(local.via.isNotEmpty())
        Pairing.redeem(local, UUID.randomUUID().toString(), device, null).also { paired = it }
    }

    companion object {
        private var paired: Paired? = null
    }

    private suspend fun chat(connected: Connected, botId: String, label: String) {
        val bot = assertNotNull(connected.snapshot.bots.firstOrNull { it.id == botId }, "the fixture's bot is listed")
        val client = connected.client
        val text = "hello from the native $label phone"
        val reply = kotlinx.coroutines.coroutineScope {
            val hello = kotlinx.coroutines.CompletableDeferred<Unit>()
            val heard = async {
                client.events(connected.snapshot.cursor).mapNotNull { (_, frame) ->
                    if (frame is Frame.Hello) hello.complete(Unit)
                    (frame as? Frame.MessageAdded)?.takeIf { it.threadId == bot.threadId && !it.message.isUser && it.message.text.isNotEmpty() && it.message.kind != "activity" }
                }.first()
            }
            withTimeout(15_000) { hello.await() }
            client.send(bot.id, null, bot.threadId, text)
            withTimeout(60_000) { heard.await() }
        }
        assertTrue(reply.message.text.isNotEmpty())
        val upload = client.upload("native-note.txt", "text/plain", ByteArray(200_000) { (it % 26 + 97).toByte() })
        assertTrue(upload.path.isNotEmpty(), "upload saved")
        val hits = client.search("native $label")
        assertTrue(hits.isNotEmpty(), "search finds the sent message")
    }

    /** What Settings, Providers shows and does, as a paired phone may: list, check, refresh models, start a sign-in. */
    @Test fun providers() = runBlocking {
        val f = fixture
        assumeTrue("no fixture", f != null)
        val client = Connector(companion(f!!).place, companion(f).token, null).connect().client
        val list = client.providers()
        val claude = assertNotNull(list.firstOrNull { it.id == "claude" }, "the fixture's engine is listed")
        assertTrue(claude.ready && claude.models > 0)
        assertEquals(SignIn.PasteCode, claude.signIn)
        assertTrue(list.none { it.driver == "not-a-real-driver" }, "unknown drivers are left out")
        assertTrue(list.any { it.keyed && !it.ready }, "a provider waiting for its API key is listed")
        assertEquals(true, client.checkProvider("claude").getOrThrow())
        client.refreshProviderModels("claude")
        assertNotNull(client.startSignIn("claude"))
        val chatgpt = list.firstOrNull { it.id == "chatgpt" }
        if (chatgpt != null) {
            assertEquals(SignIn.OnComputer, chatgpt.signIn)
            assertEquals(403, assertFailsWith<HttpError> { client.startSignIn("chatgpt") }.status)
        }
    }

    @Test fun companionRoute() = runBlocking {
        val f = fixture
        assumeTrue("no fixture", f != null)
        val paired = companion(f!!)
        assertEquals("companion", paired.place.transport)
        assertTrue(paired.token.startsWith("openbot_sess_"))
        val connected = Connector(paired.place, paired.token, null).connect()
        chat(connected, f.str("botId")!!, "companion")
        connected.client.transport.close()
    }

    /**
     * The bot's real browser (the fixture's Chrome) through the phone's own client: the page takes the panel's shape at a
     * desktop width, a take makes this phone the driver, a resize reshapes the page, and a release leaves nobody holding it.
     */
    @Test fun liveBrowser() = runBlocking {
        val f = fixture
        assumeTrue("no fixture", f != null)
        assumeTrue("the fixture has no browser", f!!.bool("browser") == true)
        val paired = companion(f)
        val client = Connector(paired.place, paired.token, null).connect().client
        val botId = f.str("botId")!!
        val events = kotlinx.coroutines.channels.Channel<LiveEvent>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        val stream = launch(kotlinx.coroutines.Dispatchers.IO) { client.browserLive(botId, 412, 700, null, null).collect { events.send(it) } }
        var viewer = ""
        suspend fun until(what: String, ms: Long = 60_000, ok: (LiveEvent) -> Boolean): LiveEvent = withTimeout(ms) {
            var found: LiveEvent? = null
            while (found == null) {
                val event = events.receive()
                if (event is LiveEvent.Ready) viewer = event.viewerId
                if (event is LiveEvent.Frame && viewer.isNotEmpty()) launch { client.browserAction(botId, viewer, kotlinx.serialization.json.buildJsonObject { put("type", "ack"); put("seq", event.seq) }) }
                if (event is LiveEvent.Failed) error("$what: the browser failed: ${event.message}")
                if (ok(event)) found = event
            }
            found
        }
        until("ready") { it is LiveEvent.Ready }
        client.browserAction(botId, viewer, BrowserInput.simple("take"))
        until("this phone drives") { it is LiveEvent.Control && it.controller == Controller.You }
        client.browserAction(botId, viewer, BrowserInput.resize(412, 700))
        until("a 412×700 panel gets a 1280×2175 page") { it is LiveEvent.Frame && it.deviceWidth == 1280 && it.deviceHeight == 2175 }
        client.browserAction(botId, viewer, BrowserInput.resize(800, 380))
        until("a frame in the new shape") { it is LiveEvent.Frame && it.deviceHeight == 608 }
        client.browserAction(botId, viewer, BrowserInput.simple("release"))
        until("nobody holds it after release") { it is LiveEvent.Control && it.controller == Controller.Unclaimed }
        stream.cancel()
        client.transport.close()
    }

    /** One phone-sized live view of the fixture's browser, held by this client, with what it has heard so far. */
    private class LiveView(private val client: WorkspaceClient, private val botId: String, private val scope: kotlinx.coroutines.CoroutineScope) {
        private val events = kotlinx.coroutines.channels.Channel<LiveEvent>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        private val stream = scope.launch(kotlinx.coroutines.Dispatchers.IO) { client.browserLive(botId, 412, 700, null, null).collect { events.send(it) } }
        private val began = System.currentTimeMillis()
        private val heard = mutableListOf<String>()
        private val pages = File(System.getProperty("theme.interopPages") ?: "build/interop-pages").apply { mkdirs() }
        var viewer = ""
        var titles = listOf<String>()
        var tabs = listOf<BrowserTab>()
        var frame: ByteArray? = null
        var page = 0 to 0
        val addresses = mutableListOf<String>()

        suspend fun watch(what: String, ok: () -> Boolean) {
            while (!ok()) {
                when (val event = events.receive()) {
                    is LiveEvent.Ready -> viewer = event.viewerId
                    is LiveEvent.Tabs -> {
                        tabs = event.tabs
                        titles = event.tabs.filter { it.active }.map { it.title }
                        addresses += event.tabs.filter { it.active }.map { it.url }
                        heard += "${System.currentTimeMillis() - began}ms tabs ${event.tabs.map { "${it.title} @ ${it.url.take(48)}${if (it.active) " *" else ""}" }}"
                    }
                    is LiveEvent.Frame -> {
                        frame = event.jpeg
                        page = (event.deviceWidth ?: 0) to (event.deviceHeight ?: 0)
                        if (viewer.isNotEmpty()) scope.launch { client.browserAction(botId, viewer, buildJsonObject { put("type", "ack"); put("seq", event.seq) }) }
                    }
                    is LiveEvent.Url -> {
                        addresses += event.url
                        heard += "${System.currentTimeMillis() - began}ms url ${event.url.take(64)}"
                    }
                    is LiveEvent.Failed -> error("$what: the browser failed: ${event.message}")
                    else -> Unit
                }
            }
        }

        suspend fun until(what: String, ms: Long = 60_000, ok: () -> Boolean) {
            kotlinx.coroutines.withTimeoutOrNull(ms) { watch(what, ok) } ?: throw AssertionError("$what; the tab reads $titles\n" + heard.takeLast(30).joinToString("\n"))
        }

        suspend fun settle(ms: Long) { kotlinx.coroutines.withTimeoutOrNull(ms) { watch("settling") { false } } }

        suspend fun send(inputs: List<JsonObject>) = inputs.forEach { client.browserAction(botId, viewer, it) }

        fun keep(name: String) { frame?.let { File(pages, "$name.jpg").writeBytes(it) } }

        /** Takes the browser as a 412×700 phone and leaves it one tab, whatever the tests before left. A page is known by its address: a slow or new tab's title can lag, and a 504 from a slow load still leaves it loading. */
        suspend fun open(url: String, newTab: Boolean = false, title: (String) -> Boolean) {
            until("ready") { viewer.isNotEmpty() }
            client.browserAction(botId, viewer, BrowserInput.simple("take"))
            client.browserAction(botId, viewer, BrowserInput.resize(412, 700))
            until("the tabs") { tabs.isNotEmpty() }
            tabs.filter { !it.active }.forEach { client.browserAction(botId, viewer, BrowserInput.tab("tab-close", it.id)) }
            until("one tab is left") { tabs.size == 1 }
            titles = emptyList()
            val before = addresses.size
            try {
                client.browserAction(botId, viewer, if (newTab) BrowserInput.newTab(url) else BrowserInput.navigate(url))
            } catch (e: HttpError) {
                if (e.status != 504) throw e
            }
            until("$url opened") { addresses.drop(before).any { it.startsWith(url) } || titles.any(title) }
            settle(2_000)
        }

        suspend fun close() {
            client.browserAction(botId, viewer, BrowserInput.simple("release"))
            stream.cancel()
        }
    }

    private suspend fun liveView(f: JsonObject, scope: kotlinx.coroutines.CoroutineScope): Pair<WorkspaceClient, LiveView> {
        val client = Connector(companion(f).place, companion(f).token, null).connect().client
        return client to LiveView(client, f.str("botId")!!, scope)
    }

    /** Typing and Return reach the focused field of a real page once each: Google's search box, through the phone's client. */
    @Test fun typingReachesThePage() = searches("openbotinterop", keyboardOpen = false)

    /** The same with the page as short as the phone's keyboard leaves it, and Return as soon after the text as the phone sends it. */
    @Test fun typingReachesAPageAboveTheKeyboard() = searches("openbotkeyboard", keyboardOpen = true)

    /** The same in a tab the start page opened, as a phone that sees no tabs yet opens it. */
    @Test fun typingReachesANewTab() = searches("openbotnewtab", keyboardOpen = true, newTab = true)

    /** The same with the keyboard's resize landing between the text and Return, as it can when the keyboard opens late. */
    @Test fun typingSurvivesAResizeBeforeReturn() = searches("openbotresize", keyboardOpen = false, resizeBeforeReturn = true)

    private fun searches(word: String, keyboardOpen: Boolean, newTab: Boolean = false, resizeBeforeReturn: Boolean = false) = runBlocking {
        val f = fixture
        assumeTrue("no fixture", f != null)
        assumeTrue("the fixture has no browser", f!!.bool("browser") == true)
        val (client, view) = liveView(f, this)
        view.open(START_PAGE, newTab) { it == "Google" }
        if (keyboardOpen) {
            view.send(listOf(BrowserInput.resize(412, 380)))
            view.settle(1_000)
        }
        view.send(BrowserInput.text(word))
        view.settle(if (keyboardOpen) 500 else 2_000)
        if (resizeBeforeReturn) {
            view.send(listOf(BrowserInput.resize(412, 380)))
            view.settle(600)
        }
        view.keep("$word-typed")
        assertNotNull(view.frame, "a frame of the typed page")
        view.send(BrowserInput.key(BrowserInput.Key.Enter))
        try {
            view.until("Return searched for what was typed") { view.addresses.any { word in it } }
        } finally {
            view.keep("$word-return")
        }
        view.close()
        client.transport.close()
    }

    /** A click on a real page's link, sent as the phone sends a tap, follows the link. */
    @Test fun aClickFollowsALink() = runBlocking {
        val f = fixture
        assumeTrue("no fixture", f != null)
        assumeTrue("the fixture has no browser", f!!.bool("browser") == true)
        val (client, view) = liveView(f, this)
        view.open("https://example.com/") { it.isNotBlank() && it != "Google" }
        view.keep("before-click")
        val seen = assertNotNull(blueAt(assertNotNull(view.frame, "a frame of example.com")), "example.com shows a link")
        val link = seen.first * view.page.first to seen.second * view.page.second
        val at = view.addresses.size
        view.send(listOf(
            BrowserInput.mouse("mouseMoved", link.first, link.second),
            BrowserInput.mouse("mousePressed", link.first, link.second),
            BrowserInput.mouse("mouseReleased", link.first, link.second),
        ))
        try {
            view.until("a click at ${link.first.toInt()},${link.second.toInt()} followed the link") { view.addresses.drop(at).any { "example.com" !in it } }
        } finally {
            view.keep("after-click")
        }
        view.close()
        client.transport.close()
    }

    /** The median of a frame's link-blue pixels, as fractions of the frame's width and height. */
    private fun blueAt(jpeg: ByteArray): Pair<Float, Float>? {
        val image = javax.imageio.ImageIO.read(jpeg.inputStream())
        val xs = mutableListOf<Int>(); val ys = mutableListOf<Int>()
        for (y in 0 until image.height) for (x in 0 until image.width) {
            val p = image.getRGB(x, y)
            val r = p shr 16 and 255; val g = p shr 8 and 255; val b = p and 255
            if (b - r > 45 && b - g > 30 && b > 90) { xs += x; ys += y }
        }
        return if (xs.size < 12) null else xs.sorted()[xs.size / 2].toFloat() / image.width to ys.sorted()[ys.size / 2].toFloat() / image.height
    }

    @Test fun typedCodeOverTheRelay() = runBlocking {
        val f = fixture
        assumeTrue("no fixture", f != null)
        val code = f!!.obj("relay")!!.str("code")
        assumeTrue("no typed code", code != null)
        val payload = Pairing.resolveTypedCode(code!!, f.str("relayBase")!!)
        assertEquals(Links.parseMobileLink(f.obj("relay")!!.str("link")!!), payload)
        val relayOnly = payload.copy(via = payload.via.filterIsInstance<Route.Relay>())
        val keys = Codec.createRelaySecrets()
        val paired = Pairing.redeem(relayOnly, UUID.randomUUID().toString(), device, keys)
        assertNotNull(paired.place.agentPub, "redeem gave the phone its own relay channel")
        val connected = Connector(paired.place.copy(via = emptyList(), origin = null), paired.token, keys).connect()
        assertEquals("relay", connected.route)
        chat(connected, f.str("botId")!!, "relay")
        val routes = connected.client.routes()
        assertNotNull(routes.relay)
        connected.client.transport.close()
    }

    /**
     * A view the phone leaves (back, background, a reconnect) must stop counting against the browser's views: the
     * workspace allows two per browser, and a third answers "Too many browser views are open". Five views in a row,
     * each left as the phone leaves it, must each get ready, on every route the phone can take.
     */
    @Test fun leftViewsFreeTheirPlaceDirect() = leftViews { f -> WorkspaceClient(DirectTransport(f.str("harness")!!, null, "direct")) }

    @Test fun leftViewsFreeTheirPlaceThroughTheCompanion() = leftViews { f -> Connector(companion(f).place, companion(f).token, null).connect().client }

    @Test fun leftViewsFreeTheirPlaceOverTheRelay() = leftViews { f ->
        val code = f.obj("relay")?.str("code")
        assumeTrue("no typed code", code != null)
        val payload = Pairing.resolveTypedCode(code!!, f.str("relayBase")!!)
        val keys = Codec.createRelaySecrets()
        val paired = Pairing.redeem(payload.copy(via = payload.via.filterIsInstance<Route.Relay>()), UUID.randomUUID().toString(), device, keys)
        val connected = Connector(paired.place.copy(via = emptyList(), origin = null), paired.token, keys).connect()
        assertEquals("relay", connected.route)
        connected.client
    }

    private fun leftViews(connect: suspend (JsonObject) -> WorkspaceClient) = runBlocking {
        val f = fixture
        assumeTrue("no fixture", f != null)
        assumeTrue("the fixture has no browser", f!!.bool("browser") == true)
        val client = connect(f)
        val botId = f.str("botId")!!
        repeat(5) { round ->
            val ready = kotlinx.coroutines.CompletableDeferred<LiveEvent>()
            val stream = launch(kotlinx.coroutines.Dispatchers.IO) {
                client.browserLive(botId, 412, 700, null, null).collect { if (it is LiveEvent.Ready || it is LiveEvent.Failed) ready.complete(it) }
            }
            val event = withTimeout(90_000) { ready.await() }
            assertTrue(event is LiveEvent.Ready, "view ${round + 1} got ready; it heard ${(event as? LiveEvent.Failed)?.message}")
            stream.cancel()
            stream.join()
        }
        client.transport.close()
    }
}
