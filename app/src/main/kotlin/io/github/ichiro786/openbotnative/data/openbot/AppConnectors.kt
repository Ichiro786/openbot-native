package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URI

internal val connectorLabels = linkedMapOf("github" to "GitHub", "slack" to "Slack", "discord" to "Discord",
    "telegram" to "Telegram", "whatsapp" to "WhatsApp", "whatsapp-agent" to "WhatsApp agent",
    "onepassword" to "1Password", "bitwarden" to "Bitwarden", "protonpass" to "Proton Pass")

private val messaging = setOf("telegram","slack","discord")

internal fun IntegrationSession.hasConnector(id: String) = when (id) {
    "whatsapp-agent" -> "whatsapp-agent-connector-v1" in offered
    "protonpass" -> "password-managers-v1" !in absent
    "whatsapp", "onepassword", "bitwarden" -> "$id-connector-v1" !in absent
    else -> id in connectorLabels && "connectors-v1" !in absent
}

// team-protocol/{connectors,whatsapp-connector,onepassword-connector,bitwarden-connector}-v1.ts
internal suspend fun IntegrationSession.connector(id: String, action: String, fields: JsonObject = emptyBody): JsonObject {
    if (!hasConnector(id) || action == "disconnect-account" && "github-accounts-v1" !in offered) throw RpcFailure.Unsupported()
    require(action in listOf("status","overview","connect","cancel","complete","reconnect","disconnect","disconnect-account",
        "enabled","orchestrator","link/start","link/state","link/cancel","requests/answer","senders/remove"))
    if (id == "protonpass") {
        val path = if (action == "status") "list" else action
        val body = if (path == "list") emptyBody else JsonObject(fields + ("manager" to JsonPrimitive(id)))
        val result = call(Route("POST","/v1/admin/password-managers/$path"),body,write = path != "list",admin = true).obj()
        val status = if (path == "list") result.rows("managers").find { it.text("manager") == id }
            ?: throw RpcFailure.Unsupported() else result.checked(id,"manager")
        return JsonObject(status.filterKeys { it in setOf("state","step","methods","signInUrl","errorCode","error","vaultNames","loginCount","expiresAt") })
    }
    val group = if (id in messaging) "messaging" else id
    val body = if (id in messaging) JsonObject(fields + ("platform" to JsonPrimitive(id))) else fields
    return call(Route("POST","/v1/admin/connectors/$group/$action"), body, admin = true,
        write = action !in listOf("status","overview","link/state")).obj()
}

internal suspend fun IntegrationSession.chatAccount(platform: String, workspaceId: String, enabled: Boolean?) {
    require(workspaceId.length in 1..128 && (platform in messaging || platform == "whatsapp" ||
        platform == "whatsapp-agent" && enabled == null))
    connector(platform, if (enabled == null) "disconnect" else "enabled", buildJsonObject {
        put("workspaceId",workspaceId)
        enabled?.let { put("enabled",it) }
    })
}

private val allowedStates = setOf("connecting","connected","reconnecting","paused","invalid_token","missing_scope","rate_limited",
    "secret_storage_unavailable","error","relay_unavailable","removed","not_linked")

internal suspend fun IntegrationSession.connectorStatus(id: String): JsonObject {
    if (offline) return connectorRead(id)
    val snapshot = loadConnectorStatus(id)
    snapshot.connectorProjection()?.let { saveConnector(id, it) }
    return snapshot
}

internal fun JsonObject.connectorProjection(): JsonObject? {
    val connections = get("connections")
    if (connections != null) return JsonObject(mapOf("connections" to connections))
    if (text("state") !in setOf("connected", "disconnected", "pending", "expired", "failed")) return null
    return JsonObject(filterKeys { it in setOf("state", "login", "errorCode") })
}

private suspend fun IntegrationSession.loadConnectorStatus(id: String): JsonObject {
    if (id in messaging || id.startsWith("whatsapp")) {
        val overview = connector(id,"overview")
        overview.rows("connections").forEach {
            it.checked(key = "workspaceId").checked(id,"platform")
            it.string("workspaceName")
            it.flag("enabled")
        }
        return buildJsonObject {
            put("connections",JsonArray(overview.rows("connections").map { row ->
                JsonObject(row.filterKeys { it in setOf("workspaceId","workspaceName","enabled","orchestratorAgentId") } +
                    ("state" to JsonPrimitive(row.text("state")?.takeIf { it in allowedStates } ?: "unknown")))
            }))
            if (id == "whatsapp") overview["accounts"]?.let { put("accounts",it) }
        }
    }
    val status = connector(id,"status")
    if (status.string("state") !in setOf("connected","connecting","disconnected","pending","expired","signing-in","failed")) malformed()
    return when (id) {
        "onepassword" -> JsonObject(status.filterKeys { it in setOf("state","vaultNames","loginCount","error") })
        "bitwarden" -> JsonObject(status.filterKeys { it in setOf("state","serverUrl","error") })
        "github" -> JsonObject(status.filterKeys { it in setOf("available","state","login","accounts","userCode","verificationUri","error","installUrl","revokeUrl") })
        else -> status
    }
}

// Keep the same browser origin restrictions as apps/mobile/src/features/servers/model/connectors.ts.
internal fun platformPage(id: String, address: String?): String? {
    if (id == "protonpass") return address?.takeIf {
        Regex("""https://(?:[a-z0-9.-]+\.)?proton\.me(?:[/?#][^\s\\]*)?""").matches(it)
    }
    val host = when (id) {
        "github" -> "github.com"
        "telegram" -> "t.me"
        "discord" -> "discord.com"
        "slack" -> "slack.com"
        else -> return null
    }
    if (address == null || !address.startsWith("https://$host") ||
        !address.removePrefix("https://$host").matches(Regex("""(?:[/?#][^\s\\]*)?"""))) return null
    return address
}

internal fun messagingGrant(platform: String, nonce: String, address: String): String? {
    val host = when (platform) {
        "slack" -> "slack-workspace"
        "discord" -> "discord-guild"
        else -> return null
    }
    val uri = try { URI(address) } catch (_: java.net.URISyntaxException) { return null }
    if (uri.scheme != "openbot" || uri.rawAuthority != host || uri.rawPath !in listOf("","/") ||
        nonce.isBlank() || uri.rawQuery == null) return null
    val parsed = "https://example.org/?${uri.rawQuery}".toHttpUrlOrNull() ?: return null
    if (parsed.queryParameterValues("nonce") != listOf(nonce)) return null
    return parsed.queryParameterValues("grant").singleOrNull()?.takeIf { it.isNotBlank() && it.length <= 16384 }
}

internal class ConnectorSummary(val label: String, val installed: Boolean)

internal fun connectorSummary(status: JsonObject, platform: String = "", bots: Set<String> = emptySet()): ConnectorSummary {
    if (status["available"] == JsonPrimitive(false)) {
        return ConnectorSummary("Host setup required", false)
    }
    status.text("state")?.let {
        val state = if (status.text("errorCode") == "expired") "expired" else it
        return ConnectorSummary(state.replaceFirstChar { c -> c.uppercase() },state in listOf("connected","expired"))
    }
    val connections = status.rows("connections")
    val shared = platform == "telegram" || platform == "whatsapp"
    val assigned = connections.map { it.text("orchestratorAgentId") in bots }
    val label = when {
        connections.isEmpty() -> "No accounts"
        (if (shared) true !in assigned else false in assigned) -> "Needs attention"
        connections.any { it.text("state") !in listOf("connected","paused","connecting","reconnecting","rate_limited") } -> "Needs attention"
        connections.none { it.flag("enabled") } -> "Paused"
        connections.any { it.text("state") in listOf("connecting","reconnecting","rate_limited") } -> "Connecting"
        else -> "Connected"
    }
    return ConnectorSummary(label,connections.isNotEmpty())
}

internal data class ConnectorBrand(val logo: String, val category: String, val color: Long)

internal val connectorBrands = linkedMapOf(
    "github" to ConnectorBrand("github", "Development", 0xFF24292F),
    "slack" to ConnectorBrand("slack", "Messaging", 0xFF611F69),
    "discord" to ConnectorBrand("discord", "Messaging", 0xFF4652CD),
    "telegram" to ConnectorBrand("telegram", "Messaging", 0xFF1179AE),
    "whatsapp" to ConnectorBrand("whatsapp", "Messaging", 0xFF14854F),
    "whatsapp-agent" to ConnectorBrand("whatsapp", "Messaging", 0xFF14854F),
    "onepassword" to ConnectorBrand("onepassword", "Password managers", 0xFF0572E6),
    "bitwarden" to ConnectorBrand("bitwarden", "Password managers", 0xFF175DDC),
    "protonpass" to ConnectorBrand("protonpass", "Password managers", 0xFF6D4AFF),
)

internal suspend fun IntegrationSession.pollConnector(id: String, update: (JsonObject) -> Unit) {
    while (true) {
        val status = connectorStatus(id)
        update(status)
        if (offline || status.text("state") !in setOf("pending", "connecting", "signing-in") ||
            status.text("step") == "extra-password") return
        kotlinx.coroutines.delay(2500)
    }
}

internal suspend fun IntegrationSession.completeMessaging(id: String, nonce: String, address: String): Boolean {
    val grant = requireNotNull(messagingGrant(id, nonce, address))
    return connector(id, "complete", buildJsonObject {
        put("nonce", nonce)
        put("grant", grant)
    }).flag("accepted")
}

// whatsapp-unlink-v1.ts: sign the server out of WhatsApp for one number, as "Linked devices" on the phone would.
internal suspend fun IntegrationSession.unlinkWhatsApp(workspaceId: String) {
    require(workspaceId.length in 1..128)
    if ("whatsapp-unlink-v1" !in offered) throw RpcFailure.Unsupported()
    callFor(Route("POST", "/v1/admin/connectors/whatsapp/unlink"), buildJsonObject { put("workspaceId", workspaceId) }, 30_000, "whatsapp-unlink-v1").also { notifyChanged() }
}

// whatsapp-failure-notices-v1.ts: whether the agent tells a private group that it failed, and with
// whatsapp-notice-language-v1 in which language.
internal val noticeLanguages = listOf("system", "en", "ar", "de", "es", "fr", "he", "id", "it", "ja", "ko", "nl", "pl", "pt", "ru", "th", "tr", "zh", "zh-Hant")
internal data class FailureNotices(val workspace: String, val privateGroups: Boolean, val language: String)
internal fun JsonObject.failureNotices() = rows("numbers").map { row ->
    row.record("failureNotices").let { FailureNotices(row.string("workspaceId"), it.flag("privateGroups"), it.string("language").also { l -> if (l !in noticeLanguages) malformed() }) }
}
internal suspend fun IntegrationSession.failureNotices(): List<FailureNotices> {
    if ("whatsapp-failure-notices-v1" !in offered) return emptyList()
    return callFor(Route("POST", "/v1/admin/connectors/whatsapp/failure-notices"), emptyBody, 30_000, "whatsapp-failure-notices-v1").obj().failureNotices()
}
internal suspend fun IntegrationSession.setFailureNotices(workspaceId: String, privateGroups: Boolean? = null, language: String? = null) {
    require(language == null || language in noticeLanguages && "whatsapp-notice-language-v1" in offered)
    callFor(Route("POST", "/v1/admin/connectors/whatsapp/failure-notices/update"), buildJsonObject {
        put("workspaceId", workspaceId)
        putJsonObject("failureNotices") { privateGroups?.let { put("privateGroups", it) }; language?.let { put("language", it) } }
    }, 30_000, if (language != null) "whatsapp-notice-language-v1" else "whatsapp-failure-notices-v1").also { notifyChanged() }
}
