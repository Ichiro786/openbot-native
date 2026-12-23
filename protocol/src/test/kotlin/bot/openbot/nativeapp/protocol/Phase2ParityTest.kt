package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase2ParityTest {
    @Test
    fun sealedEmailRequiresCapabilityAndResealsOnlyOnce() = runTest {
        fun envelope(id: String) = buildJsonObject {
            val key = signedTestSealKey(id)
            put("sealKey", buildJsonObject {
                put("keyId", id)
                put("x", key.x)
                put("y", key.y)
                put("identity", key.identity)
                put("signature", key.signature)
            })
        }.toString()
        val answers = ArrayDeque<Pair<Int, String>>()
        val ids = mutableListOf<String?>()
        val transport = object : Transport {
            override val kind = "test"
            override val label = "test"
            override fun close() {}
            override suspend fun call(method: String, path: String, headers: Map<String, String>, body: ByteArray?, stream: Boolean, timeoutMs: Long): Reply {
                if (method == "GET") {
                    assertEquals("/api/seal-key", path)
                    return Reply(200, emptyMap(), envelope("first").byteInputStream())
                }
                assertEquals("POST", method)
                assertEquals("/api/email/accounts", path)
                assertEquals(90_000L, timeoutMs)
                val json = WireJson.parseToJsonElement(checkNotNull(body).decodeToString()).jsonObject
                assertEquals(setOf("sealed"), json.keys)
                val sealed = json.getValue("sealed").jsonObject
                assertEquals(setOf("keyId", "encapsulatedKey", "ciphertext"), sealed.keys)
                ids += sealed.str("keyId")
                val (status, answer) = answers.removeFirst()
                return Reply(status, emptyMap(), answer.byteInputStream())
            }
        }
        val client = WorkspaceClient(transport)
        val status = EmailStatus("signed-out", emptyList(), true)
        suspend fun connect(state: EmailStatus = status) = client.connectEmail(state, "a@example.org", "test",
            mapOf("imapHost" to "mail.example.org", "imapPort" to "993", "username" to "a"))
        assertFailsWith<IllegalArgumentException> { connect(status.copy(sealedConnect = false)) }
        assertFailsWith<IllegalArgumentException> { connect(status.copy(state = "unavailable")) }
        assertEquals("""["openmausbot-sealed-value-v1","first","email.connect",[]]""", String(SealedFields.aad("first", "email.connect")))
        answers.add(409 to envelope("second"))
        answers.add(200 to """{"ok":false,"error":"Enter server settings","needsServer":true}""")
        val answer = connect()
        assertFalse(answer.ok)
        assertTrue(answer.needsServer)
        assertEquals("Enter server settings", answer.error)
        assertEquals(listOf<String?>("first", "second"), ids)
        for (failure in listOf(409 to "{}", 400 to envelope("ignored"))) {
            answers.add(failure)
            assertFailsWith<HttpError> { connect() }
        }
        answers.add(409 to envelope("second"))
        answers.add(409 to envelope("third"))
        assertFailsWith<HttpError> { connect() }
        assertEquals(6, ids.size)

        var pin: String? = null
        val paired = WorkspaceClient(transport) { identity ->
            if (pin != null && pin != identity) throw SealTrustError()
            pin = identity
        }
        answers.add(409 to envelope("substituted"))
        assertFailsWith<SealTrustError> { paired.connectEmail(status, "a@example.org", "test") }
        assertEquals(7, ids.size)
    }

    @Test
    fun emailWaitsForDiscoveryAndReportsReadOnlySuccess() = withServer { server, client ->
        val key = signedTestSealKey()
        server.enqueue(MockResponse().setBody("""{"sealKey":{"keyId":"${key.keyId}","x":"${key.x}","y":"${key.y}","identity":"${key.identity}","signature":"${key.signature}"}}"""))
        server.enqueue(MockResponse().setHeadersDelay(46, java.util.concurrent.TimeUnit.SECONDS)
            .setBody("""{"ok":true,"sending":{"ok":false}}"""))
        val result = client.connectEmail(EmailStatus("signed-out", emptyList(), true), "a@example.org", "test")
        assertTrue(result.ok)
        assertEquals(false, result.sending)
    }
    @Test
    fun providerAndSlackReturnsUseOnlyTheirOwnPayloads() = withServer { server, client ->
        val auth = "https://example.org/start?redirect_uri=http://localhost:4900/back&state=expected"
        val flow = SignInFlow("waiting", "flow", auth, null, null)
        val response = java.util.UUID.randomUUID().toString()
        val callback = "http://localhost:4900/back?state=expected&code=$response"
        assertFalse(validProviderReturn(flow, response, allowCode = false))
        assertFalse(validProviderReturn(flow, callback.replace("4900", "5000"), allowCode = true))
        for (isCode in listOf(false, true)) {
            server.enqueue(MockResponse().setBody("{}"))
            val value = if (isCode) response else callback
            client.finishSignIn("provider", flow, value, isCode)
            val req = server.takeRequest()
            assertEquals("/api/instances/provider/auth/complete", req.path)
            assertTrue(WireJson.parseToJsonElement(req.body.readUtf8()) == buildJsonObject {
                put("flowId", "flow")
                put(if (isCode) "code" else "callbackUrl", value)
            })
        }
        val state = "a".repeat(64)
        val link = DeepLinks.parse("openbot-native://slack/oauth?code=$response&state=$state") as DeepLinkTarget.SlackOAuth
        server.enqueue(MockResponse().setBody("{}"))
        client.exchangeSlack(link)
        val req = server.takeRequest()
        assertEquals("/api/slack/oauth", req.path)
        assertTrue(WireJson.parseToJsonElement(req.body.readUtf8()) == buildJsonObject {
            put("code", response)
            put("state", state)
        })
    }

    @Test
    fun callbackBoundToAuthorizationAndSingleResult() {
        for (base in listOf("http://127.0.0.1:47615", "http://localhost:4567", "http://[::1]:4567", "https://example.org", "openbot-native://return")) {
            val auth = "https://example.org/start?redirect_uri=$base/back&state=expected"
            val valid = "$base/back?state=expected&error=denied"
            assertTrue(validCallback(auth, valid))
            for (bad in listOf(valid.replace("expected", "other"), valid.replace("/back", "/wrong"),
                valid.replace(":47615", ":47616").takeIf { base.endsWith("47615") } ?: "",
                valid + "&state=expected", valid + "&code=", valid + "#fragment", valid + "&error=again",
                valid.replace("://", "://user@"), valid + "x".repeat(16384), "$base/back?state=expected")) {
                assertFalse(validCallback(auth, bad))
            }
            assertFalse(validCallback(auth + "&state=expected", valid))
            assertFalse(validCallback(auth, valid.replace("error=denied", "code=" + "x".repeat(4097))))
            assertFalse(validCallback(auth, valid.replace("error=denied", "error=")))
        }
        val unsafe = "http://localhost.example.org:47615/back"
        assertFalse(validCallback("https://example.org/?redirect_uri=$unsafe", "$unsafe?error=denied"))
    }

    @Test
    fun mcpCallbackAndTerminalPhases() = withServer { server, client ->
        val auth = "https://example.org/start?redirect_uri=http://127.0.0.1:47615/back&state=expected"
        val flow = McpSignInState.from(buildJsonObject {
            put("authorizationUrl", auth)
            put("flowId", "flow")
            put("expiresAt", "2030-01-01T00:00:00Z")
        })
        assertTrue(flow.canPaste)
        assertNotNull(flow.expiresAt)
        assertFalse(flow.terminal)
        for (phase in listOf("failed", "expired", "cancelled", "succeeded")) assertTrue(flow.copy(phase = phase).terminal)
        server.enqueue(MockResponse().setBody("""{"auth":{"phase":"succeeded","pasteBack":true}}"""))
        val callback = "http://127.0.0.1:47615/back?state=expected&code=" + java.util.UUID.randomUUID()
        assertTrue(client.completeMcpSignIn("vercel", flow, callback).pasteBack)
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/mcp/servers/vercel/sign-in/flow", request.path)
        assertTrue(WireJson.parseToJsonElement(request.body.readUtf8()) == buildJsonObject { put("callbackUrl", callback) })
    }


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

    @Test
    fun connectorsCatalogConnectedDirectoryAndAuthorizeFlow() = withServer { server, client ->
        server.enqueue(MockResponse().setBody("""{"mode":"composio","cards":[{"slug":"gmail","label":"Gmail","blurb":"Read and send email","categories":["Communication"]}]}"""))
        val cat = client.connectorCatalog()
        assertEquals("composio", cat.mode)
        assertEquals(1, cat.cards.size)
        assertEquals("gmail", cat.cards[0].slug)
        assertEquals("/api/connectors/catalog", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"authoritative":true,"composioConnect":["notion"],"services":{"gmail":{"connected":true,"accounts":[{"id":"acc-1","status":"expired","alias":"Work","needsReconnect":true}]}}}"""))
        val conn = client.connectedApps()
        assertTrue(conn.authoritative)
        assertTrue("notion" in conn.composioConnect)
        assertNotNull(conn.services["gmail"]?.staleAccount)
        assertEquals("/api/connectors/connected", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"apps":[{"id":"linear","source":"remote-mcp","label":"Linear","description":"Issues","url":"https://mcp.linear.app/mcp","categories":["Code"]}]}"""))
        val dir = client.connectorDirectory()
        assertEquals(1, dir.size)
        assertEquals("https://mcp.linear.app/mcp", dir[0].url)
        assertEquals("/api/connectors/directory", server.takeRequest().path)

        // A cancelled reconnect must leave the previous account intact.
        server.enqueue(MockResponse().setBody("""{"url":"https://auth.example.com/connect"}"""))
        val url = client.authorizeConnector("gmail", alias = "Work")
        assertEquals("https://auth.example.com/connect", url)
        val authReq = server.takeRequest()
        assertEquals("POST", authReq.method)
        assertEquals("/api/connectors/gmail/authorize", authReq.path)
        assertEquals("Work", WireJson.parseToJsonElement(authReq.body.readUtf8()).jsonObject.str("alias"))
    }

    @Test
    fun nativeConnectorsEmailXAndOnePassword() = withServer { server, client ->
        server.enqueue(MockResponse().setBody("""{"state":"connected","accounts":[{"address":"me@example.com","imapHost":"imap.gmail.com"}]}"""))
        val email = client.emailStatus()
        assertTrue(email.connected)
        assertFalse(email.sealedConnect)
        assertTrue(EmailStatus.from(buildJsonObject { put("sealedConnect", true) }).sealedConnect)
        assertEquals("me@example.com", email.accounts.single().address)
        assertEquals("/api/email", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"state":"disconnected","accounts":[]}"""))
        val afterDel = client.disconnectEmailAccount("me@example.com")
        assertFalse(afterDel.connected)
        assertEquals("DELETE", server.takeRequest().method)

        server.enqueue(MockResponse().setBody("""{"using":"oauth"}"""))
        assertTrue(client.xStatus().connected)
        assertEquals("/api/x/status", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"onePassword":{"connected":true,"vaults":[{"id":"v1"}]},"logins":[{"id":"l1"}]}"""))
        val logins = client.loginsOverview()
        assertTrue(logins.onePassword.connected)
        assertEquals(1, logins.onePassword.vaultCount)
        assertEquals(1, logins.loginCount)
        assertEquals("/api/logins", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"onePassword":{"connected":true,"vaults":[{"id":"v1"},{"id":"v2"}]}}"""))
        assertEquals(2, client.refreshOnePassword().vaultCount)
        assertEquals("/api/logins/1password/refresh", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"onePassword":{"connected":false,"vaults":[]}}"""))
        assertFalse(client.disconnectOnePassword().connected)
        assertEquals("DELETE", server.takeRequest().method)
    }

    @Test
    fun mcpServerCrudToggleTestAndOAuthFlow() = withServer { server, client ->
        val oneServerJson = """{"servers":[{"name":"linear","type":"http","url":"https://mcp.linear.app/mcp","enabled":true,"auth":"needs-sign-in"}]}"""
        server.enqueue(MockResponse().setBody(oneServerJson))
        val listed = client.mcpServers()
        assertEquals(1, listed.size)
        assertTrue(listed[0].needsSignIn)
        assertEquals("/api/mcp/servers", server.takeRequest().path)

        // Add
        server.enqueue(MockResponse().setBody(oneServerJson))
        client.addMcpServer("Linear", "http", url = "https://mcp.linear.app/mcp", headers = mapOf("X-Key" to "abc"))
        val postReq = server.takeRequest()
        assertEquals("POST", postReq.method)
        assertEquals("/api/mcp/servers", postReq.path)
        val postBody = WireJson.parseToJsonElement(postReq.body.readUtf8()).jsonObject
        assertEquals("linear", postBody.str("name"))
        assertEquals("abc", postBody.obj("headers")?.str("X-Key"))

        // Toggle disable
        server.enqueue(MockResponse().setBody("""{"servers":[{"name":"linear","type":"http","url":"https://mcp.linear.app/mcp","enabled":false}]}"""))
        val toggled = client.setMcpServerEnabled("linear", false)
        assertFalse(toggled.single().enabled)
        val patchReq = server.takeRequest()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/api/mcp/servers/linear", patchReq.path)
        assertEquals(false, WireJson.parseToJsonElement(patchReq.body.readUtf8()).jsonObject.bool("enabled"))

        // Test
        server.enqueue(MockResponse().setBody("""{"ok":true,"tools":12}"""))
        assertEquals(true, client.testMcpServer("linear").bool("ok"))
        assertEquals("/api/mcp/servers/linear/test", server.takeRequest().path)

        // OAuth sign-in start, poll, cancel, sign-out
        server.enqueue(MockResponse().setBody("""{"auth":{"flowId":"f-1","phase":"pending","authorizationUrl":"https://linear.app/oauth"}}"""))
        val started = client.startMcpSignIn("linear")
        assertEquals("f-1", started.flowId)
        assertEquals("https://linear.app/oauth", started.url)
        assertEquals("/api/mcp/servers/linear/sign-in", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"auth":{"flowId":"f-1","phase":"succeeded"}}"""))
        assertEquals("succeeded", client.mcpSignInStatus("linear", "f-1").phase)
        assertEquals("/api/mcp/servers/linear/sign-in/f-1", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"ok":true}"""))
        client.cancelMcpSignIn("linear", "f-1")
        assertEquals("DELETE", server.takeRequest().method)

        server.enqueue(MockResponse().setBody("""{"servers":[]}"""))
        client.signOutMcpServer("linear")
        assertEquals("/api/mcp/servers/linear/sign-out", server.takeRequest().path)

        // Delete
        server.enqueue(MockResponse().setBody("""{"servers":[]}"""))
        assertTrue(client.deleteMcpServer("linear").isEmpty())
        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/api/mcp/servers/linear", delReq.path)
    }

    @Test
    fun perBotConnectorGrantsPatchAndParsing() = withServer { server, client ->
        val grants = buildJsonObject { put("gmail", buildJsonObject { put("tools", "*") }) }
        server.enqueue(MockResponse().setBody("""{"bot":{"id":"b1","name":"Ops","threadId":"t1","connectorTools":{"gmail":{"tools":"*"},"slack":{"tools":[]}}}}"""))
        val updated = client.setBotConnectorTools("b1", grants)
        assertNotNull(updated)
        val parsed = updated.connectorGrants()
        assertNotNull(parsed)
        assertEquals(true, parsed["gmail"])
        assertEquals(false, parsed["slack"])
        val req1 = server.takeRequest()
        assertEquals("PATCH", req1.method)
        assertEquals("/api/bots/b1", req1.path)

        // Reset to all connected apps (connectorTools: null)
        server.enqueue(MockResponse().setBody("""{"bot":{"id":"b1","name":"Ops","threadId":"t1"}}"""))
        val reset = client.setBotConnectorTools("b1", null)
        assertNull(reset?.connectorGrants())
        val req2 = server.takeRequest()
        val body2 = WireJson.parseToJsonElement(req2.body.readUtf8()).jsonObject
        assertEquals(JsonNull, body2["connectorTools"])
    }

    @Test
    fun templatesOrgLibraryImportAndExportEndpoints() = withServer { server, client ->
        // Ready bot creation (POST + PATCH)
        server.enqueue(MockResponse().setBody("""{"bot":{"id":"b-new","name":"Coder","threadId":"t-new"}}"""))
        server.enqueue(MockResponse().setBody("""{"bot":{"id":"b-new","name":"Coder","title":"Software Engineer","threadId":"t-new"}}"""))
        val spec = ReadyBots.ALL.first { it.id == "coder" }
        val bot = client.addReadyBot(spec)
        assertEquals("b-new", bot?.id)
        assertEquals("/api/bots", server.takeRequest().path)
        val patchReq = server.takeRequest()
        assertEquals("/api/bots/b-new", patchReq.path)
        assertEquals("Software Engineer", WireJson.parseToJsonElement(patchReq.body.readUtf8()).jsonObject.str("title"))

        // Community catalog & team fetch
        server.enqueue(MockResponse().setBody("""{"teams":[{"id":"eng-team","name":"Engineering","description":"Ship faster","category":"work","memberCount":3}]}"""))
        val teams = client.teamLibraryCatalog()
        assertEquals(1, teams.size)
        assertEquals(3, teams[0].memberCount)
        assertEquals("/api/team-library/catalog", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"manifest":{"format":"theme.package","name":"Engineering","members":[]}}"""))
        val manifest = client.teamLibraryTeam("eng-team")
        assertEquals("Engineering", manifest.str("name"))
        assertEquals("/api/team-library/teams/eng-team", server.takeRequest().path)

        // GitHub import fetch
        server.enqueue(MockResponse().setBody("""{"manifest":{"format":"theme.package","name":"GH Team","members":[{"name":"A"}]}}"""))
        val gh = client.teamLibraryGithub("https://github.com/OpenBot/example")
        assertEquals("GH Team", gh.str("name"))
        val ghReq = server.takeRequest()
        assertEquals("POST", ghReq.method)
        assertEquals("/api/team-library/github", ghReq.path)

        // Import team
        server.enqueue(MockResponse().setBody("""{"bots":[{"id":"b10","name":"A","threadId":"t10"}],"groups":[],"presets":[{"id":"p1"}]}"""))
        val imported = client.importTeam(gh)
        assertEquals(1, imported.bots.size)
        assertEquals(1, imported.presetsCount)
        val impReq = server.takeRequest()
        assertEquals("POST", impReq.method)
        assertEquals("/api/teams/import?mode=add", impReq.path)

        // Org library list & add
        server.enqueue(MockResponse().setBody("""{"organizationName":"Acme","packages":[{"packageId":"pkg-1","name":"Sales Pack","tagline":"Outbound","memberCount":2,"added":false}]}"""))
        val org = client.orgLibrary()
        assertEquals("Acme", org.orgName)
        assertEquals("pkg-1", org.packages.single().packageId)
        assertEquals("/api/org-library", server.takeRequest().path)

        server.enqueue(MockResponse().setBody("""{"bots":[{"id":"b11","name":"Outreach","threadId":"t11"}],"groups":[]}"""))
        val orgRes = client.addOrgLibraryPackage("pkg-1")
        assertEquals(1, orgRes.bots.size)
        assertEquals("/api/org-library/add", server.takeRequest().path)

        // Export preset
        server.enqueue(MockResponse().setBody("""{"document":{"format":"theme.package","name":"Nova Preset","members":[{"id":"b1"}]}}"""))
        val exported = client.exportBotPreset(listOf("b1"), "Nova Preset", "My bot")
        assertEquals("nova-preset.openbot.json", exported.filename)
        assertTrue(exported.jsonText.contains("theme.package"))
        val expReq = server.takeRequest()
        assertEquals("POST", expReq.method)
        assertEquals("/api/teams/export", expReq.path)
        val expBody = WireJson.parseToJsonElement(expReq.body.readUtf8()).jsonObject
        assertEquals("package", expBody.str("format"))

        // Error propagation
        server.enqueue(MockResponse().setResponseCode(403).setBody("""{"error":"Owner only"}"""))
        val err = assertFailsWith<HttpError> { client.orgLibrary() }
        assertEquals(403, err.status)
    }

    @Test
    fun marketplaceBuildFilterAndSorting() {
        val entries = Marketplace.build(
            catalog = listOf(
                ConnectorCatalogCard("slack", "Slack", "Team chat", listOf("Communication")),
                ConnectorCatalogCard("stripe", "Stripe", "Payments", listOf("Finance")),
                ConnectorCatalogCard("vercel", "Vercel", "Hosting", listOf("Code")),
            ),
            connected = ConnectedAppsAnswer(
                services = mapOf(
                    "slack" to ConnectorServiceStatus("slack", false, listOf(ConnectorAccount("a1", "expired", needsReconnect = true))),
                ),
                composioConnect = setOf("stripe"),
                authoritative = true,
            ),
            remoteApps = listOf(
                RemoteMcpApp("linear", "Linear", "Issue tracker", "https://mcp.linear.app/mcp", listOf("Code")),
                RemoteMcpApp("vercel", "Vercel", "Hosting", "https://mcp.vercel.com", listOf("Code")),
                RemoteMcpApp("public", "Public", "Data", "https://example.org", listOf("Code"), auth = "none"),
            ),
            servers = listOf(
                McpServer("whop", "http", "https://mcp.whop.com/mcp", null, emptyList(), true, "signed-in", null, null, null, JsonObject(emptyMap())),
                McpServer("custom-db", "stdio", null, "npx", listOf("db-mcp"), true, null, null, null, null, JsonObject(emptyMap())),
            ),
            email = EmailStatus("connected", listOf(EmailAccount("a@b.com"))),
            x = XConnectorStatus(null),
            logins = LoginsOverview(OnePasswordStatus(false), 0),
        )

        assertTrue(entries.any { it.kind == PluginKind.RemoteMcp && it.remoteUrl == "https://mcp.vercel.com" })
        assertTrue(entries.any { it.id == "vercel" && it.kind == PluginKind.Composio })
        assertFalse(entries.single { it.id == "public" }.requiresOAuth)
        // Connected entries sort first, then needsReconnect, then alphabetical
        val connectedFirst = entries.takeWhile { it.connected }
        assertTrue(connectedFirst.any { it.id == "stripe" })
        assertTrue(connectedFirst.any { it.id == "whop" })
        assertTrue(connectedFirst.any { it.id == "email" })
        assertTrue(connectedFirst.any { it.id == "mcp:custom-db" })

        val onlyConnected = Marketplace.filter(entries, "", "connected")
        assertTrue(onlyConnected.any { it.id == "slack" && it.needsReconnect })
        assertFalse(onlyConnected.any { it.id == "linear" })

        val searchLinear = Marketplace.filter(entries, "issue", "all")
        assertEquals(listOf("linear"), searchLinear.map { it.id })
    }

    @Test
    fun readyBotsAndTeamImportParserJsonAndZip() {
        assertEquals(17, ReadyBots.ALL.size)
        assertTrue(ReadyBots.filter("code", "work").any { it.id == "coder" })
        assertTrue(ReadyBots.filter("", "design").all { it.category == "design" })

        // JSON import
        val jsonBytes = """{"format":"theme.package","name":"Ops Pack","members":[{"name":"Ops"},{"name":"Notes"}]}""".toByteArray()
        val parsedJson = TeamImportParser.parseBytes(jsonBytes, "ops.openbot.json")
        assertEquals("Ops Pack" to 2, TeamImportParser.previewSummary(parsedJson))

        // Valid ZIP import
        val zipOut = ByteArrayOutputStream()
        ZipOutputStream(zipOut).use { zos ->
            zos.putNextEntry(ZipEntry("readme.txt"))
            zos.write("hello".toByteArray())
            zos.closeEntry()
            zos.putNextEntry(ZipEntry("team.openbot.json"))
            zos.write(jsonBytes)
            zos.closeEntry()
        }
        val parsedZip = TeamImportParser.parseBytes(zipOut.toByteArray(), "backup.zip")
        assertEquals("Ops Pack", parsedZip.str("name"))

        val oversized = ByteArrayOutputStream()
        ZipOutputStream(oversized).use { zip ->
            zip.putNextEntry(ZipEntry("large.json"))
            repeat(129) { zip.write(ByteArray(65536)) }
        }
        val failure = assertFailsWith<IllegalArgumentException> {
            TeamImportParser.parseBytes(oversized.toByteArray(), "large.zip")
        }
        assertTrue(failure.message.orEmpty().contains("8 MB"))

        // Invalid ZIP without manifest JSON
        val badZip = ByteArrayOutputStream()
        ZipOutputStream(badZip).use { zos ->
            zos.putNextEntry(ZipEntry("notes.txt"))
            zos.write("not json".toByteArray())
            zos.closeEntry()
        }
        assertFailsWith<IllegalArgumentException> {
            TeamImportParser.parseBytes(badZip.toByteArray(), "empty.zip")
        }
    }
}
