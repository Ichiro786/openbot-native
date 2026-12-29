package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import io.github.ichiro786.openbotnative.protocol.openbot.*
import bot.openbot.nativeapp.ui.chat.Emoji
import bot.openbot.nativeapp.ui.chat.emojiResults
import org.junit.Assert.*
import org.junit.Test

class Rc12Test {
    private fun obj(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun takeoverRequiresMatchingLiveRequest() {
        val request = obj("""{"agentId":"a","requestId":"r","tabId":"t","expiresAt":"2026-01-01T00:00:00Z"}""")
        assertEquals("t", request.takeoverTab("a", 1))
        assertNull(request.takeoverTab("b", 1))
        assertNull(request.takeoverTab("a", Long.MAX_VALUE))
        assertNull(obj("""{"agentId":"a","tabId":"t"}""").takeoverTab("a", 1))
    }

    @Test fun contactGoesToTheVaultAndNotToTheChat() {
        val fields = VaultForm.CONTACT.fields.joinToString(",", "[", "]") { """{"id":"$it","kind":"text","isSecret":false}""" }
        val prompt = obj("""{"requestId":"p","resolution":null,"questions":$fields}""")
        val block = obj("""{"version":1,"blockId":"b","vault":{"kind":"contact"},
          "state":{"status":"pending"},"spec":{"type":"form","fields":$fields}}""")
        val card = TeamPrompt.from(TeamPrompt.project(prompt, block, true))!!
        val stripped = TeamPrompt.from(TeamPrompt.project(prompt, null, true))!!
        assertFalse(stripped.canAnswer)
        assertTrue(card.canAnswer)
        assertEquals(emptyBody, card.skip()?.get("answers"))
        assertEquals("contact", card.vaultKind)
        assertNull(card.answer(mapOf("label" to listOf("private"))))
        assertEquals(obj("""{"requestId":"p","answers":{"fullName":["Example"],"country":["IN"]}}"""),
            card.vaultAnswer(mapOf("fullName" to " Example ", "country" to "in", "phone" to "")))
        assertNull(card.vaultAnswer(mapOf("email" to "bad")))
        assertNotNull(VaultForm.CONTACT.error(emptyMap()))
        assertNotNull(VaultForm.CONTACT.error(mapOf("email" to "bad")))
        assertNull(VaultForm.CONTACT.error(mapOf("fullName" to "Example")))
        assertFalse(TeamPrompt.from(TeamPrompt.project(prompt, block, false))!!.canAnswer)
    }

    @Test fun apiKeyIsNeverAnOrdinaryAnswer() = kotlinx.coroutines.runBlocking {
        val calls = mutableListOf<String>()
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val path = payload.jsonObject.string("path")
            calls.add(path)
            val response = when (path) {
                "/v1/me" -> obj("""{"role":"owner","disabled":false}""")
                "/v1/admin/vault/v2/save" -> obj("""{"status":"ready","items":[{"kind":"apiKey","name":"SERVICE_KEY","hasKey":true}]}""")
                else -> error("Unexpected route")
            }
            buildJsonObject { put("status", 200); put("body", response) }
        })
        val prompt = obj("""{"requestId":"p","resolution":null,"questions":[{"id":"key","isSecret":true}]}""")
        val block = obj("""{"blockId":"b","version":1,"apiKey":true,"state":{"status":"pending"},
            "spec":{"type":"form","fields":[{"kind":"text","id":"key","secret":true}]}}""")
        val card = TeamPrompt.from(TeamPrompt.project(prompt, block, true))!!
        assertEquals("apikey", card.vaultKind)
        assertNull(card.answer(mapOf("key" to listOf("test"))))
        assertEquals(obj("""{"requestId":"p","answers":{"key":["test"]}}"""), card.vaultAnswer(mapOf("key" to "test")))
        peer.savePrivateItem(VaultForm.APIKEY, mapOf("name" to "SERVICE_KEY", "key" to "test"))
        assertEquals(listOf("/v1/me", "/v1/admin/vault/v2/save"), calls)
    }

    @Test fun dateAndRangeValidationBeforeSubmit() {
        fun field(kind: String) = TeamPrompt.Field("id", "Date", "", null, emptyList(), false, false, false, true, true, kind)
        assertFalse(field("date").valid("2026-02-30"))
        assertTrue(field("date").valid("2026-02-28"))
        assertFalse(field("slider").copy(min = 2, max = 8).valid("10"))
        assertTrue(field("other").valid("example"))
    }

    @Test fun mappedModelEffortAndAccount() {
        val choice = modelChoice(obj("""{"provider":"codex","id":"m","supportedReasoningEfforts":["low","high","low"]}"""))
        assertEquals(listOf("low", "high"), choice.levels)
        assertEquals("high", choice.copy(effort = "high").fields().text("reasoningEffort"))
        assertThrows(IllegalArgumentException::class.java) { choice.copy(effort = "invented").fields() }
    }

    @Test fun finalReplyMustMatchTurnAndAuthor() {
        val chat = ChatKey(TargetKind.AGENT, "a")
        fun state(author: String, turn: String) = ServerState(
            runtime = obj("""{"activeTurns":[{"botId":"a","turnId":"t"}]}"""),
            chats = mapOf(chat to LogState(mapOf("m" to LogRow("m", "1",
                obj("""{"author":"$author","turnId":"$turn","itemType":"final_answer"}"""))))))
        assertFalse(state("assistant", "t").working("a"))
        assertTrue(state("assistant", "old").working("a"))
        assertTrue(state("user", "t").working("a"))
    }

    @Test fun emojiSearchRetainsSequencesAndRecency() {
        val all = listOf(Emoji("👩‍💻", "People", "woman technologist"), Emoji("🍎", "Food", "red apple"))
        assertEquals("👩‍💻", emojiResults(all, emptyList(), "Food", "TECH").single().glyph)
        assertEquals("🍎", emojiResults(all, listOf("🍎","👩‍💻"), "Recent", "").first().glyph)
        assertEquals("🍎", emojiResults(all, emptyList(), "Food", "").single().glyph)
    }

    @Test fun failureMustMatchActiveBotAndTurn() {
        fun working(failed: String) = ServerState(runtime = obj("""{
            "activeTurns":[{"botId":"a","turnId":"t"}],
            "failedTurns":[{"botId":"a","turnId":"$failed"}]}""")).working("a")
        assertFalse(working("t"))
        assertTrue(working("old"))
    }

    @Test fun waitingAndTerminalTurnsDoNotAlert() {
        assertFalse(turnWorking("completed", false))
        assertFalse(turnWorking("running", true))
        assertTrue(turnWorking(null, false))
    }
}
