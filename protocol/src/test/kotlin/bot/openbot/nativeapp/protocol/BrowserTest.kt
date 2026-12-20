package bot.openbot.nativeapp.protocol

import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

class BrowserTest {
    @Test fun namedEventsKeepTheirName() {
        val text = "event: ready\ndata: {\"viewerId\":\"v1\",\"inputBatch\":200}\n\nevent: heartbeat\ndata: {}\n\ndata: plain\n\n"
        val events = Sse.events(text.lineSequence()).toList()
        assertEquals(listOf("ready", "heartbeat", "message"), events.map { it.event })
        val ready = LiveEvent.parse(events[0].event, events[0].data)
        assertEquals(LiveEvent.Ready("v1", 64), ready)
    }

    @Test fun framesDecodeWithTheirDeviceSize() {
        val jpeg = intArrayOf(0xFF, 0xD8, 0xFF, 0xC0, 0, 17, 8, 0, 200, 1, 64, 3).map { it.toByte() }.toByteArray()
        val data = "{\"data\":\"${Base64.getEncoder().encodeToString(jpeg)}\",\"seq\":9,\"metadata\":{\"deviceWidth\":1280,\"deviceHeight\":800}}"
        val frame = assertIs<LiveEvent.Frame>(LiveEvent.parse("frame", data))
        assertEquals(9L, frame.seq)
        assertEquals(1280, frame.deviceWidth)
        assertEquals(320 to 200, jpegSize(frame.jpeg))
        assertNull(LiveEvent.parse("frame", "{\"seq\":1}"))
    }

    @Test fun controlNamesWhoDrives() {
        assertEquals(Controller.You, (LiveEvent.parse("control", "{\"held\":true,\"owned\":true,\"controlling\":true}") as LiveEvent.Control).controller)
        assertEquals(Controller.Agent, (LiveEvent.parse("control", "{\"held\":true,\"owned\":true}") as LiveEvent.Control).controller)
        assertEquals(Controller.Unclaimed, (LiveEvent.parse("control", "{\"held\":false,\"owned\":true,\"controlling\":true}") as LiveEvent.Control).controller)
        assertEquals(Controller.AnotherViewer, (LiveEvent.parse("control", "{\"held\":true}") as LiveEvent.Control).controller)
        val dialog = LiveEvent.parse("control", "{\"dialog\":{\"type\":\"prompt\",\"message\":\"Name?\",\"defaultValue\":\"\"}}") as LiveEvent.Control
        assertEquals(BrowserDialog("prompt", "Name?", ""), dialog.dialog)
        assertEquals(LiveEvent.Failed(true, "asleep", true), LiveEvent.parse("error", "{\"retryable\":true,\"message\":\"asleep\",\"asleep\":true}"))
    }

    @Test fun movesCoalesceAndInputsBatch() {
        val queue = mutableListOf<JsonObject>()
        BrowserInput.coalesce(queue, BrowserInput.mouse("mouseMoved", 1f, 1f))
        BrowserInput.coalesce(queue, BrowserInput.mouse("mouseMoved", 5f, 6f))
        assertEquals(1, queue.size)
        assertEquals("5.0", queue[0]["x"].toString())
        BrowserInput.coalesce(queue, BrowserInput.wheel(5f, 6f, 0f, 80f))
        BrowserInput.coalesce(queue, BrowserInput.wheel(5f, 6f, 0f, 80f))
        assertEquals("160.0", queue[1]["deltaY"].toString())
        BrowserInput.key(BrowserInput.Key.Enter).forEach { BrowserInput.coalesce(queue, it) }
        queue.add(BrowserInput.simple("reload"))
        val batch = BrowserInput.take(queue, 64)!!.jsonObject
        assertEquals("\"input_batch\"", batch["type"].toString())
        assertEquals(2, batch["events"]!!.jsonArray.size)
        // A commit key (Return) starts its own batch so the page settles on preceding input first.
        val commit = BrowserInput.take(queue, 64)!!.jsonObject
        assertEquals(2, commit["events"]!!.jsonArray.size)
        assertEquals("\"reload\"", BrowserInput.take(queue, 64)!!.jsonObject["type"].toString())
        assertNull(BrowserInput.take(queue, 64))
    }

    @Test fun longTextSplitsIntoChunks() {
        val chunks = BrowserInput.text("a".repeat(BrowserInput.CHAR_LIMIT * 2 + 1))
        assertEquals(3, chunks.size)
        assertTrue(chunks.all { it.toString().length < BrowserInput.BATCH_BYTES })
    }

    @Test fun reactionsTally() {
        val message = Message.from(WireJson.parseToJsonElement(
            "{\"id\":\"m\",\"reactions\":[{\"emoji\":\"👍\",\"by\":\"user\"},{\"emoji\":\"👍\",\"by\":\"bot:a\"},{\"emoji\":\"🎉\",\"by\":\"bot:a\"}]}",
        ).jsonObject)!!
        assertEquals(setOf("👍"), message.mine)
        assertEquals(listOf(Triple("👍", 2, true), Triple("🎉", 1, false)), message.reactions.tally())
    }

    @Test fun blankPages() {
        assertTrue(blankPage(""))
        assertTrue(blankPage("about:blank"))
        assertTrue(blankPage("chrome://newtab/"))
        assertTrue(blankPage("chrome://new-tab-page/"))
        assertFalse(blankPage("https://example.com/"))
    }

    @Test fun typedAddresses() {
        assertEquals("https://example.com", addressTarget(" example.com "))
        assertEquals("http://a.test/x", addressTarget("http://a.test/x"))
        assertEquals("https://www.google.com/search?q=pixel+art+cats", addressTarget("pixel art cats"))
        assertEquals(null, addressTarget("   "))
    }

    @Test fun theTypingFieldSendsOnlyWhatChanged() {
        val s = " "
        assertEquals(TypedEdit(0, "pixel art", false), typedEdit(s, " pixel art", s))
        assertEquals(TypedEdit(0, "", false), typedEdit(" pixel art", " pixel art", s), "the same text delivered twice types nothing")
        assertEquals(TypedEdit(0, "l", false), typedEdit(" pixe", " pixel", s))
        assertEquals(TypedEdit(1, "t", false), typedEdit(" pixel arr", " pixel art", s), "a revised word erases back to where it differs")
        assertEquals(TypedEdit(1, "", false), typedEdit(" pixel", " pixe", s))
        assertEquals(TypedEdit(1, "", true), typedEdit(s, "", s), "deleting the sentinel erases one key on the page and starts over")
        assertEquals(TypedEdit(0, "go\n", true), typedEdit(s, " go\n", s))
    }

    @Test fun aRequestIsDescribedWithoutWhatWasTyped() {
        val typed = BrowserInput.text("hunter2 secret").single()
        assertEquals("text of 14", BrowserInput.describe(typed))
        assertEquals("keyDown Enter", BrowserInput.describe(BrowserInput.key(BrowserInput.Key.Enter).first()))
        assertEquals("mousePressed at 542,939", BrowserInput.describe(BrowserInput.mouse("mousePressed", 542.5f, 939.2f)))
        val batch = buildJsonObject { put("type", "input_batch"); put("events", JsonArray(listOf(typed) + BrowserInput.key(BrowserInput.Key.Enter))) }
        val said = BrowserInput.describe(batch)
        assertEquals("batch of 3: text of 14, keyDown Enter, keyUp Enter", said)
        assertFalse("hunter2" in said)
        assertEquals("navigate", BrowserInput.describe(BrowserInput.navigate("https://example.com/?token=abc")))
    }
}
