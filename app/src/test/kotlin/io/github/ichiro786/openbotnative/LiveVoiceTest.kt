package io.github.ichiro786.openbotnative

import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class LiveVoiceTest {
    private fun event(text: String) = Json.parseToJsonElement(text).jsonObject

    @Test fun `words and the end belong to their own call`() {
        val words = voiceNews(event("""{"type":"live-voice","kind":"transcript","sessionId":"s","role":"user","text":"Check my mail","final":false}"""), "s") as VoiceNews.Words
        assertTrue(words.mine); assertFalse(words.final); assertEquals("Check my mail", words.text)
        assertNull(voiceNews(event("""{"type":"live-voice","kind":"ended","sessionId":"other","error":null}"""), "s"))
        assertNull((voiceNews(event("""{"type":"live-voice","kind":"ended","sessionId":"s","error":null}"""), "s") as VoiceNews.Ended).error)
    }

    @Test fun `the voice service's turns become call states`() {
        assertEquals(VoiceTurn.Listening, voiceTurn("""{"type":"turn.created","turn":{"id":"1","role":"user"}}"""))
        assertEquals(VoiceTurn.Heard, voiceTurn("""{"type":"turn.done","turn":{"id":"1","role":"user"}}"""))
        assertEquals(VoiceTurn.Asking, voiceTurn("""{"type":"delegation.created","item":{"id":"d"}}"""))
        assertEquals(VoiceTurn.Speaking, voiceTurn("""{"type":"turn.created","turn":{"id":"2","role":"assistant"}}"""))
        assertEquals(VoiceTurn.Spoken, voiceTurn("""{"type":"turn.done","turn":{"id":"2","role":"assistant"}}"""))
        for (junk in listOf("", "[]", "{", """{"type":"other"}""", """{"type":"turn.done"}""")) assertNull(voiceTurn(junk))
    }

    @Test fun `languages are sent only when they help`() {
        assertEquals(emptyList<String>(), voiceLanguages(listOf("en-IN", "en-GB")))
        assertEquals(listOf("en", "hi"), voiceLanguages(listOf("en-IN", "hi-IN", "hi")))
    }
}
