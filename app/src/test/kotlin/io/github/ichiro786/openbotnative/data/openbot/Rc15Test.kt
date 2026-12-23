package io.github.ichiro786.openbotnative.data.openbot

import io.github.ichiro786.openbotnative.protocol.openbot.*
import bot.openbot.nativeapp.data.openbot.ConnectionError
import bot.openbot.nativeapp.data.openbot.ConnectionFailure
import bot.openbot.nativeapp.protocol.CallbackValidation
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class Rc15Test {
    @Test fun onlyCompletedSystemMarkersCanRequestSignIn() {
        val row = Json.parseToJsonElement("""{"author":"system","source":"system","status":"completed","itemType":"mcp-sign-in:m_1"}""").jsonObject
        assertEquals("m_1", row.connectionCard()?.text("mcpServerId"))
        val suggestion = JsonObject(row + ("itemType" to JsonPrimitive("marketplace-suggestion:github")))
        assertEquals("github", suggestion.connectionCard()?.text("appId"))
        assertNull(JsonObject(suggestion + ("source" to JsonPrimitive("agent"))).connectionCard())
        for ((key, value) in mapOf("author" to "agent", "source" to "user", "status" to "pending", "itemType" to "mcp-sign-in:../a"))
            assertNull(JsonObject(row + (key to JsonPrimitive(value))).connectionCard())
        assertEquals("Connected", McpStatus(null, setOf("m_1")).signInLabel("m_1"))
        assertEquals("Sign in", McpStatus(null, emptySet()).signInLabel("m_1"))
    }

    @Test fun markerProjectsAsCardWithoutRawMessageText() {
        val agent = Upsert("a","1",Json.parseToJsonElement("""{"id":"a","name":"Dusky"}"""))
        val row = LogRow("m","1",Json.parseToJsonElement("""{"id":"m","author":"system","source":"system","status":"completed","itemType":"mcp-sign-in:monid","text":"untrusted"}"""))
        val chat = ChatKey(TargetKind.AGENT, "a")
        val state = ServerState(collections = mapOf(SyncNames.AGENTS to mapOf("a" to agent)),
            chats = mapOf(chat to LogState(mapOf("m" to row))))
        val message = state.home().bots.single().rows("messages").single()
        assertEquals(Json.parseToJsonElement("""{"kind":"mcp-sign-in","mcpServerId":"monid"}"""), message["card"])
        assertNull(message["text"])
    }

    @Test fun hostedReturnForwardsOnlyMatchingStateToApp() {
        val url = "https://example.com/oauth?redirect_uri=https%3A%2F%2Fopenbot.run%2Fmcp-sign-in%2Fapp&state=s"
        val callback = "openbot://mcp-sign-in?state=s&code=ok"
        assertTrue(validateRelayResponse(url, callback, "s") is CallbackValidation.Valid)
        assertTrue(validateRelayResponse(url.replace("openbot.run", "login.example.com"), callback, "s") is CallbackValidation.Valid)
        assertTrue(validateRelayResponse(url.replace("%2Fapp", "%2Fweb"), callback, "s") is CallbackValidation.Invalid)
        for (bad in listOf(callback + "&state=s", callback.replace("=s", "=bad"), callback.replace("sign-in","sign-in.evil")))
            assertTrue(validateRelayResponse(url, bad, "s") is CallbackValidation.Invalid)
    }

    @Test fun githubWaitsForSlowStatusAndStopsAtConnected() = runTest {
        var calls = 0
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val request = payload.jsonObject
            val body = if (request.string("path") == "/v1/me") """{"role":"owner","disabled":false}""" else {
                assertEquals("/v1/admin/connectors/github/status", request.string("path"))
                assertEquals("POST", request.string("method"))
                assertEquals(emptyBody, request["body"])
                kotlinx.coroutines.delay(800)
                if (++calls == 1) """{"state":"pending","userCode":"ABC"}""" else """{"state":"connected","login":"me"}"""
            }
            Json.parseToJsonElement("""{"status":200,"body":$body}""")
        })
        val states = mutableListOf<String>()
        peer.pollConnector("github") {
            states += it.string("state")
            val cached = it.connectorProjection()
            assertEquals(it.text("state"), cached?.text("state"))
            assertFalse("userCode" in cached!!)
        }
        assertEquals(listOf("pending","connected"), states)
    }

    @Test fun discordGuildReturnBindsNonceAndPlatform() = runTest {
        val callback = "openbot://discord-guild?nonce=n&grant=g"
        assertNull(messagingGrant("discord", "other", callback))
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val request = payload.jsonObject
            if (request.string("path") == "/v1/me") Json.parseToJsonElement("""{"status":200,"body":{"role":"admin","disabled":false}}""")
            else {
                assertEquals("/v1/admin/connectors/messaging/complete", request.string("path"))
                assertEquals(Json.parseToJsonElement("""{"platform":"discord","nonce":"n","grant":"g"}"""), request["body"])
                Json.parseToJsonElement("""{"status":200,"body":{"accepted":true}}""")
            }
        })
        assertTrue(peer.completeMessaging("discord","n",callback))
    }

    @Test fun saveForOauthDoesNotProbeAnUnauthenticatedEndpoint() = runTest {
        val draft = mcpConfig("Monid", true, "https://mcp.monid.ai/v1", "", emptyList(), emptyMap())
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val request = payload.jsonObject
            assertEquals("/v1/mcp-servers/save", request.string("path"))
            val config = request.record("body").record("config")
            assertFalse(config.flag("enabled"))
            buildJsonObject {
                put("status",200)
                putJsonArray("body") { add(JsonObject(config + ("id" to JsonPrimitive("monid")))) }
            }
        })
        peer.saveForSignIn(draft)
    }

    @Test fun customOauthKeepsStoredSecretAndChecksCapability() = runTest {
        val peer = IntegrationSession(OpenBotRpc { _, payload, _ ->
            val request = payload.jsonObject
            assertEquals("/v1/admin/mcp-servers/sign-in-app/save", request.string("path"))
            assertEquals("POST", request.string("method"))
            assertEquals(Json.parseToJsonElement("""{"mcpServerId":"m","clientId":"id","clientSecret":null,"scope":"read"}"""), request["body"])
            Json.parseToJsonElement("""{"status":200,"body":{"app":null,"redirectUrl":null}}""")
        })
        peer.saveSignInApp("m","id","","read")
        val blocked = IntegrationSession(OpenBotRpc { _,_,_ -> error("unexpected request") }, absent = setOf("mcp-sign-in-app-v1"))
        assertTrue(runCatching { blocked.signInApp("m") }.exceptionOrNull() is RpcFailure.Unsupported)
    }

    @Test fun rejectionReasonsRemainDistinct() = runTest {
        val reasons = listOf("unsupported_operation","capabilities_required","client_update_required").map { code ->
            val rpc = OpenBotRpc { _,_,_ -> throw ConnectionFailure(ConnectionError.RPC, code) }
            try { rpc.call("http.request", emptyBody); error("unexpected success") }
            catch (e: RpcFailure.Unsupported) { integrationError(e) }
        }
        assertEquals(3, reasons.distinct().size)
    }
}
