package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// live-voice-v1.ts: a call whose voice comes from the server's own ChatGPT account. Sound goes straight between the phone and OpenAI.
internal const val LIVE_VOICE = "live-voice-v1"
internal class LiveVoiceSession(val id: String, val sdp: String)

internal suspend fun IntegrationSession.startVoice(agent: String, sdp: String, voice: String?, languages: List<String>, task: String? = null): LiveVoiceSession = ask(LIVE_VOICE, "live-voice/start", buildJsonObject {
    put("agentId", agent); put("sdp", sdp)
    if (voice in liveVoices) put("voice", voice)
    if (task != null && can("live-voice-threads-v1")) put("taskId", task)
    if (languages.isNotEmpty() && can("live-voice-languages-v1")) put("languages", JsonArray(languages.take(9).map(::JsonPrimitive)))
}, true, 60_000).obj().let { LiveVoiceSession(it.string("sessionId"), it.string("sdp")) }

/** What was said and never reached the agent. The host gives it back so that it isn't lost. */
internal suspend fun IntegrationSession.stopVoice(session: String): String? = ask(LIVE_VOICE, "live-voice/stop", buildJsonObject { put("sessionId", session) }, true).obj().text("unsentWords")?.trim()?.takeIf(String::isNotEmpty)

/** The languages of the phone, as codes. None when it is all English, which the voice expects anyway. */
internal fun voiceLanguages(locales: List<String>): List<String> = locales.map { it.lowercase().split('-', '_')[0] }.filter { it.length in 2..3 && it.all { c -> c in 'a'..'z' } }.distinct().let { if (it.all { code -> code == "en" }) emptyList() else it }

internal sealed interface VoiceNews {
    class Words(val mine: Boolean, val text: String, val final: Boolean) : VoiceNews
    class Ended(val error: String?) : VoiceNews
}
internal fun voiceNews(event: JsonObject, session: String): VoiceNews? = if (event.text("sessionId") != session) null else when (event.text("kind")) {
    "transcript" -> VoiceNews.Words(event.text("role") == "user", event.text("text").orEmpty(), event["final"] == JsonPrimitive(true))
    "ended" -> VoiceNews.Ended(event.text("error")?.hostText())
    else -> null
}

internal enum class VoiceTurn { Listening, Heard, Asking, Speaking, Spoken }
/** The voice service's own events, from the call's data channel. */
internal fun voiceTurn(text: String): VoiceTurn? = runCatching {
    val event = Json.parseToJsonElement(text).obj()
    if (event.text("type") == "delegation.created") return VoiceTurn.Asking
    val done = when (event.text("type")) { "turn.created" -> false; "turn.done" -> true; else -> return null }
    when ((event["turn"] as? JsonObject)?.text("role")) {
        "user" -> if (done) VoiceTurn.Heard else VoiceTurn.Listening
        "assistant" -> if (done) VoiceTurn.Spoken else VoiceTurn.Speaking
        else -> null
    }
}.getOrNull()

/** The server's own speech model writes down a recording. */
internal const val HOST_HEARING = "voice-transcription-v1"
internal suspend fun IntegrationSession.transcribe(wav: ByteArray): String {
    needs(HOST_HEARING)
    val answer = screenCall("POST", "/v1/voice/transcribe", emptyBody, "audio/wav" to wav)
    if (answer.status !in 200..299) throw RpcFailure.Http(answer.status, (answer.body as? JsonObject)?.text("error"))
    return answer.body.obj().string("text").trim()
}

/** The voice an agent has on calls, where one was chosen for it. */
internal suspend fun IntegrationSession.agentCallVoice(agent: String): String? = if (!can("agent-voices-v1")) null else
    ask("agent-voices-v1", "agent-voices").obj().rows("agents").firstOrNull { it.text("agentId") == agent }?.text("live")
