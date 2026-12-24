package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.protocol.CallbackProblem
import bot.openbot.nativeapp.protocol.CallbackValidation
import bot.openbot.nativeapp.protocol.isLoopbackUrl
import bot.openbot.nativeapp.protocol.validateCallback
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// packages/contracts/src/plugin-catalog.ts and apps/mobile/.../marketplace/model/plugin-connect.ts
internal class CatalogPlugin(val info: JsonObject, val apps: List<PluginApp>) {
    val slug = info.string("slug")
    fun installed(servers: List<McpRow>) = apps.all { app -> servers.any { app in it.apps } }
}

private fun String.listingUrl(base: String): Boolean {
    val target = toHttpUrlOrNull() ?: return false
    val host = base.toHttpUrlOrNull()?.host ?: return false
    return target.isHttps && target.username.isEmpty() && target.password.isEmpty() &&
        (target.host == host || target.host.endsWith(".$host"))
}

internal class PluginApp(val info: JsonObject) {
    val server = info.record("server")
    val http = server.string("transport") == "http"
    private val auth = server["auth"]?.takeUnless { it == JsonNull }?.rows().orEmpty()
    val method = auth.firstOrNull()?.string("kind")
    val fields = auth.firstOrNull { it.string("kind") == "key" }?.rows("fields").orEmpty()
    private val url = if (http) server.string("url") else ""

    init {
        info.checked().checked(key = "name")
        server.checked(key = "name")
        require(server.string("name").length <= 80 && server.string("name").lowercase() !in reservedNames)
        if (server["env"] != null) {
            require(!http)
            server.record("env").forEach { (_,v) -> require(v is JsonPrimitive && v.isString) }
        }
        if (http) {
            val address = url.toHttpUrlOrNull() ?: malformed()
            if (!address.isHttps && address.host !in listOf("localhost","127.0.0.1","::1")) malformed()
            if (address.username.isNotEmpty() || address.password.isNotEmpty()) malformed()
        } else {
            if (server.string("transport") != "stdio" || server.string("command").isBlank()) malformed()
            server.getValue("args").jsonArray.forEach { if (!it.jsonPrimitive.isString) malformed() }
        }
        auth.forEach {
            if (it.string("kind") !in listOf("local","key","link")) malformed()
            if (it.string("kind") == "key" && it.rows("fields").isEmpty()) malformed()
        }
        fields.forEach { it.checked().checked(key = "label") }
        if (method == "link") config(link = true)
    }

    fun matches(config: JsonObject): Boolean {
        if (server.text("name") != config.text("name") || server.text("transport") != config.text("transport")) return false
        if (!http) return server["command"] == config["command"] && server["args"] == config["args"]
        val address = config.string("url")
        return address == url || (fields.any { it["url"] == JsonPrimitive(true) } && address.listingUrl(url)) ||
            (server["earlierUrls"] as? JsonArray)?.any { address.listingUrl((it as? JsonPrimitive)?.content.orEmpty()) } == true
    }

    fun config(values: Map<String,String> = emptyMap(), link: Boolean = false): JsonObject {
        require(method != "local" && (!link || method == "link") && (method != "link" || link || fields.isNotEmpty()))
        var address = url
        val pairs = (server["env"] as? JsonObject)?.mapValues { it.value.jsonPrimitive.content }?.toMutableMap() ?: mutableMapOf()
        if (!link) fields.forEach { field ->
            val value = values[field.string("id")].orEmpty().trim()
            if (value.isEmpty() && field["optional"] == JsonPrimitive(true)) return@forEach
            require(value.isNotEmpty())
            if (field["url"] == JsonPrimitive(true)) {
                require(http && value.listingUrl(url))
                address = value
            } else {
                pairs[field.string(if (http) "header" else "env")] = field.text("prefix").orEmpty() + value
            }
        }
        return mcpConfig(server.string("name"), http, address, server.text("command").orEmpty(),
            (server["args"] as? JsonArray)?.map { it.jsonPrimitive.content }.orEmpty(), pairs)
    }
}

internal fun pluginCatalog(response: JsonElement, hostLoadsCatalog: Boolean): List<CatalogPlugin> {
    val data = response.obj()
    if (data.count("schemaVersion") != 1L) malformed()
    data.string("catalogSha256")
    data.string("updatedAt")
    val rows = data["plugins"] as? JsonArray ?: malformed()
    return rows.mapNotNull { item ->
        try {
            val row = item.obj()
            if (!row.string("slug").matches(Regex("[a-z0-9][a-z0-9-]{0,62}"))) return@mapNotNull null
            listOf("name","tagline","description","creatorName","version","category").forEach { row.checked(key = it) }
            val apps = row.rows("apps").map(::PluginApp)
            if (apps.isEmpty() || !hostLoadsCatalog && apps.any { !it.http }) null else CatalogPlugin(row, apps)
        } catch (_: RpcFailure.Malformed) { null }
        catch (_: IllegalArgumentException) { null }
        catch (_: NoSuchElementException) { null }
    }.distinctBy { it.slug }
}

private val reservedNames = setOf("openbot","openbot_browser","computer_use")

// mcp-v1.ts requires the complete config, even for fields unused by this transport.
internal fun mcpConfig(name: String, http: Boolean, url: String, command: String, args: List<String>, pairs: Map<String,String>): JsonObject {
    require(name.isNotBlank() && name.length <= 80 && name.lowercase() !in reservedNames)
    if (http) require(url.length <= 2048 && url.toHttpUrlOrNull() != null)
    else require(command.isNotBlank() && command.length <= 4096 && args.size <= 64 && args.all { it.length <= 4096 })
    require(pairs.size <= (if (http) 32 else 64))
    val entries = buildJsonArray {
        pairs.forEach { (key,value) ->
            require(key.length in 1..255 && value.length <= 8192 && '\n' !in value && '\r' !in value)
            require(key.matches(if (http) Regex("[!#$%&'*+.^_`|~0-9A-Za-z-]+") else Regex("[A-Za-z_][A-Za-z0-9_]*")))
            addJsonObject { put("key",key); put("value",value) }
        }
    }
    return buildJsonObject {
        put("id",""); put("name",name); put("transport",if (http) "http" else "stdio"); put("enabled",true)
        put("url",if (http) url else "")
        put("command",if (http) "" else command)
        put("args",JsonArray(if (http) emptyList() else args.map(::JsonPrimitive)))
        put("headers",if (http) entries else JsonArray(emptyList()))
        put("env",if (http) JsonArray(emptyList()) else entries)
        putJsonArray("envPassthrough") {}
        put("workingDirectory","")
    }
}

private suspend fun IntegrationSession.mcp(action: String, body: JsonElement = JsonNull): JsonElement {
    if ("mcp-servers-v1" in absent) throw RpcFailure.Unsupported("mcp-servers-v1")
    return call(Route(if (action.isEmpty()) "GET" else "POST", "/v1/mcp-servers$action"), body,
        write = action in listOf("/save","/toggle","/delete"))
}

private fun JsonElement.servers() = rows().onEach {
    it.checked().checked(key = "name")
    it.flag("enabled")
    if (it.string("transport") !in listOf("http", "stdio")) malformed()
    it.string("url")
}

// Never keep a returned server's URL, arguments, environment or headers in screen state.
internal class McpRow(config: JsonObject, plugins: List<CatalogPlugin>) {
    val id = config.string("id")
    val name = config.string("name")
    val transport = config.string("transport")
    val enabled = config.flag("enabled")
    val apps = plugins.flatMap { it.apps }.filter { it.matches(config) }
}

internal suspend fun IntegrationSession.mcpConfigs() = mcp("").servers()

internal suspend fun IntegrationSession.mcpServers(plugins: List<CatalogPlugin> = emptyList()) =
    mcpConfigs().map { McpRow(it,plugins) }

internal suspend fun IntegrationSession.mcpServerConfig(id: String): JsonObject? =
    mcpConfigs().singleOrNull { it.text("id") == id }

internal suspend fun IntegrationSession.testInstalledMcp(id: String) =
    testMcp(mcpServerConfig(id) ?: malformed())

/** Per active Team peer. Store only IDs, successful counts and monotonic time.
 * A cancelled read never owns a shared job, so a waiting screen can retry. */
internal class McpChecks(private val now: () -> Long = System::nanoTime) {
    private data class Result(val at: Long, val tools: Long)
    private val recent = linkedMapOf<String, Result>()
    private val locks = Array(8) { Mutex() }
    private var revision = 0L

    @Synchronized fun clear() {
        revision++
        recent.clear()
    }

    suspend fun verify(id: String, probe: suspend () -> Long): Long =
        locks[id.hashCode() and 7].withLock {
            val start = synchronized(this) {
                recent[id]?.let { if (now() - it.at < 30_000_000_000L) return@withLock it.tools }
                revision
            }
            val count = probe()
            synchronized(this) {
                if (start != revision) throw RpcFailure.Http(409)
                if (recent.size >= 32) recent.remove(recent.keys.first())
                recent[id] = Result(now(), count)
            }
            count
        }
}

internal suspend fun IntegrationSession.verifyHttpMcp(id: String) = mcpChecks.verify(id) {
    val config = mcpServerConfig(id) ?: throw RpcFailure.Http(404)
    // A configuration may have changed since the list loaded. Never auto-test a local command.
    if (!config.flag("enabled") || config.string("transport") != "http") throw RpcFailure.Http(409)
    testMcp(config)
}

internal sealed interface McpServerHealth {
    data object Unknown : McpServerHealth
    data object Checking : McpServerHealth
    data class Connected(val toolCount: Long) : McpServerHealth
    data class NeedsSignIn(val reason: String) : McpServerHealth
    data class Error(val reason: String) : McpServerHealth
}

internal enum class McpFailureKind {
    NeedsSignIn,
    Forbidden,
    Unreachable,
    Connection,
}

private val MCP_AUTH_ERROR_PATTERN = Regex(
    """\b(401|unauthorized|unauthenticated|invalid_grant|invalid_token|expired|re-?auth|oauth|sign[ -]?in|not signed in|authentication|token)\b""",
    RegexOption.IGNORE_CASE,
)

private val MCP_FORBIDDEN_PATTERN = Regex(
    """\b(403|forbidden|access denied|insufficient_scope)\b""",
    RegexOption.IGNORE_CASE,
)

private val MCP_UNREACHABLE_PATTERN = Regex(
    """\b(timeout|timed out|etimedout|econnrefused|econnreset|enotfound|unreachable|network|dns|502|503|504)\b""",
    RegexOption.IGNORE_CASE,
)

internal fun classifyMcpFailureKind(rawReason: String?): McpFailureKind {
    val text = rawReason?.trim().orEmpty()
    if (text.isEmpty()) return McpFailureKind.Connection
    return when {
        MCP_AUTH_ERROR_PATTERN.containsMatchIn(text) -> McpFailureKind.NeedsSignIn
        MCP_FORBIDDEN_PATTERN.containsMatchIn(text) -> McpFailureKind.Forbidden
        MCP_UNREACHABLE_PATTERN.containsMatchIn(text) -> McpFailureKind.Unreachable
        else -> McpFailureKind.Connection
    }
}

internal fun mcpFailureHealth(kind: McpFailureKind): McpServerHealth = when (kind) {
    McpFailureKind.NeedsSignIn -> McpServerHealth.NeedsSignIn("Sign-in required or expired. Reconnect to refresh access.")
    McpFailureKind.Forbidden -> McpServerHealth.NeedsSignIn("Access denied by the server. Check permissions or reconnect.")
    McpFailureKind.Unreachable -> McpServerHealth.Error("Server unreachable or timed out. Check the server and network.")
    McpFailureKind.Connection -> McpServerHealth.Error("Connection test failed. Check sign-in and server availability.")
}

internal fun classifyMcpTestFailure(rawReason: String?): McpServerHealth =
    mcpFailureHealth(classifyMcpFailureKind(rawReason))

internal class McpStatus(private val access: JsonObject?, val signedIn: Set<String>) {
    fun signInLabel(id: String) = if (id in signedIn) "Connected" else "Sign in"
    fun canManage(id: String) = access == null || access.text(id) == "manage"
}

internal suspend fun IntegrationSession.mcpStatus(): McpStatus {
    val access = if ("mcp-access-v1" in absent) null else
        call(Route("POST","/v1/mcp-access"),emptyBody).obj().record("mine")
    val signedIn = if ("mcp-sign-in-v1" in absent) emptySet() else
        call(Route("POST","/v1/admin/mcp-servers/sign-ins"),emptyBody).rows()
            .filter { it.flag("signedIn") }.map { it.string("mcpServerId") }.toSet()
    return McpStatus(access,signedIn)
}

private suspend fun IntegrationSession.signInAppRequest(id: String, action: String,
    fields: JsonObjectBuilder.() -> Unit = {}): JsonObject {
    if ("mcp-sign-in-app-v1" in absent) throw RpcFailure.Unsupported("mcp-sign-in-app-v1")
    return call(Route("POST", "/v1/admin/mcp-servers/sign-in-app$action"), buildJsonObject {
        put("mcpServerId", id)
        fields()
    }, write = action.isNotEmpty()).obj()
}

internal suspend fun IntegrationSession.signInApp(id: String) = signInAppRequest(id, "")
internal suspend fun IntegrationSession.removeSignInApp(id: String) = signInAppRequest(id, "/remove")
internal suspend fun IntegrationSession.saveSignInApp(id: String, client: String, secret: String, scope: String) =
    signInAppRequest(id, "/save") {
        require(client.isNotBlank() && client.length <= 1024 && secret.length <= 4096 && scope.length <= 2048)
        put("clientId", client.trim())
        put("clientSecret", secret.trim().ifEmpty { null })
        put("scope", scope.trim())
    }

internal suspend fun IntegrationSession.signOutMcp(id: String) {
    if ("mcp-sign-in-v1" in absent) throw RpcFailure.Unsupported("mcp-sign-in-v1")
    call(Route("POST","/v1/admin/mcp-servers/sign-out"),buildJsonObject { put("mcpServerId",id) },write = true).rows()
}

internal suspend fun IntegrationSession.testMcp(config: JsonObject): Long {
    val result = mcp("/test", buildJsonObject { put("config", config) }).obj()
    val err = result.text("error")?.takeIf { it.isNotBlank() }
    if (result["error"] != JsonNull && result["error"] != null || err != null) {
        throw McpTestFailure(classifyMcpFailureKind(err))
    }
    return result.count("toolCount")
}

// Keep raw host error text out of Exception.message / toString() so secrets never leak to logs.
internal class McpTestFailure(val kind: McpFailureKind = McpFailureKind.Connection) : Exception() {
    val health: McpServerHealth get() = mcpFailureHealth(kind)
    val safeReason: String
        get() = when (val h = health) {
            is McpServerHealth.NeedsSignIn -> h.reason
            is McpServerHealth.Error -> h.reason
            else -> "Connection test failed. Check sign-in and server availability."
        }
}

internal suspend fun IntegrationSession.installMcp(config: JsonObject, signedIn: Boolean = false) {
    if (!signedIn) testMcp(config)
    saveMcp(config)
}

internal suspend fun IntegrationSession.saveForSignIn(config: JsonObject) {
    require(config.text("transport") == "http" && config.text("id") == "" && config.rows("headers").isEmpty())
    saveMcp(JsonObject(config + ("enabled" to JsonPrimitive(false))))
}

private suspend fun IntegrationSession.saveMcp(config: JsonObject) {
    val saved = mcp("/save", buildJsonObject { put("config", config) }).servers()
    if (saved.none { it["name"] == config["name"] && it["transport"] == config["transport"] && it["url"] == config["url"] }) malformed()
}

internal suspend fun IntegrationSession.changeMcp(id: String, enabled: Boolean?) {
    require(id.length in 1..128)
    val rows = mcp(if (enabled == null) "/delete" else "/toggle", buildJsonObject {
        put("mcpServerId", id)
        enabled?.let { put("enabled",it) }
    }).servers()
    if (rows.find { it.text("id") == id }?.flag("enabled") != enabled) malformed()
}

internal enum class RelayReturnStrategy { HostedReturn, DeepLink, Loopback }

internal fun IntegrationSession.preferredMcpRelayStrategy(): RelayReturnStrategy = when {
    "sign-in-relay-return-v1" in offered && "sign-in-relay-return-v1" !in absent -> RelayReturnStrategy.HostedReturn
    "sign-in-relay-deep-link-v1" in offered && "sign-in-relay-deep-link-v1" !in absent -> RelayReturnStrategy.DeepLink
    else -> RelayReturnStrategy.Loopback
}

internal suspend fun IntegrationSession.startMcpRelay(config: JsonObject): JsonObject {
    val strategy = preferredMcpRelayStrategy()
    return when (strategy) {
        RelayReturnStrategy.HostedReturn -> try {
            mcpRelay("mcp/start-return", buildJsonObject {
                put("config", config)
                put("client", "app")
            })
        } catch (e: RpcFailure.Http) {
            if (e.status == 400 || e.status == 404) mcpRelay("mcp/start", buildJsonObject { put("config", config) })
            else throw e
        }
        RelayReturnStrategy.DeepLink -> try {
            mcpRelay("mcp/start-deep-link", buildJsonObject { put("config", config) })
        } catch (e: RpcFailure.Http) {
            if (e.status == 400 || e.status == 404) mcpRelay("mcp/start", buildJsonObject { put("config", config) })
            else throw e
        }
        RelayReturnStrategy.Loopback -> mcpRelay("mcp/start", buildJsonObject { put("config", config) })
    }
}

private val RELAY_BARE_LOOPBACK = Regex("""^(?:localhost|127\.0\.0\.1|\[::1])(?::\d+)?(?:[/?#]|$)""", RegexOption.IGNORE_CASE)

internal fun validateRelayResponse(authorizeUrl: String?, address: String, state: String?): CallbackValidation {
    if (authorizeUrl != null) {
        // The hosted app endpoint forwards its query to the registered Android deep link.
        val hosted = authorizeUrl.toHttpUrlOrNull()?.queryParameterValues("redirect_uri")?.singleOrNull()
            ?.toHttpUrlOrNull()?.takeIf {
                it.isHttps && it.username.isEmpty() && it.password.isEmpty() &&
                    it.encodedPath == "/mcp-sign-in/app" && it.query == null && it.fragment == null
            }
        val trimmedAddr = address.trim()
        val schemePath = trimmedAddr.substringBefore('?').trimEnd('/').lowercase()
        val forwarded = hosted != null && !state.isNullOrBlank() && schemePath == "openbot://mcp-sign-in"
        val target = if (forwarded) {
            val querySuffix = if ('?' in trimmedAddr) "?" + trimmedAddr.substringAfter('?') else ""
            hosted.toString() + querySuffix
        } else {
            trimmedAddr
        }
        val checked = validateCallback(authorizeUrl, target, requireState = !state.isNullOrBlank())
        if (checked is CallbackValidation.Valid) return checked
        if (checked is CallbackValidation.Invalid && checked.problem != CallbackProblem.SessionMissingOrExpired) {
            return checked
        }
    }
    val trimmed = address.trim()
    if (trimmed.isEmpty()) {
        return CallbackValidation.Invalid(CallbackProblem.Empty, "Paste the return URL from your browser.")
    }
    if (trimmed.length > 8192) {
        return CallbackValidation.Invalid(CallbackProblem.TooLong, "That return address is too long.")
    }
    val candidate = when {
        trimmed.startsWith("?") -> "http://localhost/callback$trimmed"
        "://" !in trimmed && (trimmed.startsWith("code=") || trimmed.startsWith("state=") || trimmed.startsWith("error=")) ->
            "http://localhost/callback?$trimmed"
        RELAY_BARE_LOOPBACK.containsMatchIn(trimmed) -> "http://$trimmed"
        else -> trimmed
    }
    val isHostedOrDeepLink = candidate.startsWith("openbot://mcp-sign-in", ignoreCase = true) ||
        candidate.startsWith("https://openbot.run/mcp-sign-in/", ignoreCase = true)
    if (!isLoopbackUrl(candidate) && !isHostedOrDeepLink) {
        return CallbackValidation.Invalid(
            CallbackProblem.WrongSignInUrl,
            "That URL isn’t a localhost or OpenBot sign-in callback. Copy the full address from the browser bar.",
        )
    }
    val parsed = (if (candidate.startsWith("openbot://", ignoreCase = true)) {
        "https://openbot.invalid/?" + candidate.substringAfter('?', "")
    } else {
        candidate
    }).toHttpUrlOrNull() ?: return CallbackValidation.Invalid(
        CallbackProblem.UnsafeUrl,
        "That callback URL couldn’t be read. Copy the full address from the browser.",
    )
    if (!state.isNullOrBlank() && parsed.queryParameterValues("state") != listOf(state)) {
        val actualStates = parsed.queryParameterValues("state")
        val msg = if (actualStates.isEmpty()) {
            "That URL is missing the sign-in state parameter. Copy the entire URL from the browser address bar."
        } else {
            "That response belongs to a different sign-in attempt. Copy the latest callback URL or start again."
        }
        return CallbackValidation.Invalid(CallbackProblem.StateMismatch, msg)
    }
    val hasCode = !parsed.queryParameter("code").isNullOrBlank()
    val hasError = !parsed.queryParameter("error").isNullOrBlank()
    if (!hasCode && !hasError) {
        return CallbackValidation.Invalid(
            CallbackProblem.MissingCodeOrError,
            "That URL doesn’t contain an authorization code yet. Finish signing in on the page first, then copy the final redirect URL.",
        )
    }
    val query = parsed.encodedQuery?.takeIf { it.length <= 8192 }
        ?: return CallbackValidation.Invalid(CallbackProblem.TooLong, "The callback query string is too long.")
    return CallbackValidation.Valid(
        callbackUrl = candidate,
        query = query,
        code = parsed.queryParameter("code"),
        error = parsed.queryParameter("error"),
        errorDescription = parsed.queryParameter("error_description"),
    )
}

internal fun relayQuery(address: String, state: String): String? {
    if (state.isBlank()) return null
    val validated = validateRelayResponse(authorizeUrl = null, address = address, state = state) as? CallbackValidation.Valid
        ?: return null
    return validated.query
}

internal suspend fun IntegrationSession.mcpRelay(action: String, body: JsonObject): JsonObject {
    if ("sign-in-relay-v1" in absent) throw RpcFailure.Unsupported("sign-in-relay-v1")
    require(action in listOf("mcp/start", "mcp/start-return", "mcp/start-deep-link", "status", "complete", "cancel"))
    return call(Route("POST","/v1/admin/sign-in-relay/$action"),body).obj()
}
