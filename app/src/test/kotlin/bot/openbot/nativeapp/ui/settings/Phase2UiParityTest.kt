package bot.openbot.nativeapp.ui.settings

import bot.openbot.nativeapp.protocol.ConnectorAccount
import bot.openbot.nativeapp.protocol.MarketplaceEntry
import bot.openbot.nativeapp.protocol.PluginKind
import bot.openbot.nativeapp.protocol.obj
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.profile.buildConnectorGrantsPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase2UiParityTest {

    @Test
    fun mcpServerDraftValidationAndSerialization() {
        assertNotNull(McpServerDraft(name = "1invalid", type = "stdio", command = "run").validate())
        assertNotNull(McpServerDraft(name = "a".repeat(33), type = "stdio", command = "run").validate())
        assertNull(McpServerDraft(name = "a".repeat(32), type = "stdio", command = "run").validate())
        assertNotNull(McpServerDraft(name = "", type = "http", url = "https://a.com").validate())
        assertNotNull(McpServerDraft(name = "bad name!", type = "http", url = "https://a.com").validate())
        assertNotNull(McpServerDraft(name = "linear", type = "http", url = "ftp://a.com").validate())
        assertNull(McpServerDraft(name = "linear", type = "http", url = "https://mcp.linear.app/mcp").validate())

        assertNotNull(McpServerDraft(name = "local", type = "stdio", command = "").validate())
        val stdio = McpServerDraft(
            name = "local_db",
            type = "stdio",
            command = "npx",
            argsText = "-y @modelcontextprotocol/server-sqlite ./db.sqlite",
            envText = "NODE_ENV=production\nDEBUG=1",
        )
        assertNull(stdio.validate())
        assertEquals(listOf("-y", "@modelcontextprotocol/server-sqlite", "./db.sqlite"), stdio.parsedArgs())
        assertEquals(mapOf("NODE_ENV" to "production", "DEBUG" to "1"), stdio.parsedEnv())

        val http = McpServerDraft(
            name = "custom",
            type = "http",
            url = "https://example.com/mcp",
            headersText = "Authorization: Bearer secret\nX-Org: acme",
        )
        assertEquals(mapOf("Authorization" to "Bearer secret", "X-Org" to "acme"), http.parsedHeaders())
        val patch = http.toPatchJson()
        assertEquals("http", patch.str("type"))
        assertEquals("https://example.com/mcp", patch.str("url"))
        assertEquals("acme", patch.obj("headers")?.str("X-Org"))
    }

    @Test
    fun perBotConnectorGrantsPayloadBuilder() {
        val all = listOf("gmail", "slack", "notion")
        // All enabled -> null (unrestricted)
        assertNull(buildConnectorGrantsPayload(all, setOf("gmail", "slack", "notion")))

        // Subset enabled -> explicit map with tools: "*"
        val subset = buildConnectorGrantsPayload(all, setOf("gmail", "notion"))!!
        assertEquals("*", subset.obj("gmail")?.str("tools"))
        assertEquals("*", subset.obj("notion")?.str("tools"))
        assertNull(subset["slack"])

        // None enabled -> empty JsonObject (blocks all apps)
        val none = buildConnectorGrantsPayload(all, emptySet())!!
        assertTrue(none.isEmpty())
    }

    @Test
    fun pluginStatusAndCategoryLabels() {
        assertEquals("Your plugins", categoryLabel("connected"))
        assertEquals("All", categoryLabel("all"))

        val multi = MarketplaceEntry(
            id = "gmail", kind = PluginKind.Composio, label = "Gmail", description = "",
            category = "communication", connected = true,
            accounts = listOf(ConnectorAccount("1", "active"), ConnectorAccount("2", "active")),
        )
        assertEquals("2 accounts", pluginStatusLabel(multi))

        val stale = multi.copy(connected = false, needsReconnect = true)
        assertEquals("Reconnect", pluginStatusLabel(stale))
    }
}
