package io.github.ichiro786.openbotnative.data.openbot

import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.protocol.CallbackProblem
import bot.openbot.nativeapp.protocol.CallbackValidation
import bot.openbot.nativeapp.protocol.McpSignInState
import bot.openbot.nativeapp.protocol.Reply
import bot.openbot.nativeapp.protocol.Transport
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.ui.settings.AuthNavigationDecision
import bot.openbot.nativeapp.ui.settings.OpenBotRelayViewModel
import bot.openbot.nativeapp.ui.settings.ReturnSession
import bot.openbot.nativeapp.ui.settings.classifyAuthNavigation
import bot.openbot.nativeapp.ui.settings.isWebViewDisallowedText
import bot.openbot.nativeapp.ui.settings.isWebViewDisallowedUrl
import bot.openbot.nativeapp.ui.settings.receiveMcpSignInReturn
import bot.openbot.nativeapp.ui.settings.receiveMessagingReturn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Rc14ConnectorSignInTest {
    private val gmailAuth =
        "https://accounts.google.com/o/oauth2/v2/auth?client_id=test&redirect_uri=http%3A%2F%2F127.0.0.1%3A47615%2Fcb&response_type=code&state=s-999"

    @Before
    fun setupMain() {
        Dispatchers.setMain(Dispatchers.Unconfined)
    }

    @After
    fun resetMain() {
        Dispatchers.resetMain()
    }

    @Test
    fun inAppWebViewInterceptsLoopbackAndDetectsGoogleDisallowedUserAgent() {
        val intercepted = classifyAuthNavigation(
            gmailAuth,
            "http://127.0.0.1:47615/cb?code=4/0A_code&state=s-999&scope=email",
        )
        assertTrue(intercepted is AuthNavigationDecision.Intercepted)
        assertEquals("4/0A_code", (intercepted as AuthNavigationDecision.Intercepted).valid.code)

        // Mismatched loopback URL is caught BEFORE WebView attempts TCP connect to 127.0.0.1
        val mismatch = classifyAuthNavigation(
            gmailAuth,
            "http://localhost:47615/cb?code=4/0A_code&state=wrong-state",
        )
        assertTrue(mismatch is AuthNavigationDecision.CallbackMismatch)
        assertEquals(CallbackProblem.StateMismatch, (mismatch as AuthNavigationDecision.CallbackMismatch).invalid.problem)

        // Google disallowed_useragent detection triggers graceful external-browser fallback
        assertTrue(isWebViewDisallowedUrl("https://accounts.google.com/v3/signin/rejected?error=disallowed_useragent"))
        assertTrue(isWebViewDisallowedText("Error 403: disallowed_useragent — This browser or app may not be secure."))
        assertEquals(
            AuthNavigationDecision.WebViewDisallowed,
            classifyAuthNavigation(gmailAuth, "https://accounts.google.com/signin/oauth/error?errorCode=disallowed_useragent"),
        )

        // Normal OAuth steps stay inside WebView; unsafe schemes are blocked
        assertEquals(AuthNavigationDecision.AllowInWebView, classifyAuthNavigation(gmailAuth, "https://accounts.google.com/o/oauth2/v2/auth?x=1"))
        assertEquals(AuthNavigationDecision.IgnoreUnsafe, classifyAuthNavigation(gmailAuth, "javascript:alert(1)"))
        assertEquals(AuthNavigationDecision.IgnoreUnsafe, classifyAuthNavigation(gmailAuth, "file:///etc/passwd"))
    }

    @Test
    fun capabilityBasedRelaySelectionPrefersHostedReturnThenDeepLinkThenLoopback() = runTest {
        val paths = mutableListOf<String>()
        fun sessionWith(vararg caps: String): IntegrationSession {
            val rpc = OpenBotRpc { _, payload, _ ->
                val p = payload.jsonObject.string("path")
                paths += p
                buildJsonObject {
                    put("status", 200)
                    put("body", Json.parseToJsonElement("""{"flowId":"flow-1","expiresAt":999999}"""))
                }
            }
            return IntegrationSession(rpc, offered = caps.toSet())
        }

        val config = mcpConfig("gmail", true, "https://gmailmcp.googleapis.com/mcp/v1", "", emptyList(), emptyMap())

        val hosted = sessionWith("sign-in-relay-v1", "sign-in-relay-return-v1", "sign-in-relay-deep-link-v1")
        assertEquals(RelayReturnStrategy.HostedReturn, hosted.preferredMcpRelayStrategy())
        hosted.startMcpRelay(config)
        assertEquals("/v1/admin/sign-in-relay/mcp/start-return", paths.last())

        val deep = sessionWith("sign-in-relay-v1", "sign-in-relay-deep-link-v1")
        assertEquals(RelayReturnStrategy.DeepLink, deep.preferredMcpRelayStrategy())
        deep.startMcpRelay(config)
        assertEquals("/v1/admin/sign-in-relay/mcp/start-deep-link", paths.last())

        val loopback = sessionWith("sign-in-relay-v1")
        assertEquals(RelayReturnStrategy.Loopback, loopback.preferredMcpRelayStrategy())
        loopback.startMcpRelay(config)
        assertEquals("/v1/admin/sign-in-relay/mcp/start", paths.last())

        assertTrue("sign-in-relay-return-v1" in capabilities)
        assertTrue("sign-in-relay-deep-link-v1" in capabilities)
    }

    @Test
    fun relayResponseValidatorHandlesEquivalenceAndSpecificErrors() {
        val ok = validateRelayResponse(gmailAuth, "  localhost:47615/cb?code=abc&state=s-999 \n", "s-999")
        assertTrue(ok is CallbackValidation.Valid)
        assertEquals("code=abc&state=s-999", (ok as CallbackValidation.Valid).query)

        val deep = validateRelayResponse(null, "openbot://mcp-sign-in?code=abc&state=s-999", "s-999")
        assertTrue(deep is CallbackValidation.Valid)

        val wrongState = validateRelayResponse(gmailAuth, "http://127.0.0.1:47615/cb?code=abc&state=other", "s-999")
        assertTrue(wrongState is CallbackValidation.Invalid)
        assertEquals(CallbackProblem.StateMismatch, (wrongState as CallbackValidation.Invalid).problem)
    }

    @Test
    fun connectorStatusPreservesGitHubUnavailableAndPasswordManagerErrors() = runTest {
        val rpc = OpenBotRpc { _, payload, _ ->
            val path = payload.jsonObject.string("path")
            val body = when (path) {
                "/v1/me" -> """{"role":"admin","disabled":false}"""
                "/v1/admin/connectors/github/status" -> """{"available":false,"state":"disconnected","error":"GitHub OAuth app not configured"}"""
                "/v1/admin/connectors/onepassword/status" -> """{"state":"disconnected","vaultNames":[],"loginCount":null,"error":"Invalid service account token"}"""
                "/v1/admin/connectors/bitwarden/status" -> """{"state":"connected","serverUrl":"https://vault.example.com","error":null}"""
                "/v1/admin/password-managers/list" -> """{"managers":[{"manager":"protonpass","state":"disconnected","step":null,"methods":["browser"],"signInUrl":null,"errorCode":"plan","error":"Upgrade plan"}]}"""
                else -> error("Unexpected $path")
            }
            buildJsonObject {
                put("status", 200)
                put("body", Json.parseToJsonElement(body))
            }
        }
        val session = IntegrationSession(rpc)

        val gh = session.connectorStatus("github")
        assertEquals(JsonPrimitive(false), gh["available"])
        assertEquals("GitHub OAuth app not configured", gh.text("error"))
        assertEquals("Host setup required", connectorSummary(gh, "github").label)

        val op = session.connectorStatus("onepassword")
        assertEquals("Invalid service account token", op.text("error"))

        val bw = session.connectorStatus("bitwarden")
        assertEquals("https://vault.example.com", bw.text("serverUrl"))

        val pp = session.connectorStatus("protonpass")
        assertEquals("plan", pp.text("errorCode"))
        assertEquals("Upgrade plan", pp.text("error"))
    }

    @Test
    fun returnSessionGivesSpecificErrorAndSurvivesOfflineReconnect() = runBlocking {
        val calls = mutableListOf<String>()
        val transport = object : Transport {
            override val kind = "test"
            override val label = "test"
            override fun close() {}
            override suspend fun call(
                method: String,
                path: String,
                headers: Map<String, String>,
                body: ByteArray?,
                stream: Boolean,
                timeoutMs: Long,
            ): Reply {
                calls += path
                return Reply(200, emptyMap(), """{"phase":"succeeded"}""".byteInputStream())
            }
        }
        val client = WorkspaceClient(transport)
        val session = ReturnSession()
        val pending = McpSignInState("flow-1", "waiting", gmailAuth, null, true, null)
        session.bind("place-1", client)
        session.start(client, "gmail", pending)

        // State mismatch surfaces specific error, not generic mismatch
        session.finish("http://127.0.0.1:47615/cb?code=abc&state=wrong")
        assertNotNull(session.error)
        assertFalse(session.error!!.contains("That response doesn’t match"))
        assertTrue(session.error!!.contains("different sign-in"))
        assertTrue(calls.isEmpty())

        // Offline transition preserves active flow; reconnect completes it
        session.bind("place-1", null)
        assertEquals(pending, session.flow)
        session.bind("place-1", client)
        session.finish("http://localhost:47615/cb?code=abc&state=s-999")
        session.viewModelScope.coroutineContext.job.children.toList().joinAll()
        assertEquals("succeeded", session.flow?.phase)
        assertEquals(listOf("/api/mcp/servers/gmail/sign-in/flow-1"), calls)
    }

    @Test
    fun relayViewModelAndDeepLinkReceiversPreserveStateSafely() {
        val vm = OpenBotRelayViewModel()
        vm.bind("flow-a")
        vm.authorizeUrl = gmailAuth
        vm.opened = true
        vm.showInAppAuth = true
        // Re-binding same flow preserves in-memory state across recomposition
        vm.bind("flow-a")
        assertTrue(vm.opened)
        assertTrue(vm.showInAppAuth)
        // Binding new flow resets cleanly
        vm.bind("flow-b")
        assertFalse(vm.opened)
        assertFalse(vm.showInAppAuth)

        assertTrue(receiveMessagingReturn("openbot://slack-workspace?nonce=n1&grant=g1"))
        assertTrue(receiveMessagingReturn("openbot://discord-guild?nonce=n2&grant=g2"))
        assertFalse(receiveMessagingReturn("openbot://other?nonce=n1&grant=g1"))
        assertTrue(receiveMcpSignInReturn("openbot://mcp-sign-in?code=c1&state=s1"))
        assertFalse(receiveMcpSignInReturn("https://openbot.run/other"))
    }
}
