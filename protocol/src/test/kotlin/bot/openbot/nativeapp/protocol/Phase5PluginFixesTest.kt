package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase5PluginFixesTest {

    private fun withServer(block: suspend (MockWebServer, WorkspaceClient) -> Unit) = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("").toString().removeSuffix("/")
            val client = WorkspaceClient(DirectTransport(base, "test-token", "test"))
            block(server, client)
        } finally {
            server.shutdown()
        }
    }

    @Test fun waitingRetainsServerForRefresh() = withServer { server, client ->
        server.enqueue(MockResponse().setBody("""{"status":"waiting","message":"Approve access"}"""))
        val result = client.continueComposioApp("calendar", "bridge")
        assertIs<ConnectorConnectOutcome.Waiting>(result)
        assertEquals("bridge", result.serverName)
        assertEquals("Approve access", result.message)
    }

    @Test
    fun directAuthorizeSuccess() = withServer { server, client ->
        server.enqueue(MockResponse().setBody("""{"url":"https://backend.composio.dev/auth/gcal"}"""))
        val out = client.connectComposioApp("googlecalendar", catalogMode = "composio")
        assertIs<ConnectorConnectOutcome.OpenAuthUrl>(out)
        assertEquals("https://backend.composio.dev/auth/gcal", out.url)
        assertEquals(false, out.viaComposioConnect)
        assertEquals("/api/connectors/googlecalendar/authorize", server.takeRequest().path)
    }

    @Test
    fun fallbackToComposioConnectOnNoAppsService409() = withServer { server, client ->
        // 1. Direct authorize refuses with NO_APPS_SERVICE 409
        server.enqueue(
            MockResponse().setResponseCode(409).setBody(
                """{"error":"Connect this app from the dusk bot app on this computer, under apps. It signs in to your own Composio there."}""",
            ),
        )
        // 2. GET /api/connectors/composio-connect -> already added & signedIn
        server.enqueue(MockResponse().setBody("""{"added":true,"name":"composio-connect","signedIn":true,"enabled":true}"""))
        // 3. POST /api/connectors/composio-connect/apps/googlecalendar -> started with hosted link
        server.enqueue(MockResponse().setBody("""{"status":"started","url":"https://connect.composio.dev/link/ln_gcal"}"""))

        val out = client.connectComposioApp("googlecalendar", catalogMode = "composio")
        assertIs<ConnectorConnectOutcome.OpenAuthUrl>(out)
        assertTrue(out.viaComposioConnect)
        assertEquals("composio-connect", out.mcpServerName)
        assertEquals("https://connect.composio.dev/link/ln_gcal", out.url)

        assertEquals("/api/connectors/googlecalendar/authorize", server.takeRequest().path)
        assertEquals("/api/connectors/composio-connect", server.takeRequest().path)
        val startReq = server.takeRequest()
        assertEquals("POST", startReq.method)
        assertEquals("/api/connectors/composio-connect/apps/googlecalendar", startReq.path)
    }

    @Test
    fun composioConnectAddsServerAndStartsOAuthWhenNotSignedIn() = withServer { server, client ->
        server.enqueue(MockResponse().setBody("""{"added":false,"name":null,"signedIn":false,"enabled":false}"""))
        server.enqueue(MockResponse().setBody("""{"servers":[{"name":"composio-connect","type":"http","url":"https://connect.composio.dev/mcp","enabled":false}]}"""))
        server.enqueue(MockResponse().setBody("""{"auth":{"flowId":"f-cc","phase":"waiting","authorizationUrl":"https://connect.composio.dev/oauth/f-cc"}}"""))

        val out = client.connectComposioApp("googlecalendar", catalogMode = "composio-connect")
        assertIs<ConnectorConnectOutcome.NeedsComposioSignIn>(out)
        assertEquals("composio-connect", out.serverName)
        assertEquals("https://connect.composio.dev/oauth/f-cc", out.flow.url)
        assertEquals("f-cc", out.flow.flowId)

        assertEquals("/api/connectors/composio-connect", server.takeRequest().path)
        val addReq = server.takeRequest()
        assertEquals("POST", addReq.method)
        assertEquals("/api/mcp/servers", addReq.path)
        assertEquals(COMPOSIO_CONNECT_MCP_URL, WireJson.parseToJsonElement(addReq.body.readUtf8()).jsonObject.str("url"))
        assertEquals("/api/mcp/servers/composio-connect/sign-in", server.takeRequest().path)
    }

    @Test
    fun composioConnectAlreadyConnectedEnablesServer() = withServer { server, client ->
        server.enqueue(MockResponse().setBody("""{"added":true,"name":"composio-connect","signedIn":true,"enabled":false}"""))
        server.enqueue(MockResponse().setBody("""{"status":"connected"}"""))
        server.enqueue(MockResponse().setBody("""{"servers":[{"name":"composio-connect","type":"http","url":"https://connect.composio.dev/mcp","enabled":true}]}"""))

        val out = client.connectComposioApp("googlecalendar", catalogMode = "composio-connect")
        assertIs<ConnectorConnectOutcome.AlreadyConnected>(out)
        assertEquals("/api/connectors/composio-connect", server.takeRequest().path)
        assertEquals("/api/connectors/composio-connect/apps/googlecalendar", server.takeRequest().path)
        val patchReq = server.takeRequest()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/api/mcp/servers/composio-connect", patchReq.path)
        assertEquals(true, WireJson.parseToJsonElement(patchReq.body.readUtf8()).jsonObject.bool("enabled"))
    }

    @Test
    fun hostOnlyFallbackWhenComposioConnectUnavailable() = withServer { server, client ->
        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"not found"}"""))
        val out = client.connectComposioApp("googlecalendar", catalogMode = "unavailable")
        assertIs<ConnectorConnectOutcome.HostOnly>(out)
        assertTrue(out.reason.contains("computer", ignoreCase = true))
    }

    @Test
    fun siteIconBytesFetchesPngAndHandles404() = withServer { server, client ->
        val fakePng = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47)
        server.enqueue(MockResponse().setHeader("Content-Type", "image/png").setBody(Buffer().write(fakePng)))
        val got = client.siteIconBytes(appSlug = "googlecalendar")
        assertNotNull(got)
        assertEquals(4, got.size)
        assertEquals("/api/site-icon?app=googlecalendar", server.takeRequest().path)

        server.enqueue(MockResponse().setResponseCode(404).setBody("""{"error":"no icon"}"""))
        assertNull(client.siteIconBytes(domain = "unknown.invalid"))
        assertEquals("/api/site-icon?domain=unknown.invalid", server.takeRequest().path)
    }

    @Test
    fun marketplaceEntriesCarryDomainAndLogoMetadata() {
        val entries = Marketplace.build(
            catalog = listOf(ConnectorCatalogCard("googlecalendar", "Google Calendar", "Events", listOf("Productivity"), domain = "calendar.google.com", logo = "https://logos.composio.dev/api/googlecalendar")),
            connected = null,
            remoteApps = listOf(RemoteMcpApp("linear", "Linear", "Issues", "https://mcp.linear.app/mcp", listOf("Code"), domain = "linear.app")),
            servers = emptyList(),
            email = null,
            x = null,
            logins = null,
        )
        assertEquals("calendar.google.com", entries.first { it.id == "googlecalendar" }.domain)
        assertEquals("https://logos.composio.dev/api/googlecalendar", entries.first { it.id == "googlecalendar" }.logo)
        assertEquals("linear.app", entries.first { it.id == "linear" }.domain)
        assertEquals("1password.com", entries.first { it.id == "1password" }.domain)
        assertEquals("agentcard.sh", entries.first { it.id == "agentcard" }.domain)
    }
}
