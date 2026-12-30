package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// Server settings that host v0.96 and v0.97 added, each behind its own capability name.

// agent-skill-limit-v1.ts: the most skills one agent may hold, from the host's own choices.
internal data class SkillLimit(val limit: Long, val choices: List<Long>)
private fun JsonObject.skillLimit() = SkillLimit(count("limit"), (get("choices") as? JsonArray ?: malformed()).map { (it as? JsonPrimitive)?.longOrNull ?: malformed() })
internal suspend fun Editors.skillLimit() = post("agent-skill-limit-v1", "admin/host/agent-skill-limit").obj().skillLimit()
internal suspend fun Editors.setSkillLimit(limit: Long, choices: List<Long>): SkillLimit {
    require(limit in choices)
    return post("agent-skill-limit-v1", "admin/host/agent-skill-limit/update", buildJsonObject { put("limit", limit) }, true).obj().skillLimit()
}

// new-agent-skills-v1.ts: skills that every new agent gets. The host checks the limit and the library.
private fun JsonObject.skillIds() = (get("skillIds") as? JsonArray ?: malformed()).map { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content ?: malformed() }
internal suspend fun Editors.newAgentSkills(): List<String> = post("new-agent-skills-v1", "admin/host/new-agent-skills").obj().skillIds()
internal suspend fun Editors.setNewAgentSkill(skill: String, enabled: Boolean): List<String> {
    require(skill.length in 1..512)
    return post("new-agent-skills-v1", "admin/host/new-agent-skills/update", buildJsonObject { put("skillId", skill); put("enabled", enabled) }, true).obj().skillIds()
}

// host-remote-control-policy-v1.ts: who may see and control the server's screen, and whether the computer asks first.
internal data class ScreenPolicy(val access: String, val askOnHost: Boolean, val askAvailable: Boolean)
internal val screenAccess = listOf("owner" to "Only the owner", "admins" to "Owner and admins", "members" to "Everyone on the server")
private fun JsonObject.screenPolicy() = ScreenPolicy(string("access").also { if (screenAccess.none { (key) -> key == it }) malformed() }, flag("askOnHost"), flag("askAvailable"))
internal suspend fun Editors.screenPolicy() = post("host-remote-control-policy-v1", "admin/host/remote-control-policy").obj().screenPolicy()
internal suspend fun Editors.setScreenPolicy(access: String, askOnHost: Boolean): ScreenPolicy {
    require(screenAccess.any { it.first == access })
    return post("host-remote-control-policy-v1", "admin/host/remote-control-policy/update", buildJsonObject { put("access", access); put("askOnHost", askOnHost) }, true).obj().screenPolicy()
}

// provider-download-v1.ts: the provider programs that the server downloaded, and their removal.
internal data class ProviderDownload(val bytes: Long, val versions: Long)
private val providerKey = Regex("[a-z][a-z0-9-]{0,63}")
internal suspend fun Editors.providerDownload(provider: String): ProviderDownload {
    require(providerKey.matches(provider))
    return post("provider-download-v1", "admin/provider-downloads/measure", buildJsonObject { put("provider", provider) }, wait = 60_000).obj().let { ProviderDownload(it.count("bytes"), it.count("versions")) }
}
internal suspend fun Editors.removeProviderDownload(provider: String) {
    require(providerKey.matches(provider))
    post("provider-download-v1", "admin/provider-downloads/remove", buildJsonObject { put("provider", provider) }, true, 120_000)
}

// custom-provider-unreadable-v1.ts: custom providers whose model list the server could not read.
internal data class UnreadableProvider(val key: String, val name: String?, val wholeList: Boolean)
private fun JsonElement.unreadable() = rows().map { UnreadableProvider(it.string("key"), it.text("name"), it["wholeList"] == JsonPrimitive(true)) }
internal suspend fun Editors.unreadableProviders() = post("custom-provider-unreadable-v1", "admin/providers/custom-unreadable/list").unreadable()
internal suspend fun Editors.removeUnreadable(key: String): List<UnreadableProvider> {
    require(key.length in 1..128)
    return post("custom-provider-unreadable-v1", "admin/providers/custom-unreadable/remove", buildJsonObject { put("key", key) }, true).unreadable()
}

// member-account-usage-v1.ts: how much of each provider account's limits is used, for the member who asks.
internal data class UsageWindow(val percent: Double, val minutes: Long?, val resets: Long?)
internal data class AccountUsage(val provider: String, val account: String, val primary: UsageWindow?, val secondary: UsageWindow?, val credits: Boolean)
private fun JsonElement?.window(): UsageWindow? = when (this) {
    null, JsonNull -> null
    else -> obj().let { row ->
        fun finite(key: String) = (row[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }
        UsageWindow(finite("usedPercent") ?: malformed(), (row["windowDurationMins"] as? JsonPrimitive)?.longOrNull,
            // The host sends seconds since 1970.
            finite("resetsAt")?.let { (it * 1000).toLong() })
    }
}
internal fun JsonObject.accountUsage() = rows("limits").map { row ->
    AccountUsage(row.string("id"), row.string("accountId"), row["primary"].window(), row["secondary"].window(), row["creditsAvailable"] == JsonPrimitive(true))
}
internal suspend fun Editors.accountUsage() = post("member-account-usage-v1", "usage/accounts/list").obj().accountUsage()

// usage-refresh-v1.ts: read a provider's usage again now. True when the provider answered.
internal suspend fun Editors.refreshUsage(provider: String): Boolean {
    require(provider.length in 1..64)
    return !post("usage-refresh-v1", "usage/refresh", buildJsonObject { put("provider", provider) }, wait = 60_000).obj().flag("failed")
}

// provider-account-speeds-v1.ts: the faster service tiers that each account offers per model.
internal data class AccountSpeed(val provider: String, val account: String, val model: String, val fast: String?, val ultrafast: String?)
internal fun JsonObject.accountSpeeds() = rows("providers").flatMap { provider ->
    provider.rows("accounts").flatMap { account ->
        account.rows("models").map { AccountSpeed(provider.string("provider"), account.string("accountId"), it.string("id"), it.text("fastServiceTier"), it.text("ultrafastServiceTier")) }
    }
}.filter { it.fast != null || it.ultrafast != null }
internal suspend fun Editors.accountSpeeds() = post("provider-account-speeds-v1", "admin/providers/accounts/speeds").obj().accountSpeeds()

// agent-model-fixed-effort-v1.ts: models that think at one fixed effort, so the app offers no effort choice.
internal fun JsonObject.fixedEffort() = rows("models").map { it.string("provider") to it.string("id") }.toSet()
internal suspend fun Editors.fixedEffort(): Set<Pair<String, String>> =
    if (has("agent-model-fixed-effort-v1")) post("agent-model-fixed-effort-v1", "agent-model-fixed-effort/list").obj().fixedEffort() else emptySet()

// workspace-path-find-v1.ts: the host looks up a path that an agent named, inside that agent's workspace.
internal suspend fun Editors.findWorkspacePath(agent: String, path: String): String? {
    require(path.length in 1..4096)
    return post("workspace-path-find-v1", "workspace-path/find", buildJsonObject { put("agentId", segment(agent)); put("path", path) }).obj().text("path")
}

// chat-history-v1.ts: delete the messages of an agent's main chat or of a channel, and with
// agent-delete-provider-history-v1 also what the provider keeps of them. The agent and its settings stay.
internal suspend fun Editors.deleteHistory(agent: String? = null, channel: String? = null, provider: Boolean = false) {
    require((agent == null) != (channel == null))
    post("chat-history-v1", if (agent != null) "agent-history/delete" else "channels/history/delete", buildJsonObject {
        if (agent != null) put("agentId", segment(agent)) else put("channelId", segment(checkNotNull(channel)))
        if (provider && has("agent-delete-provider-history-v1")) put("deleteProviderHistory", true)
    }, true, 120_000)
}
