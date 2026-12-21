package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// team-client/team-admin-requests.ts, team-protocol/{agent-access,connectors,provider-accounts,vault}-v1.ts
internal enum class AdminPage(val capability: String, val path: String) {
    Roles("agent-access-v1", "/v1/agent-access"),
    Connectors("connectors-v1", "/v1/admin/connectors/github/status"),
    Providers("provider-accounts-v1", "/v1/admin/providers/accounts/list"),
    Vault("vault-v1", "/v1/admin/vault/list"),
}

internal class Summary(val title: String, val detail: String, val states: List<String> = emptyList())

private fun JsonObject.adminRows(key: String) = (get(key) as? JsonArray)?.map {
    it as? JsonObject ?: throw RpcFailure.Malformed()
} ?: throw RpcFailure.Malformed()

private fun JsonObject.label(key: String, allowed: Set<String>? = null) =
    text(key)?.takeIf { it.length in 1..100 && (allowed == null || it in allowed) } ?: throw RpcFailure.Malformed()

internal suspend fun OpenBotRpc.summary(page: AdminPage, role: String, absent: Set<String>): List<Summary> {
    if (role !in setOf("owner","admin") || page.capability in absent) throw RpcFailure.Unsupported()
    val result = http(Route("POST",page.path), JsonObject(emptyMap()), capabilities + page.capability)
        as? JsonObject ?: throw RpcFailure.Malformed()
    return when (page) {
        AdminPage.Roles -> result.adminRows("roles").map {
            val members = it["memberIds"] as? JsonArray ?: throw RpcFailure.Malformed()
            Summary(it.label("name"), "${members.size} members")
        }
        AdminPage.Connectors -> {
            if (result["available"] != JsonPrimitive(true)) throw RpcFailure.Unsupported()
            listOf(Summary("GitHub", result.label("state", setOf("connected","disconnected","expired","pending"))))
        }
        AdminPage.Vault -> {
            if (result.text("status") != "ready") throw RpcFailure.Unsupported()
            // Do not retain names, usernames, notes, card data, or any free-form vault values.
            result.adminRows("items").groupingBy { it.label("kind",setOf("login","card","contact")) }.eachCount()
                .map { (kind,count) -> Summary(kind, "$count saved") }
        }
        AdminPage.Providers -> result.adminRows("providers").map {
            val states = it.adminRows("accounts").map { account ->
                account.label("state", setOf("connected","connecting","checking","signed-out","error"))
            }
            Summary(it.label("provider"), "${states.size} accounts", states)
        }
    }
}
