package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.ui.settings.ProviderSignInViewModel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** Host decoder examples. The local role stub and transport cannot prove OAuth completion. */
class Rc22IntegrationsTest {
    private val fixture = checkNotNull(javaClass.getResourceAsStream("/rc22-integrations.json")).bufferedReader().use {
        Json.parseToJsonElement(it.readText()).jsonObject
    }

    private class RequestChecked : RuntimeException()

    private fun session(vararg examples: JsonObject): IntegrationSession {
        val requests = examples.iterator()
        val rpc = OpenBotRpc { _, raw, _ ->
            val payload = raw.jsonObject
            val result = if (payload.string("path") == "/v1/me") {
                buildJsonObject { put("role", "owner"); put("disabled", false) }
            } else {
                val expected = requests.next()
                assertEquals(expected.string("path"), payload.string("path"))
                assertEquals(expected.record("body"), payload.record("body"))
                expected["response"] ?: throw RequestChecked()
            }
            buildJsonObject { put("status", 200); put("body", result) }
        }
        return IntegrationSession(rpc, setOf("whatsapp-agent-connector-v1", "antigravity-account-code-sign-in-v1"))
    }

    @Test fun everyConnectorMatchesStartAndReturnsToIdleWithoutPolling() = runTest {
        val connectors = fixture.rows("connectors")
        assertEquals(connectorLabels.keys, connectors.map { it.string("id") }.toSet())
        for (example in connectors) {
            val id = example.string("id")
            val start = session(example.record("start"))
            val checked = runCatching { start.connector(id, example.string("action"), example.record("fields")) }
            assertTrue(id + " " + checked.exceptionOrNull(), checked.exceptionOrNull() is RequestChecked)
            var updates = 0
            repeat(2) {
                // A fresh peer after leaving the app must do exactly one read when idle.
                session(example.record("read")).pollConnector(id) { updates++ }
            }
            assertEquals(id, 2, updates)
        }
    }

    @Test fun allConnectorSuggestionsAndSignInMarkersRequireACompletedSystemRow() {
        val rows = fixture.rows("messages")
        val cards = rows.map { row ->
            assertNull(JsonObject(row + ("source" to JsonPrimitive("user"))).connectionCard())
            assertNull(JsonObject(row + ("status" to JsonPrimitive("streaming"))).connectionCard())
            checkNotNull(row.connectionCard())
        }
        assertEquals(connectorLabels.keys + setOf("gmail", "linear"), cards.mapNotNull { it.text("appId") }.toSet())
        assertEquals("linear", cards.single { it.text("kind") == "mcp-sign-in" }.string("mcpServerId"))
    }

    @Test fun codeAccountStatusKeepsTheSameAccountAcrossPeerReplacement() = runTest {
        for (example in fixture.rows("providers")) {
            val id = example.string("provider")
            val before = ProviderAdmin(session(example.record("start"), example.record("pending")))
            val vm = ProviderSignInViewModel()
            vm.login = before.startAccount(id)
            val account = checkNotNull(vm.login?.account)
            assertFalse(before.accountConnected(id, account))
            val after = ProviderAdmin(session(example.record("done")))
            assertTrue(after.accountConnected(id, checkNotNull(vm.login?.account)))
        }
    }
}
