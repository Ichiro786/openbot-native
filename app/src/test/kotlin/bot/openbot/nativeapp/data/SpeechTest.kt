package bot.openbot.nativeapp.data

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okio.Buffer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class SpeechTest {
    private lateinit var server: HttpServer
    private val asked = CopyOnWriteArrayList<Triple<String, String?, String>>()
    private val base get() = "http://127.0.0.1:${server.address.port}"

    private fun answer(path: String, status: Int, body: ByteArray, location: String? = null) = server.createContext(path) { call ->
        asked += Triple(call.requestURI.toString(), call.requestHeaders.getFirst("Authorization") ?: call.requestHeaders.getFirst("xi-api-key"), call.requestBody.readBytes().decodeToString())
        location?.let { call.responseHeaders.add("Location", it) }
        call.sendResponseHeaders(status, body.size.toLong().takeIf { it > 0 } ?: -1)
        call.responseBody.use { it.write(body) }
    }
    private fun client() = SpeechClient(OkHttpClient.Builder().followRedirects(false).build(), base.toHttpUrl(), "$base/groq".toHttpUrl())
    private fun wav(rate: Int = 22_050, pcm: ByteArray = ByteArray(9_001 / 2 * 2) { it.toByte() }): ByteArray = Buffer()
        .writeUtf8("RIFF").writeIntLe(36 + pcm.size).writeUtf8("WAVE").writeUtf8("LIST").writeIntLe(3).write(byteArrayOf(1, 2, 3, 0))
        .writeUtf8("fmt ").writeIntLe(16).writeShortLe(1).writeShortLe(1).writeIntLe(rate).writeIntLe(rate * 2).writeShortLe(2).writeShortLe(16)
        .writeUtf8("data").writeIntLe(-1).write(pcm).readByteArray()

    @Before fun open() { server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { start() } }
    @After fun close() = server.stop(0)

    @Test fun `a removed key puts the phone back in charge`() {
        val config = SpeechConfig(ReadWith.ElevenLabs, HearWith.Groq)
        assertEquals(ReadWith.Phone, config.reader())
        assertEquals(HearWith.Phone, config.listener(true))
        assertEquals(ReadWith.ElevenLabs, config.copy(elevenKey = "k").reader())
        assertEquals(HearWith.Phone, SpeechConfig(hear = HearWith.Host).listener(false))
        assertFalse(config.copy(elevenKey = "secret", groqKey = "secret", server = VoiceServer("a", "secret")).toString().contains("secret"))
    }

    @Test fun `models are sorted by what they do`() {
        val models = voiceModels(Json.parseToJsonElement("""{"data":[{"id":"Systran/faster-whisper-small","task":"automatic-speech-recognition"},{"id":"speaches-ai/Kokoro-82M"},{"id":"gpt-4o-realtime-preview"},{"id":"llama-3"},{"id":3}]}"""))!!
        assertEquals(listOf("Systran/faster-whisper-small"), models.hearing)
        assertEquals(listOf("speaches-ai/Kokoro-82M"), models.speech)
        assertEquals(listOf("llama-3"), models.other)
        assertEquals("autumn", models.voicesFor("canopylabs/orpheus-v1-english").first())
        assertEquals(listOf("af_heart", "b"), voiceNames(Json.parseToJsonElement("""{"voices":["af_heart",{"voice_id":"b","name":"Bee"},"af_heart",{}]}""")))
        assertNull(voiceModels(Json.parseToJsonElement("[]")))
    }

    @Test fun `long text for Orpheus is cut at sentences and loses nothing`() {
        val text = List(12) { "This is sentence number $it of the reply." }.joinToString(" ")
        val parts = spokenParts("canopylabs/orpheus-v1-english", text)
        assertTrue(parts.all { it.length <= 200 && it.endsWith(".") })
        assertEquals(text, parts.joinToString(" "))
        assertEquals(listOf(text), spokenParts("kokoro", text))
        assertEquals(450, spokenParts("canopylabs/orpheus-v1-english", "x".repeat(450)).sumOf { it.length })
    }

    @Test fun `only words are read aloud`() = assertEquals("Title Run it. See the guide now", spokenText("# Title\n```kotlin\nval x = 1\n```\n**Run** it. See [the guide](https://a.b/c) https://x.y/z now").replace(Regex("\\s+"), " "))

    @Test fun `ElevenLabs voices come from every page`(): Unit = runBlocking {
        server.createContext("/v2/voices") { call ->
            val body = if ("next_page_token" in call.requestURI.query) """{"voices":[{"voice_id":"2","name":"Two"}],"has_more":false}""" else """{"voices":[{"voice_id":"1","name":"One"}],"has_more":true,"next_page_token":"t"}"""
            call.sendResponseHeaders(200, body.length.toLong()); call.responseBody.use { it.write(body.toByteArray()) }
        }
        assertEquals(listOf("1" to "One", "2" to "Two"), client().elevenVoices("key"))
    }

    @Test fun `speech arrives in whole samples and in order`(): Unit = runBlocking {
        val pcm = ByteArray(50_000) { (it * 7).toByte() }
        answer("/v1/audio/speech", 200, wav(pcm = pcm))
        val heard = Buffer(); var rate = 0
        client().speak(SpeechConfig(ReadWith.Server, server = VoiceServer("$base/v1/", "k", "kokoro", "af_heart")), "Hello") { at, channels, bytes, size -> rate = at; assertEquals(1, channels); assertEquals(0, size % 2); heard.write(bytes, 0, size) }
        assertEquals(22_050, rate)
        assertArrayEquals(pcm, heard.readByteArray())
        assertEquals("Bearer k", asked.single().second)
        assertEquals("/v1/audio/speech", asked.single().first)
        assertEquals("""{"model":"kokoro","input":"Hello","voice":"af_heart","response_format":"wav"}""", asked.single().third)
    }

    @Test fun `dictation goes to the chosen service only`(): Unit = runBlocking {
        answer("/groq/audio/transcriptions", 200, """{"text":" hello there "}""".toByteArray())
        assertEquals("hello there", client().hear(SpeechConfig(hear = HearWith.Groq, groqKey = "g", elevenKey = "e"), byteArrayOf(1), "en"))
        val sent = asked.single()
        assertEquals("Bearer g", sent.second)
        assertTrue("whisper-large-v3-turbo" in sent.third && "name=\"language\"" in sent.third)
    }

    @Test fun `a refusal is explained and a redirect is not followed with the key`(): Unit = runBlocking {
        answer("/v1/text-to-speech", 401, """{"detail":{"status":"missing_permissions","message":"key abc"}}""".toByteArray())
        val eleven = runCatching { client().speak(SpeechConfig(ReadWith.ElevenLabs, elevenKey = "abc"), "Hi") { _, _, _, _ -> } }.exceptionOrNull() as SpeechFailure
        assertTrue("allowed" in eleven.message!! && "abc" !in eleven.message!!)
        answer("/r/models", 302, ByteArray(0), "$base/v1/models")
        answer("/v1/models", 200, """{"data":[{"id":"whisper-1"}]}""".toByteArray())
        val moved = runCatching { client().models(VoiceServer("$base/r", "abc")) }.exceptionOrNull()
        assertTrue(moved is SpeechFailure)
        assertTrue(asked.none { it.first == "/v1/models" })
    }

    @Test fun `a service that isn't there is named`(): Unit = runBlocking {
        val gone = "http://127.0.0.1:1/v1"
        assertEquals("Couldn't reach Your speech server.", runCatching { client().models(VoiceServer(gone)) }.exceptionOrNull()?.message)
        assertTrue(runCatching { client().models(VoiceServer("nonsense")) }.exceptionOrNull()!!.message!!.startsWith("Enter the full address"))
    }
}
