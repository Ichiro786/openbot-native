package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.protocol.LocalCleartext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSource
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/** Who reads replies aloud. */
enum class ReadWith { Phone, ElevenLabs, Server }
/** Who writes down what is said. [Host] is the OpenBot server's own model. */
enum class HearWith { Phone, Offline, Host, Groq, ElevenLabs, Server }

/** A speech server of the person's own that speaks OpenAI's format, such as Speaches, Kokoro or Groq. */
@Serializable
data class VoiceServer(val address: String, val key: String? = null, val speech: String? = null, val voice: String? = null, val hearing: String? = null) {
    override fun toString() = "VoiceServer(redacted)"
}

/** Speech choices of this phone. The keys stay in the sealed vault, and each goes only to its own service. */
@Serializable
data class SpeechConfig(
    val read: ReadWith = ReadWith.Phone,
    val hear: HearWith = HearWith.Phone,
    val elevenKey: String? = null,
    val elevenVoice: String? = null,
    val elevenVoiceName: String? = null,
    val elevenModel: String = "eleven_flash_v2_5",
    val groqKey: String? = null,
    val server: VoiceServer? = null,
    /** Calls go through the OpenBot server where it offers them. Null follows what is set up. */
    val hostCalls: Boolean? = null,
    val callVoice: String? = null,
) {
    override fun toString() = "SpeechConfig(redacted)"

    /** The choice, or the phone's own when what it needs was taken away. */
    fun reader() = when (read) {
        ReadWith.ElevenLabs -> if (elevenKey != null) read else ReadWith.Phone
        ReadWith.Server -> if (server?.speech != null) read else ReadWith.Phone
        ReadWith.Phone -> read
    }
    fun listener(host: Boolean) = when (hear) {
        HearWith.Groq -> if (groqKey != null) hear else HearWith.Phone
        HearWith.ElevenLabs -> if (elevenKey != null) hear else HearWith.Phone
        HearWith.Server -> if (server?.hearing != null) hear else HearWith.Phone
        HearWith.Host -> if (host) hear else HearWith.Phone
        else -> hear
    }
}

/** A speech service said no, in words for the person. */
class SpeechFailure(message: String) : IOException(message)

internal class VoiceServerModels(val hearing: List<String>, val speech: List<String>, val other: List<String>, val voices: List<String>) {
    fun hears() = hearing.ifEmpty { other }
    fun speaks() = speech.ifEmpty { other }
    fun voicesFor(model: String?) = voices.ifEmpty { if (model == null) emptyList() else orpheus[model] ?: listOf("alloy", "ash", "coral", "echo", "fable", "nova", "onyx", "sage", "shimmer") }
}
private val orpheus = mapOf(
    "canopylabs/orpheus-v1-english" to listOf("autumn", "diana", "hannah", "austin", "daniel", "troy"),
    "canopylabs/orpheus-arabic-saudi" to listOf("abdullah", "aisha", "fahad", "sultan", "lulwa", "noura"),
)

private fun JsonElement?.words(name: String) = ((this as? JsonObject)?.get(name) as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull

/** Sorts a speech server's models by their task, or by their name where it doesn't say. */
internal fun voiceModels(body: JsonElement, voices: List<String> = emptyList()): VoiceServerModels? {
    val rows = (body as? JsonObject)?.get("data") as? JsonArray ?: return null
    val hearing = mutableListOf<String>(); val speech = mutableListOf<String>(); val other = mutableListOf<String>()
    for (row in rows) {
        val id = row.words("id")?.trim()?.takeIf { it.isNotEmpty() && it.length <= 200 } ?: continue
        val into = when {
            row.words("task") == "automatic-speech-recognition" -> hearing
            row.words("task") == "text-to-speech" -> speech
            Regex("""(^|/)gpt-([^/]*[-_.])?(realtime|live)([-_.]|$)""", RegexOption.IGNORE_CASE).containsMatchIn(id) -> continue
            Regex("whisper|transcri|stt|asr|parakeet|scribe|canary|sensevoice|speech-to-text", RegexOption.IGNORE_CASE).containsMatchIn(id) -> hearing
            Regex("tts|kokoro|piper|orpheus|kitten|chatterbox|melo|zonos|supertonic|text-to-speech", RegexOption.IGNORE_CASE).containsMatchIn(id) -> speech
            else -> other
        }
        if (id !in into && into.size < 500) into += id
    }
    return VoiceServerModels(hearing, speech, other, voices)
}

internal fun voiceNames(body: JsonElement): List<String> {
    val rows = body as? JsonArray ?: (body as? JsonObject)?.let { it["voices"] as? JsonArray ?: it["data"] as? JsonArray } ?: return emptyList()
    return rows.mapNotNull { row -> ((row as? JsonPrimitive)?.contentOrNull ?: row.words("voice_id") ?: row.words("id") ?: row.words("name"))?.trim()?.takeIf { it.isNotEmpty() && it.length <= 200 } }.distinct().take(500)
}

/** Groq's Orpheus reads 200 characters at a time, so longer text goes sentence by sentence. */
internal fun spokenParts(model: String, text: String, most: Int = 200): List<String> {
    if (model !in orpheus || text.length <= most) return listOf(text)
    val parts = mutableListOf<String>()
    var rest = text.trim()
    while (rest.length > most) {
        val window = rest.take(most + 1)
        val end = listOf(Regex("""[.!?…؟](?=\s)"""), Regex("""[,;:،؛](?=\s)"""), Regex("""\S(?=\s)""")).firstNotNullOfOrNull { mark -> mark.findAll(window).lastOrNull()?.range?.last?.plus(1)?.takeIf { it > most / 2 } } ?: most
        parts += rest.take(end).trimEnd()
        rest = rest.drop(end).trimStart()
    }
    return if (rest.isEmpty()) parts else parts + rest
}

/** Where a WAV's sound starts and how fast it plays. Null when it isn't 16-bit PCM. */
internal class WavHead(val rate: Int, val channels: Int)
internal fun readWavHead(source: BufferedSource): WavHead? {
    if (source.readUtf8(4) != "RIFF") return null
    source.skip(4)
    if (source.readUtf8(4) != "WAVE") return null
    var head: WavHead? = null
    while (true) {
        val name = source.readUtf8(4)
        val size = source.readIntLe().toLong() and 0xffffffffL
        when (name) {
            "data" -> return head
            "fmt " -> {
                if (size < 16) return null
                val format = source.readShortLe().toInt() and 0xffff
                val channels = source.readShortLe().toInt()
                val rate = source.readIntLe()
                source.skip(6)
                val bits = source.readShortLe().toInt()
                if (format != 1 && format != 0xfffe || bits != 16 || channels !in 1..2 || rate !in 8_000..96_000) return null
                source.skip(size - 16 + size % 2)
                head = WavHead(rate, channels)
            }
            else -> source.skip(size + size % 2)
        }
    }
}

/** Talks to the speech services that this phone has a key or an address for. */
internal class SpeechClient(private val http: OkHttpClient = client, private val eleven: HttpUrl = "https://api.elevenlabs.io".toHttpUrl(), private val groq: HttpUrl = "https://api.groq.com/openai/v1".toHttpUrl()) {
    private suspend fun <T> send(request: Request, name: String, wait: Long = 60, use: suspend (Response) -> T): T {
        val call = http.newBuilder().readTimeout(wait, TimeUnit.SECONDS).build().newCall(request)
        val response = try { runInterruptible(Dispatchers.IO) { call.execute() } } catch (e: IOException) {
            coroutineContext.ensureActive()
            throw SpeechFailure(if (e.message?.startsWith("Unencrypted") == true) "$name needs an https address, because it isn't on your own network." else "Couldn't reach $name.")
        }
        response.use {
            if (it.isSuccessful) return use(it)
            // A key can be echoed in the answer, so only ElevenLabs' own status words are looked at.
            val body = runCatching { it.peekBody(4_096).string() }.getOrDefault("")
            throw SpeechFailure(when {
                it.code in 300..399 -> "$name sent the request elsewhere. Use its final address."
                it.code in listOf(401, 403) && "missing_permissions" in body -> "This $name key isn't allowed to do that. Give it access to voices, text to speech and speech to text."
                it.code == 401 || it.code == 403 -> "$name refused the key."
                it.code == 402 || "quota_exceeded" in body -> "Your $name account has no credit left for this."
                it.code == 404 -> "$name doesn't have that model or voice."
                it.code == 429 -> "$name is busy or its limit was reached. Try again in a moment."
                else -> "$name answered with an error (${it.code})."
            })
        }
    }

    private suspend fun json(request: Request, name: String, wait: Long = 60): JsonElement = send(request, name, wait) { answer ->
        val text = runInterruptible(Dispatchers.IO) { answer.body.source().let { it.request(LIST_LIMIT + 1); if (it.buffer.size > LIST_LIMIT) null else it.buffer.clone().readUtf8() } }
        text?.let { runCatching { Json.parseToJsonElement(it) }.getOrNull() } ?: throw SpeechFailure("$name sent an answer that this app can't read.")
    }

    private suspend fun heard(url: HttpUrl, name: String, header: Pair<String, String>?, wav: ByteArray, fields: List<Pair<String, String>>): String {
        val form = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("file", "audio.wav", wav.toRequestBody("audio/wav".toMediaType()))
        fields.forEach { (key, value) -> form.addFormDataPart(key, value) }
        val request = Request.Builder().url(url).post(form.build()).apply { header?.let { header(it.first, it.second) } }.build()
        return json(request, name, 120).words("text")?.trim() ?: throw SpeechFailure("$name sent an answer that this app can't read.")
    }

    suspend fun elevenVoices(key: String): List<Pair<String, String>> {
        val found = LinkedHashMap<String, String>()
        var next: String? = null
        for (page in 1..20) {
            val url = eleven.newBuilder().addPathSegments("v2/voices").addQueryParameter("page_size", "100").addQueryParameter("include_total_count", "false").apply { next?.let { addQueryParameter("next_page_token", it) } }.build()
            val body = json(Request.Builder().url(url).header("xi-api-key", key).build(), ELEVEN)
            ((body as? JsonObject)?.get("voices") as? JsonArray)?.forEach { row -> val id = row.words("voice_id"); val name = row.words("name"); if (id != null && name != null) found.putIfAbsent(id, name) } ?: throw SpeechFailure("$ELEVEN sent an answer that this app can't read.")
            next = body.words("next_page_token")?.takeIf { (body as JsonObject)["has_more"] == JsonPrimitive(true) } ?: break
        }
        return found.toList()
    }

    suspend fun checkGroq(key: String) { json(Request.Builder().url(groq.newBuilder().addPathSegment("models").build()).header("Authorization", "Bearer $key").build(), GROQ, 15) }

    private fun VoiceServer.at(path: String): HttpUrl = address.trim().toHttpUrlOrNull()?.newBuilder()?.query(null)?.fragment(null)?.apply { if (build().pathSegments.last().isEmpty()) removePathSegment(build().pathSize - 1) }?.addPathSegments(path)?.build()
        ?: throw SpeechFailure("Enter the full address, starting with http:// or https://.")
    private fun VoiceServer.bearer() = key?.takeIf(String::isNotEmpty)?.let { "Authorization" to "Bearer $it" }
    private fun VoiceServer.get(path: String) = Request.Builder().url(at(path)).apply { bearer()?.let { header(it.first, it.second) } }.build()

    suspend fun models(server: VoiceServer): VoiceServerModels {
        val body = json(server.get("models"), SERVER, 10)
        val voices = listOf("audio/voices", "audio/speech/voices").firstNotNullOfOrNull { path -> try { voiceNames(json(server.get(path), SERVER, 10)).ifEmpty { null } } catch (_: SpeechFailure) { null } }.orEmpty()
        val models = voiceModels(body, voices) ?: throw SpeechFailure("$SERVER sent an answer that this app can't read.")
        if (models.hears().isEmpty() && models.speaks().isEmpty()) throw SpeechFailure("$SERVER lists no models.")
        return models
    }

    /** Reads [text] aloud into [play], as it arrives. */
    suspend fun speak(config: SpeechConfig, text: String, play: suspend (rate: Int, channels: Int, pcm: ByteArray, size: Int) -> Unit) {
        val type = "application/json".toMediaType()
        if (config.reader() == ReadWith.ElevenLabs) {
            val url = eleven.newBuilder().addPathSegments("v1/text-to-speech").addPathSegment(config.elevenVoice ?: ALICE).addPathSegment("stream").addQueryParameter("output_format", "pcm_24000").build()
            val body = buildJsonObject { put("text", text); put("model_id", config.elevenModel) }.toString().toRequestBody(type)
            return send(Request.Builder().url(url).header("xi-api-key", checkNotNull(config.elevenKey)).post(body).build(), ELEVEN) { pour(it.body.source(), 24_000, 1, play) }
        }
        val server = config.server?.takeIf { it.speech != null && it.voice != null } ?: throw SpeechFailure("Choose a voice for your speech server first.")
        for (part in spokenParts(server.speech!!, text)) {
            val body = buildJsonObject { put("model", server.speech); put("input", part); put("voice", server.voice); put("response_format", "wav") }.toString().toRequestBody(type)
            send(Request.Builder().url(server.at("audio/speech")).apply { server.bearer()?.let { header(it.first, it.second) } }.post(body).build(), SERVER, 120) { answer ->
                val source = answer.body.source()
                val head = try { runInterruptible(Dispatchers.IO) { readWavHead(source) } } catch (_: java.io.EOFException) { null } ?: throw SpeechFailure("$SERVER sent sound that this app can't play.")
                pour(source, head.rate, head.channels, play)
            }
        }
    }

    private suspend fun pour(source: BufferedSource, rate: Int, channels: Int, play: suspend (Int, Int, ByteArray, Int) -> Unit) {
        val frame = channels * 2
        val chunk = ByteArray(8_192)
        var kept = 0
        while (true) {
            coroutineContext.ensureActive()
            val read = try { runInterruptible(Dispatchers.IO) { source.read(chunk, kept, chunk.size - kept) } } catch (_: IOException) { coroutineContext.ensureActive(); throw SpeechFailure("The voice stopped partway.") }
            if (read < 0) return
            val ready = (kept + read) / frame * frame
            if (ready > 0) play(rate, channels, chunk, ready)
            kept = kept + read - ready
            if (kept > 0) chunk.copyInto(chunk, 0, ready, ready + kept)
        }
    }

    /** Writes down a recording. [language] is a two-letter code, or null to let the service tell. */
    suspend fun hear(config: SpeechConfig, wav: ByteArray, language: String?): String = when (config.listener(false)) {
        HearWith.Groq -> heard(groq.newBuilder().addPathSegments("audio/transcriptions").build(), GROQ, "Authorization" to "Bearer ${config.groqKey}", wav, listOfNotNull("model" to "whisper-large-v3-turbo", "response_format" to "json", language?.let { "language" to it }))
        HearWith.ElevenLabs -> heard(eleven.newBuilder().addPathSegments("v1/speech-to-text").build(), ELEVEN, "xi-api-key" to checkNotNull(config.elevenKey), wav, listOfNotNull("model_id" to "scribe_v1", "tag_audio_events" to "false", language?.let { "language_code" to it }))
        HearWith.Server -> config.server!!.let { server ->
            val exact = Regex("""(^|/)gpt-transcribe(-\d{4}-\d{2}-\d{2})?$""").containsMatchIn(server.hearing!!)
            heard(server.at("audio/transcriptions"), SERVER, server.bearer(), wav, listOfNotNull("model" to server.hearing, "response_format" to "json", language?.let { (if (exact) "languages[]" else "language") to it }))
        }
        else -> throw SpeechFailure("Choose who writes down what you say first.")
    }

    companion object {
        const val ELEVEN = "ElevenLabs"
        const val GROQ = "Groq"
        const val SERVER = "Your speech server"
        const val ALICE = "Xb7hH8MSUJpSbSDYk0k2"
        private const val LIST_LIMIT = 1024L * 1024
        val elevenModels = listOf("eleven_flash_v2_5" to "Flash v2.5, the fastest", "eleven_multilingual_v2" to "Multilingual v2", "eleven_v3" to "v3, the most expressive", "eleven_v4_turbo" to "v4 Turbo", "eleven_v4" to "v4")
        /** Never follows a redirect, so a key can't be sent to another address, and plain http stays on the person's own network. */
        private val client by lazy { OkHttpClient.Builder().addInterceptor(LocalCleartext).followRedirects(false).connectTimeout(10, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build() }
    }
}

/** What of a message is worth hearing: no code, links' addresses, tables' rules or Markdown marks. */
internal fun spokenText(text: String): String = text
    .replace(Regex("```[\\s\\S]*?(```|$)"), " ")
    .replace(Regex("""!?\[([^\]]*)]\([^)]*\)"""), "$1")
    .replace(Regex("""https?://\S+"""), " ")
    .replace(Regex("""(?m)^\s*\|?[\s:|-]{3,}\|?\s*$"""), " ")
    .replace(Regex("[#>*_`~|]+"), " ")
    .replace(Regex("[ \\t]+"), " ").trim()
