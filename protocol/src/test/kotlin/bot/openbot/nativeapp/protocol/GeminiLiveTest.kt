package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GeminiLiveTest {
    @Test fun setupAsksForAudioWithTheBotTool() {
        val setup = WireJson.parseToJsonElement(GeminiLive.setup("gemini-live-x", "Rivet", "Kore")).jsonObject["setup"]!!.jsonObject
        assertEquals("models/gemini-live-x", setup["model"]!!.jsonPrimitive.content)
        assertEquals("AUDIO", setup["generationConfig"]!!.jsonObject["responseModalities"]!!.jsonArray[0].jsonPrimitive.content)
        val tool = setup["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray[0].jsonObject
        assertEquals(GeminiLive.ASK_TOOL, tool["name"]!!.jsonPrimitive.content)
        assertTrue(setup["systemInstruction"].toString().contains("Rivet"))
        assertEquals("models/m", WireJson.parseToJsonElement(GeminiLive.setup("models/m", "R", null)).jsonObject["setup"]!!.jsonObject["model"]!!.jsonPrimitive.content)
    }

    @Test fun socketKeyStaysOutOfUrl() {
        val request = GeminiLive.socketRequest("test-placeholder")
        assertNull(request.url.query)
        assertEquals("test-placeholder", request.header("x-goog-api-key"))
        assertEquals(GeminiLive.HOST, request.url.host)
        assertTrue(request.url.isHttps)
    }

    @Test fun parsesAudioTranscriptsInterruptionsAndCalls() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val audio = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"${Base64.getEncoder().encodeToString(pcm)}"}}]},"outputTranscription":{"text":"Hi"}}}"""
        val events = GeminiLive.parse(audio)
        assertEquals(GeminiLive.Event.Said("Hi"), events[0])
        assertContentEquals(pcm, (events[1] as GeminiLive.Event.Audio).pcm)
        assertEquals(listOf(GeminiLive.Event.Interrupted, GeminiLive.Event.TurnComplete), GeminiLive.parse("""{"serverContent":{"interrupted":true,"turnComplete":true}}"""))
        assertEquals(listOf(GeminiLive.Event.Ready), GeminiLive.parse("""{"setupComplete":{}}"""))
        val call = GeminiLive.parse("""{"toolCall":{"functionCalls":[{"id":"c1","name":"ask_agent","args":{"request":" what's on today "}}]}}""").single() as GeminiLive.Event.Call
        assertEquals("what's on today", GeminiLive.request(call))
        assertNull(GeminiLive.request(call.copy(name = "other")))
        assertEquals(listOf(GeminiLive.Event.Cancelled(listOf("c1"))), GeminiLive.parse("""{"toolCallCancellation":{"ids":["c1"]}}"""))
        assertEquals(emptyList(), GeminiLive.parse("not json"))
    }

    @Test fun messagesAreWellFormed() {
        val audio = WireJson.parseToJsonElement(GeminiLive.audio(byteArrayOf(9, 9, 9), 2)).jsonObject["realtimeInput"]!!.jsonObject["audio"]!!.jsonObject
        assertEquals("audio/pcm;rate=16000", audio["mimeType"]!!.jsonPrimitive.content)
        assertContentEquals(byteArrayOf(9, 9), Base64.getDecoder().decode(audio["data"]!!.jsonPrimitive.content))
        val response = WireJson.parseToJsonElement(GeminiLive.toolResponse("c1", "ask_agent", "done")).jsonObject["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("done", response["response"]!!.jsonObject["output"]!!.jsonPrimitive.content)
        assertTrue(GeminiLive.toolResponse("c1", "ask_agent", "no", failed = true).contains("\"error\":\"no\""))
    }

    @Test fun keepsOnlyLiveModels() {
        val models = WireJson.parseToJsonElement(
            """[{"name":"models/a","supportedGenerationMethods":["generateContent"]},{"name":"models/live-1","supportedGenerationMethods":["bidiGenerateContent"]}]""",
        ).jsonArray
        assertEquals(listOf("live-1"), GeminiLive.liveModelNames(models))
    }
}
