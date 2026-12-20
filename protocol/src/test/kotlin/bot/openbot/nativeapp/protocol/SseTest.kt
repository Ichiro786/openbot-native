package bot.openbot.nativeapp.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class SseTest {
    @Test fun parsesIdsDataAndComments() {
        val text = ": ping\n\nid: 7\ndata: {\"kind\":\"hello\"}\n\ndata: a\ndata: b\n\n"
        val events = Sse.events(text.lineSequence()).toList()
        assertEquals(listOf(SseEvent("7", "{\"kind\":\"hello\"}"), SseEvent("7", "a\nb")), events)
    }

    @Test fun framesParse() {
        val hello = Frame.parse(WireJson.parseToJsonElement("{\"kind\":\"hello\",\"cursor\":\"c1\",\"resumed\":true}") as kotlinx.serialization.json.JsonObject)
        assertEquals(Frame.Hello("c1", true), hello)
        val delta = Frame.parse(WireJson.parseToJsonElement("{\"kind\":\"runtime\",\"event\":{\"type\":\"content.delta\",\"threadId\":\"t\",\"streamKind\":\"assistant_text\",\"delta\":\"hi\"}}") as kotlinx.serialization.json.JsonObject)
        assertEquals("hi", (delta as Frame.Runtime).delta)
    }
}
