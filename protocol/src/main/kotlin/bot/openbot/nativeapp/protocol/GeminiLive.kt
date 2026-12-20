package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Base64

/**
 * The Gemini Live API (`BidiGenerateContent` over a WebSocket), spoken to with the person's own key. Gemini is only the
 * voice: everything the person asks goes to their bot through the [ASK_TOOL] function, so the bot answers from its own
 * workspace, tools and memory, and the call's turns land in the bot's real conversation.
 */
object GeminiLive {
    const val HOST = "generativelanguage.googleapis.com"
    const val INPUT_RATE = 16_000
    const val OUTPUT_RATE = 24_000
    const val ASK_TOOL = "ask_agent"

    fun url(key: String): String =
        "https://$HOST/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent".toHttpUrl()
            .newBuilder().addQueryParameter("key", key).build().toString().replaceFirst("https://", "wss://")

    /** What the voice layer is told: be [botName]'s voice and pass every real request to the bot. */
    fun instructions(botName: String): String = """
        You are the live voice of $botName, an AI assistant the person is calling from their phone. $botName does the
        real work; you are only its voice. For anything beyond a greeting or small talk (questions, tasks, anything about
        the person's work, files, schedule or accounts), call $ASK_TOOL with the person's request in their own words, then
        say $botName's answer back naturally and briefly, as speech: no markdown, lists or URLs read out character by
        character. Never invent an answer $botName did not give. If $ASK_TOOL fails, say so plainly. Keep replies short
        and let the person interrupt.
    """.trimIndent().replace(Regex("\\s*\\n\\s*"), " ")

    fun setup(model: String, botName: String, voice: String?): String = buildJsonObject {
        putJsonObject("setup") {
            put("model", if (model.startsWith("models/")) model else "models/$model")
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add("AUDIO") }
                if (!voice.isNullOrBlank()) putJsonObject("speechConfig") {
                    putJsonObject("voiceConfig") { putJsonObject("prebuiltVoiceConfig") { put("voiceName", voice) } }
                }
            }
            putJsonObject("systemInstruction") { putJsonArray("parts") { add(buildJsonObject { put("text", instructions(botName)) }) } }
            putJsonArray("tools") {
                add(buildJsonObject {
                    putJsonArray("functionDeclarations") {
                        add(buildJsonObject {
                            put("name", ASK_TOOL)
                            put("description", "Ask $botName, the person's AI assistant, to answer or do something. Returns $botName's reply.")
                            putJsonObject("parameters") {
                                put("type", "OBJECT")
                                putJsonObject("properties") {
                                    putJsonObject("request") { put("type", "STRING"); put("description", "What the person asked, in their words.") }
                                }
                                putJsonArray("required") { add("request") }
                            }
                        })
                    }
                })
            }
            putJsonObject("inputAudioTranscription") {}
            putJsonObject("outputAudioTranscription") {}
        }
    }.toString()

    fun audio(pcm: ByteArray, length: Int = pcm.size): String = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("audio") {
                put("mimeType", "audio/pcm;rate=$INPUT_RATE")
                put("data", Base64.getEncoder().encodeToString(if (length == pcm.size) pcm else pcm.copyOf(length)))
            }
        }
    }.toString()

    /** Sent when the microphone is muted, so Gemini stops waiting for the end of the utterance. */
    fun audioEnd(): String = buildJsonObject { putJsonObject("realtimeInput") { put("audioStreamEnd", true) } }.toString()

    fun toolResponse(id: String, name: String, result: String, failed: Boolean = false): String = buildJsonObject {
        putJsonObject("toolResponse") {
            putJsonArray("functionResponses") {
                add(buildJsonObject {
                    put("id", id)
                    put("name", name)
                    putJsonObject("response") { if (failed) put("error", result) else put("output", result) }
                })
            }
        }
    }.toString()

    sealed interface Event {
        data object Ready : Event
        class Audio(val pcm: ByteArray) : Event
        /** The person spoke over the reply: drop what is queued to play. */
        data object Interrupted : Event
        data object TurnComplete : Event
        data class Heard(val text: String) : Event
        data class Said(val text: String) : Event
        data class Call(val id: String, val name: String, val args: JsonObject) : Event
        data class Cancelled(val ids: List<String>) : Event
        /** The server will close the session soon. */
        data object GoingAway : Event
    }

    fun parse(text: String): List<Event> {
        val o = runCatching { WireJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return emptyList()
        val events = mutableListOf<Event>()
        if (o["setupComplete"] != null) events += Event.Ready
        o.obj("serverContent")?.let { content ->
            content.obj("inputTranscription")?.str("text")?.takeIf { it.isNotEmpty() }?.let { events += Event.Heard(it) }
            content.obj("outputTranscription")?.str("text")?.takeIf { it.isNotEmpty() }?.let { events += Event.Said(it) }
            content.obj("modelTurn")?.arr("parts")?.forEach { part ->
                val inline = (part as? JsonObject)?.obj("inlineData") ?: return@forEach
                val mime = inline.str("mimeType").orEmpty()
                val data = inline.str("data") ?: return@forEach
                if (mime.startsWith("audio/")) events += Event.Audio(Base64.getDecoder().decode(data))
            }
            if (content.bool("interrupted") == true) events += Event.Interrupted
            if (content.bool("turnComplete") == true) events += Event.TurnComplete
        }
        o.obj("toolCall")?.arr("functionCalls")?.forEach { call ->
            val c = call as? JsonObject ?: return@forEach
            events += Event.Call(c.str("id").orEmpty(), c.str("name").orEmpty(), c.obj("args") ?: JsonObject(emptyMap()))
        }
        o.obj("toolCallCancellation")?.arr("ids")?.let { ids ->
            events += Event.Cancelled(ids.mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
        }
        if (o["goAway"] != null) events += Event.GoingAway
        return events
    }

    /**
     * The models this key may open a Live session with (`bidiGenerateContent`), newest names first, so Settings offers
     * only ones that work instead of a name typed from memory. Also how a key is checked.
     */
    suspend fun liveModels(http: OkHttpClient, key: String): List<String> = withContext(Dispatchers.IO) {
        val names = mutableListOf<String>()
        var page: String? = null
        do {
            val url = "https://$HOST/v1beta/models".toHttpUrl().newBuilder()
                .addQueryParameter("pageSize", "1000")
                .apply { page?.let { addQueryParameter("pageToken", it) } }
                .build()
            val request = Request.Builder().url(url).header("x-goog-api-key", key).build()
            val body = http.newCall(request).execute().use { response ->
                val text = response.body.string()
                if (!response.isSuccessful) {
                    val reason = runCatching { WireJson.parseToJsonElement(text).jsonObject.obj("error")?.str("message") }.getOrNull()
                    throw IOException(reason ?: "Gemini answered ${response.code}")
                }
                WireJson.parseToJsonElement(text).jsonObject
            }
            names += liveModelNames(body.arr("models") ?: JsonArray(emptyList()))
            page = body.str("nextPageToken")?.takeIf { it.isNotEmpty() }
        } while (page != null)
        names.sortedDescending()
    }

    fun liveModelNames(models: JsonArray): List<String> = models.mapNotNull { m ->
        val o = m as? JsonObject ?: return@mapNotNull null
        val methods = o.arr("supportedGenerationMethods")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        o.str("name")?.removePrefix("models/")?.takeIf { "bidiGenerateContent" in methods }
    }

    /** The voices Gemini Live offers (prebuilt voice names); null uses the model's default. */
    val voices = listOf("Puck", "Charon", "Kore", "Fenrir", "Aoede", "Leda", "Orus", "Zephyr")

    /** What a [Event.Call] asks the bot, or null when it is not a call this app answers. */
    fun request(call: Event.Call): String? =
        if (call.name == ASK_TOOL) call.args.str("request")?.trim()?.takeIf { it.isNotEmpty() } else null
}
