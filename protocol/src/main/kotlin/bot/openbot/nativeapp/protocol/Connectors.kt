package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URLEncoder

private fun encSeg(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

/** One Composio catalog card (`GET /api/connectors/catalog`). */
data class ConnectorCatalogCard(
    val slug: String,
    val label: String,
    val description: String,
    val categories: List<String>,
    val domain: String? = null,
    val logo: String? = null,
) {
    companion object {
        fun from(o: JsonObject): ConnectorCatalogCard? {
            val slug = o.str("slug") ?: return null
            val cats = o.arr("categories")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            return ConnectorCatalogCard(
                slug = slug,
                label = o.str("label") ?: o.str("name") ?: slug,
                description = o.str("blurb") ?: o.str("description").orEmpty(),
                categories = cats,
                domain = o.str("domain"),
                logo = o.str("logo"),
            )
        }
    }
}

data class ConnectorCatalogAnswer(
    val mode: String,
    val cards: List<ConnectorCatalogCard>,
) {
    companion object {
        fun from(o: JsonObject): ConnectorCatalogAnswer = ConnectorCatalogAnswer(
            mode = o.str("mode") ?: "unavailable",
            cards = o.arr("cards")?.mapNotNull { (it as? JsonObject)?.let(ConnectorCatalogCard::from) }.orEmpty(),
        )
    }
}

/** One connected account for a Composio service (`GET /api/connectors/connected`). */
data class ConnectorAccount(
    val id: String,
    val status: String,
    val alias: String? = null,
    val email: String? = null,
    val needsReconnect: Boolean = false,
) {
    val active: Boolean get() = status.equals("active", ignoreCase = true) && !needsReconnect

    companion object {
        fun from(o: JsonObject): ConnectorAccount? {
            val id = o.str("id") ?: o.str("accountId") ?: return null
            val status = o.str("status") ?: "active"
            val needs = o.bool("needsReconnect") == true || status.equals("expired", ignoreCase = true) || status.equals("failed", ignoreCase = true)
            return ConnectorAccount(
                id = id,
                status = status,
                alias = o.str("alias"),
                email = o.str("email"),
                needsReconnect = needs,
            )
        }
    }
}

data class ConnectorServiceStatus(
    val slug: String,
    val connected: Boolean,
    val accounts: List<ConnectorAccount>,
) {
    val hasActive: Boolean get() = connected || accounts.any { it.active }
    val staleAccount: ConnectorAccount? get() = accounts.firstOrNull { it.needsReconnect }

    companion object {
        fun from(slug: String, o: JsonObject): ConnectorServiceStatus {
            val accounts = o.arr("accounts")?.mapNotNull { (it as? JsonObject)?.let(ConnectorAccount::from) }.orEmpty()
            val connected = o.bool("connected") == true || accounts.any { it.status.equals("active", ignoreCase = true) }
            return ConnectorServiceStatus(slug, connected, accounts)
        }
    }
}

data class ConnectedAppsAnswer(
    val services: Map<String, ConnectorServiceStatus>,
    val composioConnect: Set<String>,
    val authoritative: Boolean,
) {
    companion object {
        fun from(o: JsonObject): ConnectedAppsAnswer {
            val map = linkedMapOf<String, ConnectorServiceStatus>()
            o.obj("services")?.forEach { (k, v) ->
                (v as? JsonObject)?.let { map[k] = ConnectorServiceStatus.from(k, it) }
            }
            val via = o.arr("composioConnect")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty().toSet()
            return ConnectedAppsAnswer(map, via, o.bool("authoritative") != false)
        }
    }
}

/** Remote vendor MCP directory app (`GET /api/connectors/directory`). */
data class RemoteMcpApp(
    val id: String,
    val label: String,
    val description: String,
    val url: String,
    val categories: List<String>,
    val domain: String? = null,
    val auth: String = "oauth",
) {
    companion object {
        fun from(o: JsonObject): RemoteMcpApp? {
            if (o.str("source") != "remote-mcp") return null
            val id = o.str("id") ?: return null
            val url = o.str("url")?.takeIf { it.isNotBlank() } ?: return null
            val cats = o.arr("categories")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            return RemoteMcpApp(
                id = id,
                label = o.str("label") ?: id,
                description = o.str("description").orEmpty(),
                url = url,
                categories = cats,
                domain = o.str("domain"),
                auth = o.str("auth") ?: "oauth",
            )
        }
    }
}

/** Hosted MCP apps matching `openbot/src/lib/hosted-mcp-apps.ts`. */
data class HostedMcpApp(val id: String, val label: String, val url: String, val description: String, val category: String = "finance", val domain: String? = null) {
    companion object {
        val ALL = listOf(
            HostedMcpApp("whop", "Whop", "https://mcp.whop.com/mcp", "Connect your Whop business, products, and payouts", domain = "whop.com"),
            HostedMcpApp("agentcard", "Agentcard", "https://mcp.agentcard.sh/mcp", "Virtual spending cards for your bots", domain = "agentcard.sh"),
            HostedMcpApp("joinbot", "JoinBot", "https://usejoinbot.com/api/mcp", "Join meetings and capture notes with JoinBot", category = "productivity", domain = "usejoinbot.com"),
        )
    }
}

/** MCP server entry (`GET /api/mcp/servers`). */
data class McpServer(
    val name: String,
    val type: String,
    val url: String?,
    val command: String?,
    val args: List<String>,
    val enabled: Boolean,
    val auth: String?,
    val error: String?,
    val bot: String?,
    val runsOn: String?,
    val raw: JsonObject,
) {
    val isRemote: Boolean get() = type == "http" || type == "sse" || !url.isNullOrBlank()
    val needsSignIn: Boolean get() = auth == "needs-sign-in"

    companion object {
        fun from(o: JsonObject): McpServer? {
            val name = o.str("name") ?: return null
            val type = o.str("type") ?: if (o.str("url") != null) "http" else "stdio"
            return McpServer(
                name = name,
                type = type,
                url = o.str("url"),
                command = o.str("command"),
                args = o.arr("args")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                enabled = o.bool("enabled") != false,
                auth = o.str("auth"),
                error = o.str("error"),
                bot = o.str("bot"),
                runsOn = o.str("runsOn"),
                raw = o,
            )
        }
    }
}

data class McpSignInState(
    val flowId: String?,
    val phase: String,
    val url: String?,
    val message: String?,
    val pasteBack: Boolean = false,
    val expiresAt: String? = null,
) {
    val terminal get() = phase in setOf("succeeded", "failed", "expired", "cancelled")
    val canPaste get() = pasteBack || hasLoopback(url)

    companion object {
        fun from(o: JsonObject): McpSignInState {
            val inner = o.obj("auth") ?: o
            return McpSignInState(
                pasteBack = inner.bool("pasteBack") == true,
                expiresAt = inner.str("expiresAt"),
                flowId = inner.str("flowId") ?: inner.str("id"),
                phase = inner.str("phase") ?: inner.str("status") ?: "pending",
                url = inner.str("authorizationUrl") ?: inner.str("url"),
                message = inner.str("message") ?: inner.str("error"),
            )
        }
    }
}

data class EmailConnectResult(val ok: Boolean, val error: String?, val needsServer: Boolean, val sending: Boolean?)

data class EmailAccount(val address: String, val host: String? = null)

data class EmailStatus(val state: String, val accounts: List<EmailAccount>, val sealedConnect: Boolean = false) {
    val connected: Boolean get() = state == "connected" || accounts.isNotEmpty()

    companion object {
        fun from(o: JsonObject): EmailStatus {
            val list = o.arr("accounts")?.mapNotNull { el ->
                when (el) {
                    is JsonPrimitive -> el.contentOrNull?.let { EmailAccount(it) }
                    is JsonObject -> el.str("address")?.let { EmailAccount(it, el.str("host") ?: el.str("imapHost")) }
                    else -> null
                }
            }.orEmpty()
            return EmailStatus(o.str("state") ?: "disconnected", list, o["sealedConnect"] == JsonPrimitive(true) && o.str("state") != "unavailable")
        }
    }
}

data class OnePasswordStatus(val connected: Boolean, val vaultCount: Int = 0, val error: String? = null)

data class LoginsOverview(val onePassword: OnePasswordStatus, val loginCount: Int) {
    companion object {
        fun from(o: JsonObject): LoginsOverview {
            val op = o.obj("onePassword")
            val vaults = op?.arr("vaults")?.size ?: 0
            return LoginsOverview(
                onePassword = OnePasswordStatus(
                    connected = op?.bool("connected") == true,
                    vaultCount = vaults,
                    error = op?.str("error"),
                ),
                loginCount = o.arr("logins")?.size ?: 0,
            )
        }
    }
}

data class XConnectorStatus(val using: String?) {
    val connected: Boolean get() = !using.isNullOrBlank()
    companion object {
        fun from(o: JsonObject) = XConnectorStatus(o.str("using"))
    }
}

enum class PluginKind { Composio, RemoteMcp, HostedMcp, NativeEmail, NativeX, NativeOnePassword, CustomMcp }

data class MarketplaceEntry(
    val id: String,
    val kind: PluginKind,
    val label: String,
    val description: String,
    val category: String,
    val connected: Boolean,
    val needsReconnect: Boolean = false,
    val accounts: List<ConnectorAccount> = emptyList(),
    val remoteUrl: String? = null,
    val mcpServerName: String? = null,
    val domain: String? = null,
    val logo: String? = null,
    val requiresOAuth: Boolean = true,
)

/** Merges catalog, connected status, remote MCP directory, hosted MCP, native connectors, and custom MCP servers. */
object Marketplace {
    val CATEGORIES = listOf("all", "connected", "communication", "productivity", "code", "finance", "marketing", "credentials", "other")

    fun normalizeCategory(raw: String?): String {
        val v = raw?.trim()?.lowercase().orEmpty()
        return when {
            v.contains("comm") || v.contains("mail") || v.contains("chat") || v.contains("messag") -> "communication"
            v.contains("prod") || v.contains("task") || v.contains("doc") || v.contains("cal") || v.contains("note") -> "productivity"
            v.contains("code") || v.contains("dev") || v.contains("git") || v.contains("eng") -> "code"
            v.contains("fin") || v.contains("pay") || v.contains("bill") || v.contains("commerce") -> "finance"
            v.contains("mark") || v.contains("social") || v.contains("crm") || v.contains("sales") -> "marketing"
            v.contains("cred") || v.contains("pass") || v.contains("sec") -> "credentials"
            else -> "other"
        }
    }

    private fun sameEndpoint(a: String?, b: String?): Boolean {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return false
        return a.trim().trimEnd('/').equals(b.trim().trimEnd('/'), ignoreCase = true)
    }

    fun build(
        catalog: List<ConnectorCatalogCard>,
        connected: ConnectedAppsAnswer?,
        remoteApps: List<RemoteMcpApp>,
        servers: List<McpServer>,
        email: EmailStatus?,
        x: XConnectorStatus?,
        logins: LoginsOverview?,
    ): List<MarketplaceEntry> {
        val entries = mutableListOf<MarketplaceEntry>()
        val seenIds = HashSet<String>()
        val workspaceServers = servers.filter { it.bot == null }
        val claimedServers = HashSet<String>()

        // 1. Native connectors (matching ConnectorsSheet.tsx own[])
        entries += MarketplaceEntry(
            id = "1password", kind = PluginKind.NativeOnePassword, label = "1Password",
            description = "Use logins from your 1Password vaults", category = "credentials",
            connected = logins?.onePassword?.connected == true,
            domain = "1password.com",
        )
        entries += MarketplaceEntry(
            id = "email", kind = PluginKind.NativeEmail, label = "Email",
            description = "Connect Gmail or IMAP/SMTP email accounts", category = "communication",
            connected = email?.connected == true,
            domain = "mail.google.com",
        )
        entries += MarketplaceEntry(
            id = "x", kind = PluginKind.NativeX, label = "X",
            description = "Read and post on X", category = "marketing",
            connected = x?.connected == true,
            domain = "x.com",
        )
        seenIds += listOf("1password", "email", "x")

        // 2. Hosted MCP apps (Whop, Agentcard, JoinBot)
        for (app in HostedMcpApp.ALL) {
            val match = workspaceServers.firstOrNull { sameEndpoint(it.url, app.url) || it.name == app.id || it.name.startsWith("${app.id}-") }
            if (match != null) claimedServers += match.name
            entries += MarketplaceEntry(
                id = app.id, kind = PluginKind.HostedMcp, label = app.label, description = app.description,
                category = app.category, connected = match?.enabled == true && !match.needsSignIn,
                needsReconnect = match?.enabled == true && match.needsSignIn,
                remoteUrl = app.url, mcpServerName = match?.name,
                domain = app.domain,
            )
            seenIds += app.id
        }

        // 3. Composio catalog apps
        for (card in catalog) {
            if (!seenIds.add(card.slug)) continue
            val st = connected?.services?.get(card.slug)
            val viaConnected = connected?.composioConnect?.contains(card.slug) == true
            val isConn = st?.hasActive == true || viaConnected
            val needsRec = st != null && st.staleAccount != null && !st.hasActive
            entries += MarketplaceEntry(
                id = card.slug, kind = PluginKind.Composio, label = card.label, description = card.description,
                category = normalizeCategory(card.categories.firstOrNull()),
                connected = isConn, needsReconnect = needsRec,
                accounts = st?.accounts.orEmpty(),
                domain = card.domain,
                logo = card.logo,
            )
        }

        // 4. Remote vendor MCP apps
        for (app in remoteApps) {
            val match = workspaceServers.firstOrNull { sameEndpoint(it.url, app.url) }
            if (match != null) claimedServers += match.name
            // A Composio slug can also be a vendor MCP endpoint (for example Vercel).
            val id = if (app.id in seenIds) "remote:${app.id}" else app.id
            if (!seenIds.add(id)) continue
            entries += MarketplaceEntry(
                id = id, kind = PluginKind.RemoteMcp, label = if (id == app.id) app.label else "${app.label} · MCP",
                description = app.description, requiresOAuth = app.auth != "none",
                category = normalizeCategory(app.categories.firstOrNull()),
                connected = match?.enabled == true && !match.needsSignIn,
                needsReconnect = match?.enabled == true && match.needsSignIn,
                remoteUrl = app.url, mcpServerName = match?.name,
                domain = app.domain,
            )
        }

        // 5. Custom MCP servers not already represented by hosted/remote apps
        for (srv in workspaceServers) {
            if (srv.name in claimedServers) continue
            entries += MarketplaceEntry(
                id = "mcp:${srv.name}", kind = PluginKind.CustomMcp, label = srv.name,
                description = srv.url ?: srv.command ?: "Custom MCP server",
                category = "code", connected = srv.enabled && !srv.needsSignIn,
                needsReconnect = srv.enabled && srv.needsSignIn,
                remoteUrl = srv.url, mcpServerName = srv.name,
            )
        }

        return entries.sortedWith(compareByDescending<MarketplaceEntry> { it.connected }.thenByDescending { it.needsReconnect }.thenBy { it.label.lowercase() })
    }

    fun filter(entries: List<MarketplaceEntry>, query: String, category: String): List<MarketplaceEntry> {
        val needle = query.trim().lowercase()
        return entries.filter { entry ->
            val catOk = when (category) {
                "all" -> true
                "connected" -> entry.connected || entry.needsReconnect
                else -> entry.category == category
            }
            val queryOk = needle.isEmpty() ||
                entry.label.lowercase().contains(needle) ||
                entry.description.lowercase().contains(needle) ||
                entry.id.lowercase().contains(needle)
            catOk && queryOk
        }
    }
}

// --- WorkspaceClient extensions for Connectors & MCP Servers ---

suspend fun WorkspaceClient.connectorCatalog(): ConnectorCatalogAnswer =
    ConnectorCatalogAnswer.from(request("GET", "/api/connectors/catalog") as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.connectedApps(): ConnectedAppsAnswer =
    ConnectedAppsAnswer.from(request("GET", "/api/connectors/connected") as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.connectorDirectory(): List<RemoteMcpApp> =
    (request("GET", "/api/connectors/directory") as? JsonObject)
        ?.arr("apps")?.mapNotNull { (it as? JsonObject)?.let(RemoteMcpApp::from) }.orEmpty()

suspend fun WorkspaceClient.authorizeConnector(slug: String, alias: String? = null): String? {
    val body = buildJsonObject {
        if (!alias.isNullOrBlank()) put("alias", alias.trim())
    }
    return (request("POST", "/api/connectors/${encSeg(slug)}/authorize", body) as? JsonObject)?.str("url")
}

suspend fun WorkspaceClient.disconnectConnectorAccount(slug: String, accountId: String) {
    request("DELETE", "/api/connectors/${encSeg(slug)}/accounts/${encSeg(accountId)}")
}

suspend fun WorkspaceClient.mcpServers(): List<McpServer> =
    (request("GET", "/api/mcp/servers") as? JsonObject)
        ?.arr("servers")?.mapNotNull { (it as? JsonObject)?.let(McpServer::from) }.orEmpty()

suspend fun WorkspaceClient.addMcpServer(
    name: String,
    type: String,
    url: String? = null,
    command: String? = null,
    args: List<String> = emptyList(),
    headers: Map<String, String> = emptyMap(),
    env: Map<String, String> = emptyMap(),
    enabled: Boolean = true,
): List<McpServer> {
    val body = buildJsonObject {
        put("name", name.trim().lowercase())
        put("type", type)
        put("enabled", enabled)
        if (!url.isNullOrBlank()) put("url", url.trim())
        if (!command.isNullOrBlank()) put("command", command.trim())
        if (args.isNotEmpty()) put("args", buildJsonArray { args.forEach { add(JsonPrimitive(it)) } })
        if (headers.isNotEmpty()) put("headers", buildJsonObject { headers.forEach { (k, v) -> put(k, v) } })
        if (env.isNotEmpty()) put("env", buildJsonObject { env.forEach { (k, v) -> put(k, v) } })
    }
    return (request("POST", "/api/mcp/servers", body) as? JsonObject)
        ?.arr("servers")?.mapNotNull { (it as? JsonObject)?.let(McpServer::from) }.orEmpty()
}

suspend fun WorkspaceClient.updateMcpServer(name: String, patch: JsonObject): List<McpServer> =
    (request("PATCH", "/api/mcp/servers/${encSeg(name)}", patch) as? JsonObject)
        ?.arr("servers")?.mapNotNull { (it as? JsonObject)?.let(McpServer::from) }.orEmpty()

suspend fun WorkspaceClient.setMcpServerEnabled(name: String, enabled: Boolean): List<McpServer> =
    updateMcpServer(name, buildJsonObject { put("enabled", enabled) })

suspend fun WorkspaceClient.deleteMcpServer(name: String): List<McpServer> =
    (request("DELETE", "/api/mcp/servers/${encSeg(name)}") as? JsonObject)
        ?.arr("servers")?.mapNotNull { (it as? JsonObject)?.let(McpServer::from) }.orEmpty()

suspend fun WorkspaceClient.testMcpServer(name: String): JsonObject =
    request("POST", "/api/mcp/servers/${encSeg(name)}/test", JsonObject(emptyMap())) as? JsonObject ?: JsonObject(emptyMap())

suspend fun WorkspaceClient.startMcpSignIn(name: String): McpSignInState =
    McpSignInState.from(request("POST", "/api/mcp/servers/${encSeg(name)}/sign-in", JsonObject(emptyMap())) as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.mcpSignInStatus(name: String, flowId: String): McpSignInState =
    McpSignInState.from(request("GET", "/api/mcp/servers/${encSeg(name)}/sign-in/${encSeg(flowId)}") as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.completeMcpSignIn(name: String, flow: McpSignInState, callbackUrl: String): McpSignInState {
    val id = requireNotNull(flow.flowId)
    val validated = validateCallback(flow.url, callbackUrl, requireState = true) as? CallbackValidation.Valid
    require(!flow.terminal && validated != null)
    val result = request("POST", "/api/mcp/servers/${encSeg(name)}/sign-in/${encSeg(id)}",
        buildJsonObject { put("callbackUrl", validated.callbackUrl) }, timeoutMs = 60_000)
    return McpSignInState.from(result as JsonObject)
}

suspend fun WorkspaceClient.cancelMcpSignIn(name: String, flowId: String) {
    request("DELETE", "/api/mcp/servers/${encSeg(name)}/sign-in/${encSeg(flowId)}")
}

suspend fun WorkspaceClient.signOutMcpServer(name: String): List<McpServer> =
    (request("POST", "/api/mcp/servers/${encSeg(name)}/sign-out", JsonObject(emptyMap())) as? JsonObject)
        ?.arr("servers")?.mapNotNull { (it as? JsonObject)?.let(McpServer::from) }.orEmpty()

suspend fun WorkspaceClient.emailStatus(): EmailStatus =
    EmailStatus.from(request("GET", "/api/email") as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.disconnectEmailAccount(address: String): EmailStatus =
    EmailStatus.from(request("DELETE", "/api/email/accounts/${encSeg(address)}") as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.xStatus(): XConnectorStatus =
    XConnectorStatus.from(request("GET", "/api/x/status") as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.loginsOverview(): LoginsOverview =
    LoginsOverview.from(request("GET", "/api/logins") as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.refreshOnePassword(): OnePasswordStatus {
    val op = (request("POST", "/api/logins/1password/refresh", JsonObject(emptyMap())) as? JsonObject)?.obj("onePassword")
    return OnePasswordStatus(op?.bool("connected") == true, op?.arr("vaults")?.size ?: 0, op?.str("error"))
}

suspend fun WorkspaceClient.disconnectOnePassword(): OnePasswordStatus {
    val op = (request("DELETE", "/api/logins/1password") as? JsonObject)?.obj("onePassword")
    return OnePasswordStatus(op?.bool("connected") == true, op?.arr("vaults")?.size ?: 0, op?.str("error"))
}

/** Per-bot connected app grants (`PATCH /api/bots/:id` with `connectorTools`; `null` resets to all connected apps). */
suspend fun WorkspaceClient.setBotConnectorTools(botId: String, grants: JsonObject?): Bot? =
    patchBot(botId, buildJsonObject { put("connectorTools", grants ?: JsonNull) })

/** Reads the bot's current per-app grants (`null` means unrestricted / all connected apps). */
fun Bot.connectorGrants(): Map<String, Boolean>? {
    val obj = raw.obj("connectorTools") ?: return null
    val result = linkedMapOf<String, Boolean>()
    obj.forEach { (slug, value) ->
        val tools = (value as? JsonObject)?.get("tools")
        val enabled = when (tools) {
            is JsonPrimitive -> tools.contentOrNull == "*"
            is JsonArray -> tools.isNotEmpty()
            else -> false
        }
        result[slug] = enabled
    }
    return result
}


const val COMPOSIO_CONNECT_MCP_URL = "https://connect.composio.dev/mcp"
const val COMPOSIO_CONNECT_DEFAULT_NAME = "composio-connect"

/** Status of the host's Composio Connect MCP server (`GET /api/connectors/composio-connect`). */
data class ComposioConnectStatus(
    val added: Boolean,
    val name: String?,
    val signedIn: Boolean,
    val enabled: Boolean,
) {
    companion object {
        fun from(o: JsonObject) = ComposioConnectStatus(
            added = o.bool("added") == true,
            name = o.str("name"),
            signedIn = o.bool("signedIn") == true,
            enabled = o.bool("enabled") == true,
        )
    }
}

/** Result of `GET` or `POST /api/connectors/composio-connect/apps/:slug`. */
data class ComposioConnectAppResult(
    val status: String,
    val url: String? = null,
    val message: String? = null,
) {
    companion object {
        fun from(o: JsonObject) = ComposioConnectAppResult(
            status = o.str("status") ?: "failed",
            url = o.str("url"),
            message = o.str("message") ?: o.str("error"),
        )
    }
}

/** Outcome of initiating a Composio app connection from mobile, supporting both direct/managed authorize and Composio Connect. */
sealed interface ConnectorConnectOutcome {
    data class OpenAuthUrl(val url: String, val viaComposioConnect: Boolean = false, val mcpServerName: String? = null) : ConnectorConnectOutcome
    data class NeedsComposioSignIn(val serverName: String, val flow: McpSignInState) : ConnectorConnectOutcome
    data class Waiting(val serverName: String, val message: String) : ConnectorConnectOutcome
    data object AlreadyConnected : ConnectorConnectOutcome
    data class HostOnly(val reason: String) : ConnectorConnectOutcome
}

fun isNoAppsServiceError(error: Throwable): Boolean {
    if (error !is HttpError || error.status != 409) return false
    val msg = (error.answer as? JsonObject)?.str("error").orEmpty()
    return msg.contains("from the OpenBot app on this computer", ignoreCase = true) ||
        msg.contains("signs in to your own Composio", ignoreCase = true)
}

suspend fun WorkspaceClient.composioConnectStatus(): ComposioConnectStatus =
    ComposioConnectStatus.from(request("GET", "/api/connectors/composio-connect") as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.composioConnectAppStatus(slug: String): ComposioConnectAppResult =
    ComposioConnectAppResult.from(request("GET", "/api/connectors/composio-connect/apps/${encSeg(slug)}", timeoutMs = 35_000) as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.composioConnectAppStart(slug: String): ComposioConnectAppResult =
    ComposioConnectAppResult.from(request("POST", "/api/connectors/composio-connect/apps/${encSeg(slug)}", JsonObject(emptyMap()), timeoutMs = 35_000) as? JsonObject ?: JsonObject(emptyMap()))

/**
 * Unified phone-initiated Composio connection flow matching OpenBot v0.2.44:
 * 1. If the workspace has a Composio project key or managed Cloud broker, uses `POST /api/connectors/:slug/authorize`.
 * 2. Otherwise (or on HTTP 409 `NO_APPS_SERVICE`), uses the Composio Connect MCP bridge (`/api/connectors/composio-connect`
 *    -> `/api/mcp/servers` -> `/api/mcp/servers/:name/sign-in` -> `/api/connectors/composio-connect/apps/:slug`).
 */
suspend fun WorkspaceClient.connectComposioApp(
    slug: String,
    alias: String? = null,
    catalogMode: String? = null,
): ConnectorConnectOutcome {
    val tryDirect = catalogMode == null || catalogMode == "composio" || catalogMode == "managed" || catalogMode == "project"
    if (tryDirect) {
        try {
            val url = authorizeConnector(slug, alias)
            if (!url.isNullOrBlank()) return ConnectorConnectOutcome.OpenAuthUrl(url, viaComposioConnect = false)
        } catch (e: HttpError) {
            if (!isNoAppsServiceError(e)) throw e
        }
    }
    // Fall through to Composio Connect flow (matching ConnectAppsWindow.tsx)
    val cc = try {
        composioConnectStatus()
    } catch (e: HttpError) {
        if (e.status == 404 || e.status == 403) {
            return ConnectorConnectOutcome.HostOnly("Connect this app from the OpenBot app on this computer, under Apps.")
        }
        throw e
    }
    val serverName = if (cc.added && !cc.name.isNullOrBlank()) {
        cc.name
    } else {
        addMcpServer(name = COMPOSIO_CONNECT_DEFAULT_NAME, type = "http", url = COMPOSIO_CONNECT_MCP_URL, enabled = false)
        COMPOSIO_CONNECT_DEFAULT_NAME
    }
    if (!cc.signedIn) {
        val signIn = startMcpSignIn(serverName)
        if (signIn.phase != "succeeded") return ConnectorConnectOutcome.NeedsComposioSignIn(serverName, signIn)
    }
    return continueComposioApp(slug, serverName, cc.enabled)
}

suspend fun WorkspaceClient.continueComposioApp(slug: String, serverName: String, enabled: Boolean = false): ConnectorConnectOutcome {
    val appRes = composioConnectAppStart(slug)
    return when (appRes.status) {
        "connected" -> {
            if (!enabled) setMcpServerEnabled(serverName, true)
            ConnectorConnectOutcome.AlreadyConnected
        }
        "started" -> {
            val link = appRes.url
            if (!link.isNullOrBlank()) ConnectorConnectOutcome.OpenAuthUrl(link, viaComposioConnect = true, mcpServerName = serverName)
            else ConnectorConnectOutcome.HostOnly(appRes.message ?: "Composio did not return a sign-in link.")
        }
        "waiting" -> ConnectorConnectOutcome.Waiting(serverName, appRes.message ?: "Finish signing in to $slug in your browser, then tap Refresh.")
        else -> ConnectorConnectOutcome.HostOnly(appRes.message ?: "Could not connect $slug via Composio Connect.")
    }
}

/**
 * Fetches a 96x96 PNG app or site icon proxied & cached by the OpenBot server (`GET /api/site-icon?app=...` or `?domain=...`).
 * Works transparently over direct HTTP and the OpenBot Relay. Returns null on 404 or non-200.
 */
suspend fun WorkspaceClient.siteIconBytes(appSlug: String? = null, domain: String? = null): ByteArray? = withContext(Dispatchers.IO) {
    val query = when {
        !appSlug.isNullOrBlank() -> "app=${encSeg(appSlug.trim().lowercase())}"
        !domain.isNullOrBlank() -> "domain=${encSeg(domain.trim().lowercase())}"
        else -> return@withContext null
    }
    transport.call("GET", "/api/site-icon?$query", emptyMap(), timeoutMs = 10_000).use { reply ->
        if (!reply.ok) return@withContext null
        val bytes = reply.body.readBytes()
        if (bytes.isEmpty()) null else bytes
    }
}
