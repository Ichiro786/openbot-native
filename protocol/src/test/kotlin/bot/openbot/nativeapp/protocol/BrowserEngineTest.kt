package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BrowserEngineTest {
    private fun parse(s: String) = BrowserEngine.from(Json.parseToJsonElement(s).jsonObject)

    @Test fun readyOnlyWhenInstalledAndIdle() {
        assertTrue(parse("""{"kind":"engine","version":"1"}""")!!.ready)
        assertFalse(parse("""{"kind":"engine","installing":true}""")!!.ready)
        val missing = parse("""{"kind":"unavailable","reason":"No Chromium","installable":true,"installError":"disk full"}""")!!
        assertFalse(missing.ready); assertTrue(missing.installable)
        assertEquals("disk full", missing.error); assertEquals("No Chromium", missing.reason)
        assertFalse(parse("""{"kind":"unavailable","installable":false}""")!!.installable)
        assertNull(BrowserEngine.from(null as JsonObject?))
    }

    @Test fun recognisesTheMissingBrowserAnswer() {
        assertTrue(BrowserEngine.missing("Install the browser first."))
        assertFalse(BrowserEngine.missing("The workspace answered 502"))
        assertFalse(BrowserEngine.missing(null))
    }

    /** A ready engine with no Chrome to start still refuses the live view with "Install the browser first.". */
    @Test fun aReadyEngineWithoutChromeSaysWhatIsMissing() {
        val engine = parse("""{"kind":"engine","version":"1","noBrowser":true}""")!!
        assertTrue(engine.ready); assertTrue(engine.noChrome)
        assertTrue("Chrome" in engine.cannotStart)
        val box = parse("""{"kind":"engine","version":"1"}""")!!
        assertFalse(box.noChrome)
        assertTrue("own computer" in box.cannotStart)
    }

    @Test fun aStartingBrowserIsNeverCutForSilence() {
        // before ready the workspace sends one "waiting" and nothing else while Chrome starts
        assertEquals(LiveWatch.Verdict.Fine, LiveWatch.verdict(ready = false, sinceHeardMs = 60_000, sinceOpenedMs = 60_000))
        assertEquals(LiveWatch.Verdict.NeverStarted, LiveWatch.verdict(ready = false, sinceHeardMs = 90_000, sinceOpenedMs = LiveWatch.START_MS + 1))
        // a ready view hears a heartbeat every 10 s
        assertEquals(LiveWatch.Verdict.Fine, LiveWatch.verdict(ready = true, sinceHeardMs = 12_000, sinceOpenedMs = 300_000))
        assertEquals(LiveWatch.Verdict.Quiet, LiveWatch.verdict(ready = true, sinceHeardMs = LiveWatch.SILENT_MS + 1, sinceOpenedMs = 300_000))
        // the start limit sits under the transports' own limits on a silent stream, so the view, not a timeout, decides
        assertTrue(LiveWatch.START_MS < LiveWatch.LIVE_TIMEOUT_MS)
        assertTrue(LiveWatch.START_MS < 90_000)
    }
}
