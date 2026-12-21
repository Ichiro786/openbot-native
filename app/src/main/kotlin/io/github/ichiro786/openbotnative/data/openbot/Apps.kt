package io.github.ichiro786.openbotnative.data.openbot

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
    if ("mcp-servers-v1" in absent) throw RpcFailure.Unsupported()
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

internal suspend fun IntegrationSession.testInstalledMcp(id: String) =
    testMcp(mcpConfigs().singleOrNull { it.text("id") == id } ?: malformed())

internal class McpStatus(private val access: JsonObject?, val signedIn: Set<String>) {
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

internal suspend fun IntegrationSession.signOutMcp(id: String) {
    if ("mcp-sign-in-v1" in absent) throw RpcFailure.Unsupported()
    call(Route("POST","/v1/admin/mcp-servers/sign-out"),buildJsonObject { put("mcpServerId",id) },write = true).rows()
}

internal suspend fun IntegrationSession.testMcp(config: JsonObject): Long {
    val result = mcp("/test", buildJsonObject { put("config", config) }).obj()
    if (result["error"] != JsonNull) throw McpTestFailure()
    return result.count("toolCount")
}

internal class McpTestFailure : Exception()

internal suspend fun IntegrationSession.installMcp(config: JsonObject, signedIn: Boolean = false) {
    if (!signedIn) testMcp(config)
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

internal fun relayQuery(address: String, state: String): String? {
    val url = address.toHttpUrlOrNull() ?: return null
    if (url.scheme != "http" || url.host !in listOf("127.0.0.1","localhost","::1") || state.isBlank() ||
        url.queryParameterValues("state") != listOf(state) || url.queryParameter("code").isNullOrBlank()) return null
    return url.encodedQuery?.takeIf { it.length <= 8192 }
}

internal suspend fun IntegrationSession.mcpRelay(action: String, body: JsonObject): JsonObject {
    if ("sign-in-relay-v1" in absent) throw RpcFailure.Unsupported()
    require(action in listOf("mcp/start","status","complete","cancel"))
    return call(Route("POST","/v1/admin/sign-in-relay/$action"),body).obj()
}
