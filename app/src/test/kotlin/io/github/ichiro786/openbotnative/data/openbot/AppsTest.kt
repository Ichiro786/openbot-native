package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class AppsTest {
    private val listing = """{"slug":"analytics","name":"Analytics","category":"data-analytics","tagline":"Data insights",
        "description":"Reports","creatorName":"Creator","version":"1.0","apps":[{"id":"reports","name":"Reports",
        "description":"Find reports","server":{"name":"reports","transport":"http","url":"https://example.org/mcp",
        "auth":[{"kind":"link"},{"kind":"key","fields":[{"id":"address","label":"Address","url":true},
        {"id":"key","label":"API key","header":"Authorization","prefix":"Bearer "}]}]}}]}"""
    private fun catalog(rows: String = listing) = pluginCatalog(Json.parseToJsonElement(
        """{"schemaVersion":1,"catalogSha256":"hash","updatedAt":"today","plugins":[$rows]}"""), true)
    private val values = mapOf("address" to "https://reports.example.org/path", "key" to "fixture")
    private fun response(body: String) = Json.parseToJsonElement("""{"status":200,"body":$body}""")

    @Test fun catalogFiltersBadRowsAndMatchesByServerAndTrustedUrl() {
        val plugin = catalog("""{},$listing,$listing""").single()
        val app = plugin.apps.single()
        val draft = app.config(values)
        assertEquals("Bearer fixture", draft.rows("headers").single().string("value"))
        assertEquals("https://reports.example.org/path", draft.string("url"))
        assertTrue(app.matches(draft))
        assertFalse(app.matches(JsonObject(draft + ("name" to JsonPrimitive("other")))))
        assertFalse(plugin.installed(emptyList()))
        for (bad in listOf("https://badexample.org", "http://example.org", "https://example.org@bad.com")) {
            assertTrue(runCatching { app.config(values + ("address" to bad)) }.isFailure)
        }
        assertTrue(runCatching { app.config(values - "key") }.isFailure)
        assertFalse(app.toString().contains("Bearer"))
    }

    @Test fun testsBeforeSavingAndTargetsTheInstalledId() = runTest {
        val calls = mutableListOf<String>()
        val app = catalog().single().apps.single()
        val draft = app.config(values)
        var rejected = true
        val session = IntegrationSession(OpenBotRpc { op, payload, _ ->
            assertEquals("http.request", op)
            val request = payload.obj()
            val path = request.string("path")
            calls += path
            assertEquals(if (path == "/v1/mcp-servers") "GET" else "POST", request.string("method"))
            val body = request["body"]
            when (path) {
                "/v1/mcp-servers/test", "/v1/mcp-servers/save" -> assertEquals(draft, body!!.obj()["config"])
                "/v1/mcp-servers/toggle" -> assertEquals(Json.parseToJsonElement("""{"mcpServerId":"r","enabled":false}"""), body)
                "/v1/mcp-servers/delete" -> assertEquals(Json.parseToJsonElement("""{"mcpServerId":"r"}"""), body)
            }
            when (path) {
                "/v1/mcp-servers/test" -> if (rejected) response("""{"toolCount":0,"error":"private"}""")
                    else response("""{"toolCount":2,"error":null}""")
                "/v1/mcp-servers/delete" -> response("[]")
                else -> response("[${JsonObject(draft + mapOf("id" to JsonPrimitive("r"), "enabled" to JsonPrimitive(!path.endsWith("toggle"))))}]")
            }
        })
        val error = runCatching { session.installMcp(draft) }.exceptionOrNull()
        assertNotNull(error)
        assertFalse(error.toString().contains("private"))
        assertEquals(listOf("/v1/mcp-servers/test"), calls)
        rejected = false
        session.installMcp(draft)
        val server = session.mcpServers().single()
        assertFalse(server.toString().contains("fixture"))
        session.changeMcp(server.id, false)
        session.changeMcp(server.id, null)
        assertEquals(listOf("test", "test", "save", "mcp-servers", "toggle", "delete"), calls.map { it.substringAfterLast('/') })
    }

    @Test fun connectorIsScopedToAccountAndChecksCapabilities() = runTest {
        val rpc = OpenBotRpc { _, payload, _ ->
            val request = payload.obj()
            when (request.string("path")) {
                "/v1/me" -> response("""{"role":"owner","disabled":false}""")
                "/v1/admin/connectors/messaging/enabled" -> {
                    assertEquals(Json.parseToJsonElement("""{"platform":"slack","workspaceId":"abc","enabled":false}"""), request["body"])
                    response("{}")
                }
                else -> error("unexpected route")
            }
        }
        IntegrationSession(rpc).chatAccount("slack", "abc", false)
        val blocked = IntegrationSession(OpenBotRpc { _,_,_ -> fail(); JsonNull }, absent = setOf("connectors-v1","mcp-servers-v1"))
        assertTrue(runCatching { blocked.chatAccount("slack", "abc", true) }.exceptionOrNull() is RpcFailure.Unsupported)
        assertTrue(runCatching { blocked.mcpServers() }.exceptionOrNull() is RpcFailure.Unsupported)
    }

    @Test fun browserReturnsAreBoundToTheRightPlatformAndNonce() {
        assertEquals("ok", messagingGrant("slack", "abc", "openbot://slack-workspace?nonce=abc&grant=ok"))
        assertNull(messagingGrant("slack", "abc", "openbot://discord-guild?nonce=abc&grant=ok"))
        assertNull(messagingGrant("slack", "abc", "openbot://slack-workspace?nonce=other&grant=ok"))
        assertNull(messagingGrant("slack", "abc", "openbot://slack-workspace.bad?nonce=abc&grant=ok"))
        assertNull(platformPage("telegram", "https://t.me@bad.example/"))
        assertNull(platformPage("protonpass","https://proton.me.evil.example/"))
        assertEquals("https://account.proton.me/",platformPage("protonpass","https://account.proton.me/"))
        assertEquals("https://t.me/bot", platformPage("telegram", "https://t.me/bot"))
        assertNull(relayQuery("http://localhost/callback?code=ok&state=other", "abc"))
        assertNull(relayQuery("https://bad.example/?code=ok&state=abc", "abc"))
        assertNotNull(relayQuery("http://localhost/callback?code=ok&state=abc", "abc"))
    }

    @Test fun handlesReadOnlyServersAndMissingSignInCapabilities() = runTest {
        val rpc = OpenBotRpc { _, payload, _ ->
            when (payload.obj().string("path")) {
                "/v1/mcp-access" -> response("""{"revision":1,"mine":{"a":"manage","b":"use"}}""")
                "/v1/admin/mcp-servers/sign-ins" -> response("""[{"mcpServerId":"a","signedIn":true}]""")
                else -> error("Unexpected request")
            }
        }
        val status = IntegrationSession(rpc).mcpStatus()
        assertTrue(status.canManage("a"))
        assertFalse(status.canManage("b"))
        assertFalse(status.canManage("missing"))
        assertTrue("a" in status.signedIn)
        val legacy = IntegrationSession(OpenBotRpc { _,_,_ -> fail(); JsonNull }, absent = setOf("mcp-access-v1","mcp-sign-in-v1"))
        assertTrue(legacy.mcpStatus().signedIn.isEmpty())
    }

    @Test fun refusesInjectedHeadersAndUnsafeCatalogRows() {
        val app = catalog().single().apps.single()
        assertTrue(runCatching { app.config(values + ("key" to "fixture\r\nInjected: value")) }.isFailure)
        assertTrue(catalog(listing.replace("https://example.org","http://example.org")).isEmpty())
        assertTrue(catalog(listing.replace("reports\",\"transport","openbot\",\"transport")).isEmpty())
        assertTrue(catalog(listing.replace("\"kind\":\"link\"","\"kind\":\"unsupported\"")).isEmpty())
    }

    @Test fun workspaceRolesAndAccountPlatformsDoNotLeakAcrossConnectors() = runTest {
        val member = IntegrationSession(OpenBotRpc { _, payload, _ ->
            assertEquals("/v1/me",payload.obj().string("path"))
            response("""{"role":"member","disabled":false}""")
        })
        assertEquals(403,(runCatching { member.connectorStatus("github") }.exceptionOrNull() as RpcFailure.Http).status)
        assertFalse(member.hasConnector("whatsapp-agent"))
        val session = IntegrationSession(OpenBotRpc { _, payload, _ ->
            if (payload.obj().string("path") == "/v1/me") response("""{"role":"owner","disabled":false}""")
            else response("""{"connections":[{"platform":"slack","workspaceId":"a","workspaceName":"demo","enabled":true}]}""")
        })
        assertTrue(runCatching { session.connectorStatus("telegram") }.exceptionOrNull() is RpcFailure.Malformed)
    }

    @Test fun pausedAndExpiredAccountsAreStillInstalled() {
        fun summary(row: String) = connectorSummary(Json.parseToJsonElement(row).obj())
        assertFalse(summary("""{"connections":[]}""").installed)
        assertTrue(summary("""{"connections":[{"state":"paused","enabled":false}]}""").installed)
        assertTrue(summary("""{"state":"expired"}""").installed)
        assertFalse(summary("""{"state":"disconnected"}""").installed)
    }

    @Test fun messagingRequiresAnAssignedLiveBotAndOnlySharedPlatformsReuseIt() {
        val status = Json.parseToJsonElement("""{"connections":[
            {"state":"connected","enabled":true,"orchestratorAgentId":"a"},
            {"state":"connected","enabled":true,"orchestratorAgentId":null}]}""").obj()
        assertEquals("Needs attention", connectorSummary(status, "slack", setOf("a")).label)
        assertEquals("Needs attention", connectorSummary(status, "telegram", emptySet()).label)
        assertEquals("Connected", connectorSummary(status, "telegram", setOf("a")).label)
        assertEquals("Connected", connectorSummary(status, "whatsapp", setOf("a")).label)
    }
}
