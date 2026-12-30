package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class VaultAndApprovalsTest {
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    private val calls = mutableListOf<JsonObject>()

    private suspend fun editors(offered: Set<String>, absent: Set<String> = emptySet(), answers: Map<String, String>) = Editors.open(OpenBotRpc { _, payload, _ ->
        val path = payload.jsonObject.text("path").orEmpty()
        if (path != "/v1/me") calls += payload.jsonObject
        buildJsonObject {
            put("status", 200)
            put("body", Json.parseToJsonElement(if (path == "/v1/me") """{"role":"owner","disabled":false}""" else answers.getValue(path)))
        }
    }, offered, absent)

    private val state = """{"status":"ready","items":[
        {"id":"c1","kind":"card","label":"Travel","nameOnCard":"A","brand":"visa","last4":"4242","expMonth":3,"expYear":2031,"billingContactId":null,
         "fillSites":["shop.example"],"limit":{"paymentCents":5000,"dayCents":10000},"spentTodayCents":1250,"agents":["a1"]},
        {"id":"l1","kind":"login","website":"https://www.example.com/","username":"me","notes":"","hasPassword":true,"hasTwoStep":true}],
        "cardPayments":[{"requestId":"7","cardId":"c1","amountCents":1999,"site":"shop.example","frames":[],"item":"Two tickets"}]}"""

    @Test fun anApprovalFindsItsPayment() = runTest {
        val api = editors(setOf("vault-v5"), answers = mapOf("/v1/admin/vault/v5/list" to state))
        val (payment, card) = checkNotNull(api.cardPayment("7"))
        assertEquals(listOf<Any?>(1999L, "Two tickets", "Travel"), listOf(payment.amount, payment.what, card.title))
        assertEquals("Ends in 4242 · 03/31 · $12.50 of $100.00 spent today", card.detail)
        assertNull(api.cardPayment("8"))
        assertTrue(calls.all { "vault-v5" in it.getValue("capabilities").jsonArray.map { name -> name.jsonPrimitive.content } })
    }

    @Test fun anOlderHostGetsItsOwnVaultVersion() = runTest {
        val api = editors(emptySet(), setOf("vault-v4"), mapOf("/v1/admin/vault/v3/save" to """{"status":"ready","items":[]}"""))
        api.saveVault(VaultKind.LOGIN, null, mapOf("website" to "example.com", "password" to " p "), listOf("a1"))
        val body = calls.single().record("body")
        assertEquals(" p ", body.text("password"))
        assertFalse("agents" in body)
    }

    @Test fun anEmptySecretKeepsTheSavedOne() {
        val item = json(state).vaultList().items.first { it.kind == VaultKind.CARD }
        val body = vaultBody(5, VaultKind.CARD, item, item.fields, item.agents, listOf("shop.example"), CardLimit(100, 200))
        assertEquals(JsonNull, body["number"])
        assertEquals(JsonNull, body["securityCode"])
        assertEquals(json("""{"paymentCents":100,"dayCents":200}"""), body["limit"])
        assertThrows(IllegalArgumentException::class.java) { vaultBody(5, VaultKind.CARD, item, item.fields, null, null, CardLimit(300, 200)) }
        assertThrows(IllegalArgumentException::class.java) { vaultBody(5, VaultKind.CARD, null, item.fields, null) }
    }

    @Test fun amountsAreReadInCents() = assertEquals(listOf(1250L, 1200L, 1205L, null, null), listOf("12.5", "12", "12,05", "0", "1.234").map(::cents))

    @Test fun aRequestWithoutFoldersCanBeAllowed() {
        val report = json("""{"requestId":"9","kind":"permissions","truncated":false,"permissions":null,"command":"Title\n\nText",
            "reason":"This becomes a public GitHub issue. Your name is not shown."}""")
        val card = approvalCard(report, true)!!.record("card")
        assertEquals(listOf("Allow once", "Deny"), card.getValue("options").jsonArray.map { it.jsonPrimitive.content })
        assertEquals("Title\n\nText", card.record("approval").text("command"))
        val silent = JsonObject(report + ("reason" to JsonNull))
        assertEquals(listOf("Deny"), approvalCard(silent, true)!!.record("card").getValue("options").jsonArray.map { it.jsonPrimitive.content })
    }

    @Test fun aLocationIsSharedOrDeclined() {
        val prompt = json("""{"requestId":"p","resolution":null,"questions":[{"id":"location","question":"Where?","isSecret":false}]}""")
        val block = json("""{"version":1,"blockId":"b","location":true,"state":{"status":"pending"},"spec":{"type":"form","title":"Find a cafe near you","fields":[{"id":"location","kind":"text","label":"Your location"}]}}""")
        val card = TeamPrompt.from(TeamPrompt.project(prompt, block, true))!!
        assertEquals("Find a cafe near you", card.title)
        assertNull(card.answer(mapOf("location" to listOf("somewhere"))))
        val sent = card.locationAnswer(12.5, 77.5, null, "2026-12-29T10:00:00Z")!!.record("answers").getValue("location").jsonArray.single().jsonPrimitive.content
        assertEquals(json("""{"latitude":12.5,"longitude":77.5,"accuracyMeters":null,"capturedAt":"2026-12-29T10:00:00Z"}"""), json(sent))
        assertNull(card.locationAnswer(120.0, 0.0, null, ""))
        assertEquals(emptyBody, card.skip()!!["answers"])
        assertNull(TeamPrompt.from(TeamPrompt.project(prompt, block, false))!!.skip())
    }

    @Test fun aVaultRequestShowsWhatTheAgentAlreadyKnows() {
        val fields = """[{"id":"website","kind":"text","value":"example.com"},{"id":"username","kind":"text","value":"me"},{"id":"password","kind":"text","secret":true}]"""
        val prompt = json("""{"requestId":"p","resolution":null,"questions":[{"id":"website","isSecret":false},{"id":"username","isSecret":false},{"id":"password","isSecret":true}]}""")
        val card = TeamPrompt.from(TeamPrompt.project(prompt, json("""{"version":1,"blockId":"b","vault":{"kind":"login"},"state":{"status":"pending"},"spec":{"type":"form","title":"Add your login","fields":$fields}}"""), true))!!
        assertEquals(listOf("example.com", "me", null), card.fields.map { it.value })
        assertEquals("""["p w"]""", card.vaultAnswer(mapOf("website" to "example.com", "username" to "me", "password" to "p w"))!!.record("answers")["password"].toString())
    }

    @Test fun aHealthRequestCanOnlyBeDeclined() {
        val prompt = json("""{"requestId":"p","resolution":null,"questions":[{"id":"health","isSecret":false}]}""")
        val card = TeamPrompt.from(TeamPrompt.project(prompt, json("""{"version":1,"blockId":"b","health":{"action":"read"},"state":{"status":"pending"},"spec":{"type":"form","title":"Steps","fields":[]}}"""), true))!!
        assertFalse(card.canAnswer)
        assertTrue(card.canSkip)
    }
}
