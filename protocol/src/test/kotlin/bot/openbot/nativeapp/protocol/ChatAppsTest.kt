package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatAppsTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text).jsonObject

    @Test fun appRowParses() {
        val m = Message.from(json("""{"id":"m1","role":"bot","kind":"app","text":"Sales chart","app":{"v":1,"source":"html","title":"Sales","doc":"d1","rev":2,"bytes":1200,"height":300,"border":true,"network":{"connect":[],"resources":["https://cdn.example.com"]}}}"""))!!
        val app = m.app!!
        assertEquals("Sales", app.title); assertEquals(2, app.rev); assertEquals(300, app.height)
        assertEquals(listOf("https://cdn.example.com"), app.resources)
        assertTrue(m.isRichCard)
    }

    @Test fun appOnlyForAppRows() {
        val m = Message.from(json("""{"id":"m1","role":"bot","kind":"text","text":"x","app":{"title":"t"}}"""))!!
        assertNull(m.app)
    }

    @Test fun documentNeedsSrcdoc() {
        assertNull(AppDocument.from(json("""{"messageId":"m1"}""")))
        val doc = AppDocument.from(json("""{"v":1,"messageId":"m1","rev":0,"srcdoc":"<!DOCTYPE html>","csp":"x","network":{"connect":["https://api.example.com"],"resources":["https://*.cdn.net"]},"can":{"message":true,"openLinks":true,"modelContext":false,"serverTools":false,"serverResources":false},"blocked":{"reason":"signed-out","text":"Sign in again"}}"""))!!
        assertTrue(doc.canMessage); assertTrue(doc.canOpenLinks); assertFalse(doc.canContext)
        assertEquals("Sign in again", doc.blockedText)
        assertTrue(doc.allows("https://api.example.com/v1/x"))
        assertTrue(doc.allows("https://img.cdn.net/a.png"))
        assertFalse(doc.allows("https://cdn.net.evil.com/a.png"))
        assertFalse(doc.allows("http://api.example.com/v1"))
        assertFalse(doc.allows("https://evil.com/"))
        assertFalse(doc.allows("javascript:alert(1)"))
    }

    @Test fun pageMessagesParse() {
        assertEquals(AppHostWire.FromPage.Ready, AppHostWire.parse("""{"v":1,"type":"ready"}"""))
        assertEquals(AppHostWire.FromPage.Size(412), AppHostWire.parse("""{"v":1,"type":"size","height":412}"""))
        val call = AppHostWire.parse("""{"v":1,"type":"call","callId":"c1","op":"open-link","params":{"url":"https://x.com"}}""")
        assertIs<AppHostWire.FromPage.Call>(call)
        assertEquals("open-link", call.op); assertEquals("https://x.com", call.params.str("url"))
        assertNull(AppHostWire.parse("""{"v":2,"type":"ready"}"""))
        assertNull(AppHostWire.parse("not json"))
        assertEquals(AppHostWire.FromPage.TornDown, AppHostWire.parse("""{"v":1,"type":"torn-down"}"""))
    }

    @Test fun nativeMessagesMatchHostPage() {
        val load = json(AppHostWire.load(json("""{"messageId":"m1"}"""), JsonObject(emptyMap()), 720, 300, null, "1.2"))
        assertEquals("load", load["call"]!!.jsonPrimitive.content)
        val arg = load["args"]!!.jsonArray[0].jsonObject
        assertEquals(720, arg.obj("limits")!!.int("maxHeight"))
        assertEquals("1.2", arg.str("hostVersion"))
        val reply = json(AppHostWire.refuse("c9", AppHostWire.REFUSED, "Offline"))
        val args = reply["args"]!!.jsonArray
        assertEquals("c9", args[0].jsonPrimitive.content)
        assertEquals("Offline", args[1].jsonObject.obj("error")!!.str("message"))
        val ctx = AppHostWire.hostContext(true, 400, 720, "en-US", "UTC", mapOf("--color-text-primary" to "#fff"))
        assertEquals("dark", ctx.str("theme")); assertEquals("mobile", ctx.str("platform"))
    }
}
