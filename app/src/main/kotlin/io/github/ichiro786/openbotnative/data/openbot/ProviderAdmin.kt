package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import java.net.URI

internal class ProviderLogin(val url: URI, val code: String?, val paste: Boolean, val account: String? = null)
internal data class ProviderStatus(val id: String, val name: String, val state: String)
internal data class ProviderAccount(val id: String, val label: String?, val state: String, val assigned: Set<String> = emptySet())
internal data class ProviderRuntime(val phase: String, val version: String?, val available: String?, val progress: Long?)
internal data class ProviderDefault(val provider: String?, val model: String?)
internal data class ProviderVisibility(val models: Map<String, String>, val shown: List<String>, val changed: Boolean)
internal data class ProviderEndpoint(
    val id: String, val name: String, val baseUrl: String, val models: Map<String, String>,
    val hasApiKey: Boolean, val hasHeaders: Boolean, val harness: String,
)

private val accountId = Regex("default|a[0-9a-f]{16}")
private val providerId = Regex("[a-z][a-z0-9-]{0,63}")
private val endpointId = Regex("[a-z0-9][a-z0-9_-]{0,127}")
private val builtIn = setOf("codex", "claude", "grok", "opencode", "antigravity", "cursor", "cline", "pi", "muse",
    "inception", "deepseek", "openrouter", "hermes", "acp", "kimi", "devin", "copilot", "mistral")

private fun JsonObject.ids(key: String) = (get(key) as? JsonArray)?.map {
    (it as? JsonPrimitive)?.takeIf { value -> value.isString }?.content ?: malformed()
} ?: malformed()

private fun JsonObject.modelNames(): Map<String, String> {
    val models = rows("models")
    return models.associate { it.checked().string("id") to it.string("name") }
        .also { if (it.size != models.size) malformed() }
}

private fun validBaseUrl(raw: String): Boolean {
    val url = runCatching { URI(raw) }.getOrNull() ?: return false
    return raw.length <= 2048 && url.scheme?.lowercase() in setOf("https", "http") && url.host != null &&
        url.userInfo == null && url.query == null && url.fragment == null && url.port in -1..65535
}

// apps/mobile/features/servers/model/provider-admin.ts and src/main/team-api/route-providers.ts.
// All of these capabilities are baseline by v9. The peer can explicitly withdraw any of them.
internal class ProviderAdmin(private val session: IntegrationSession) {
    private fun has(feature: String) = "providers-v1" !in session.absent && feature !in session.absent
    private fun need(feature: String) { if (!has(feature)) throw RpcFailure.Unsupported() }

    val defaults = has("provider-default-v1")
    val visibility = has("model-visibility-v1")
    val usage = has("provider-use-v1")
    val accounts = has("provider-accounts-v1")
    val runtimeSupport = has("providers-v8")
    val editable = has("custom-provider-edit-v1")

    private suspend fun post(path: String, body: JsonObject = emptyBody, write: Boolean = false): JsonElement {
        need("providers-v1")
        return session.call(Route("POST", "/v1/admin/$path"), body, write = write, admin = true)
    }

    suspend fun status(): List<ProviderStatus> {
        need("providers-v1")
        val result = session.call(Route("GET", "/v1/agents/status"), admin = true).obj()
        if ("providers" !in result && result.text("phase") != null) return emptyList()
        return result.rows("providers").map {
            val id = it.string("id").takeIf(providerId::matches) ?: malformed()
            val state = it.string("state")
            if (state !in setOf("not-started","checking","available","sign-in-required","not-installed","outdated","error")) malformed()
            ProviderStatus(id, it.text("displayName")?.takeIf { name -> name.isNotBlank() } ?: id, state)
        }.let { rows ->
            // A legacy OpenRouter entry can share its display name with the API-key provider.
            val canonical = rows.firstOrNull { it.id == "openrouter" }
            rows.filterNot { canonical != null && it.id != canonical.id && it.name.trim().equals("OpenRouter", true) }
                .distinctBy { it.id }
        }
    }

    // provider-aware-codec.ts drops accounts and off from GET agent-status.
    suspend fun accounts(id: String): List<ProviderAccount> {
        need("provider-accounts-v1")
        val snapshot = post("providers/accounts/list").obj()
        val assignments = snapshot.objects("agents").groupBy({ it.string("accountId") }, { it.string("agentId") })
        return snapshot.rows("providers").firstOrNull { it.string("provider") == id }
            ?.rows("accounts").orEmpty().map {
                val state = it.string("state")
                if (state !in setOf("connected","connecting","checking","signed-out","error")) malformed()
                val account = it.string("id").takeIf(accountId::matches) ?: malformed()
                ProviderAccount(account, it.text("label"), state, assignments[account].orEmpty().toSet())
            }
    }

    suspend fun usageByAccount(provider: String): Map<String, String> {
        need("provider-accounts-v1")
        return post("providers/accounts/usage").obj().rows("limits").filter { it.string("id") == provider }.associate { row ->
            val percentages = listOfNotNull(row["primary"] as? JsonObject, row["secondary"] as? JsonObject).map {
                val percent = (it["usedPercent"] as? JsonPrimitive)?.doubleOrNull?.takeIf { n -> n.isFinite() } ?: malformed()
                "${percent}%"
            }
            row.string("accountId") to percentages.joinToString(" / ")
        }
    }

    suspend fun assign(agent: String, account: String?) {
        need("provider-accounts-v1")
        require(account == null || accountId.matches(account))
        if (post("providers/accounts/agent", buildJsonObject {
            put("agentId", segment(agent))
            put("accountId", account)
        }, true) != emptyBody) malformed()
    }

    fun canLogin(id: String): Boolean = has("providers-v1") && when (id) {
        "codex" -> true
        "claude", "grok" -> has("providers-v3")
        "cursor", "cline" -> has("providers-v4")
        "kimi", "copilot", "hermes" -> has("providers-v8")
        "mistral" -> has("providers-v8") && has("mistral-code-sign-in-v1")
        "antigravity" -> has("providers-v8") && "antigravity-code-sign-in-v1" in session.offered
        else -> false
    }

    private fun loginPath(id: String): String {
        if (!canLogin(id)) throw RpcFailure.Unsupported()
        val version = listOf("v8", "v4", "v3").firstOrNull { has("providers-$it") }
        return "providers/" + (version?.let { "$it/" } ?: "") + "code-login"
    }

    suspend fun startLogin(id: String): ProviderLogin? {
        return parseLogin(post("${loginPath(id)}/start", ref("provider", id), true).obj())
    }

    fun relayPath(id: String): String? = when {
        !has("sign-in-relay-v1") -> null
        id in setOf("codex", "claude", "antigravity", "muse") -> "provider/start"
        id == "devin" && "provider-sign-in-relay-v2" in session.offered -> "provider/v2/start"
        else -> null
    }

    suspend fun startRelay(id: String): String {
        val path = relayPath(id) ?: throw RpcFailure.Unsupported()
        return post("sign-in-relay/$path", ref("provider", id), true).obj().checked(key = "flowId").string("flowId")
    }

    fun canAddAccount(id: String) = accounts && has("provider-account-code-v1") &&
        (id in setOf("codex", "claude") || id == "antigravity" && "antigravity-account-code-sign-in-v1" in session.offered)

    suspend fun startAccount(id: String): ProviderLogin? {
        if (!canAddAccount(id)) throw RpcFailure.Unsupported()
        val result = post("providers/accounts/code/start", buildJsonObject {
            put("provider", id)
            put("accountId", JsonNull)
        }, true).obj()
        val account = result.string("accountId").takeIf(accountId::matches) ?: malformed()
        return parseLogin(result.record("start"), account)
    }

    suspend fun accountConnected(id: String, account: String): Boolean {
        require(canAddAccount(id) && accountId.matches(account))
        val result = post("providers/accounts/code/status", buildJsonObject {
            put("provider", id)
            put("accountId", account)
        }).obj()["result"]
        if (result == JsonNull) return false
        if (result?.obj()?.get("error") != JsonNull) throw RpcFailure.Http(409)
        return true
    }

    val pools = has("provider-account-pool-v1")
    suspend fun inUse(id: String): String? {
        need("provider-account-pool-v1")
        return post("providers/accounts/pool").obj().rows("pools").singleOrNull {
            it.text("provider") == id
        }?.text("inUse")?.takeIf(accountId::matches)
    }

    private fun parseLogin(result: JsonObject, account: String? = null): ProviderLogin? {
        val kind = result.string("kind")
        if (kind == "connected") return null
        if (kind !in listOf("code", "paste", "link")) malformed()
        val url = URI(result.text("verificationUrlComplete") ?: result.string("verificationUrl"))
        if (url.scheme != "https" || url.host == null || url.rawUserInfo != null) malformed()
        return ProviderLogin(url, if (kind == "code") result.checked(key = "userCode").string("userCode") else null, kind == "paste", account)
    }

    suspend fun finishLogin(id: String, code: String?, account: String? = null) {
        val action = if (code == null) "cancel" else "submit"
        if (code != null) require(code.trim().length in 1..2048)
        val path = if (account == null) loginPath(id) else {
            require(canAddAccount(id) && accountId.matches(account))
            "providers/accounts/code"
        }
        val result = post("$path/$action", buildJsonObject {
            account?.let { put("accountId", it) }
            put("provider", id)
            code?.let { put("code", it.trim()) }
        }, true)
        if (result != emptyBody) malformed()
    }

    fun removable(provider: String, id: String) = accountId.matches(id) && id != "default" &&
        !(provider == "claude" && id == "a0000000000000001")

    private suspend fun accountChange(action: String, id: String, account: String?, fields: JsonObject = emptyBody) {
        need("provider-accounts-v1")
        require(id in builtIn && (account == null || accountId.matches(account)))
        val body = buildJsonObject {
            put("provider", id); put("accountId", account)
            fields.forEach { (k, v) -> put(k, v) }
        }
        if (post("providers/accounts/$action", body, true) != emptyBody) malformed()
    }

    suspend fun renameAccount(id: String, account: String, label: String) {
        require(label.trim().length <= 60)
        accountChange("rename", id, account, buildJsonObject { put("label", label.trim().ifBlank { null }) })
    }

    suspend fun removeAccount(id: String, account: String) {
        require(removable(id, account))
        accountChange("remove", id, account)
    }

    fun canAddAccountKey(id: String) = accounts && has("provider-account-keys-v1") &&
        (id == "cursor" || id in setOf("claude", "codex", "antigravity") &&
            "provider-account-api-keys-v1" in session.offered && has("provider-account-api-keys-v1"))

    suspend fun connectKey(id: String, key: String) {
        if (!canAddAccountKey(id)) throw RpcFailure.Unsupported()
        require(key.trim().length in 1..512)
        accountChange("key/connect", id, null, buildJsonObject { put("key", key.trim()) })
    }

    private suspend fun runtimeRequest(action: String, body: JsonObject = emptyBody): Map<String, ProviderRuntime> {
        need("providers-v8")
        val result = post("providers/v8/runtimes/$action", body, action != "status").obj()
        return result.rows("providers").associate {
            val phase = it.string("phase")
            if (phase !in setOf("ready","not-downloaded","downloading","finishing","download-error")) malformed()
            val progress = if (it["progress"] == JsonNull) null else it.count("progress").coerceAtMost(100)
            it.checked().string("id") to ProviderRuntime(phase, it.text("version"), it.text("availableVersion"), progress)
        }
    }

    suspend fun runtimes() = runtimeRequest("status")
    suspend fun checkUpdates() { runtimeRequest("check-updates") }
    suspend fun downloadRuntime(id: String, cancel: Boolean) {
        require(id in builtIn && id !in setOf("inception", "deepseek", "openrouter", "acp"))
        val result = runtimeRequest(if (cancel) "cancel" else "download", ref("provider", id))
        if (id !in result) malformed()
    }

    suspend fun disabled(): List<String> {
        need("provider-use-v1")
        return post("provider-use/list").obj().ids("off")
    }

    suspend fun setEnabled(id: String, on: Boolean) {
        need("provider-use-v1")
        val result = post("provider-use/set", buildJsonObject {
            put("provider", segment(id)); put("on", on)
        }, true).obj()
        if ((id in result.ids("off")) == on) malformed()
    }

    private fun JsonObject.defaultSetting() = ProviderDefault(
        if (get("provider") == JsonNull) null else string("provider").takeIf(providerId::matches) ?: malformed(),
        if (get("model") == JsonNull) null else string("model"),
    )

    suspend fun defaultProvider(): ProviderDefault {
        need("provider-default-v1")
        return post("host/default-provider").obj().defaultSetting()
    }

    suspend fun setDefault(id: String, model: String?) {
        need("provider-default-v1")
        if (model != null) ModelChoice(id, model).validate()
        val saved = post("host/default-provider/update", buildJsonObject {
            put("provider", segment(id)); put("model", model)
        }, true).obj().defaultSetting()
        if (saved != ProviderDefault(id, model)) malformed()
    }

    suspend fun visibility(id: String): ProviderVisibility {
        need("model-visibility-v1")
        val result = post("host/model-visibility", ref("provider", id)).obj().checked(id, "provider")
        return ProviderVisibility(result.modelNames(), result.ids("shown"), result.flag("changed"))
    }

    suspend fun setVisibility(id: String, shown: List<String>?) {
        need("model-visibility-v1")
        val saved = post("host/model-visibility/update", buildJsonObject {
            put("provider", segment(id))
            put("shown", shown?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull)
        }, true).obj().checked(id, "provider")
        if (shown == null) {
            if (saved.flag("changed")) malformed()
        } else if (saved.ids("shown").toSet() != shown.toSet()) malformed()
    }

    fun acceptsKey(id: String) = when (id) {
        "opencode" -> has("providers-v1")
        "claude", "codex" -> has("$id-api-key-v1")
        "inception", "deepseek", "openrouter" -> has("providers-v8")
        "muse", "antigravity" -> has("providers-v5")
        else -> false
    }

    private fun keyRoute(id: String): String {
        if (!acceptsKey(id)) throw RpcFailure.Unsupported()
        return when {
            has("providers-v8") -> "providers/v8/api-key"
            has("providers-v5") -> "providers/v5/api-key"
            else -> "providers/api-key"
        }
    }

    suspend fun keyState(id: String) = post("${keyRoute(id)}/state", ref("provider", id)).obj()
        .string("status").takeIf { it in setOf("saved","missing","unreadable") } ?: malformed()

    suspend fun setKey(id: String, key: String?) {
        require(if (key == null) id != "codex" else key.trim().length in 1..512)
        val path = keyRoute(id) + if (key == null) "/clear" else "/set"
        val result = post(path, buildJsonObject {
            put("provider", id)
            if (key != null) put("key", key.trim())
        }, true)
        if (result != emptyBody) malformed()
    }

    private val custom = when {
        editable -> "providers/custom-edit"
        has("custom-provider-harness-v1") -> "providers/custom-harness"
        else -> "providers/custom"
    }

    private fun JsonElement.summaries() = rows().map {
        if ("apiKey" in it || "headers" in it) malformed()
        val id = it.string("id").takeIf(endpointId::matches) ?: malformed()
        val url = it.string("baseUrl").takeIf(::validBaseUrl) ?: malformed()
        val headers = "headerNames" in it && it.ids("headerNames").isNotEmpty()
        ProviderEndpoint(id, it.string("name"), url, it.modelNames(), it.flag("hasApiKey"), headers,
            it.text("harness") ?: "opencode")
    }

    suspend fun endpoints() = post("$custom/list").summaries()

    suspend fun saveEndpoint(id: String, name: String, url: String, key: String, models: List<String>,
        saved: ProviderEndpoint? = null): String {
        if (saved != null) {
            need("custom-provider-edit-v1")
            require(saved.id == id)
            // Never redirect a stored key or private headers to a different endpoint.
            require(url == saved.baseUrl || !saved.hasHeaders && (!saved.hasApiKey || key.isNotBlank()))
        } else require(id !in builtIn)
        require(id.matches(endpointId) && name.trim().length in 1..80 && validBaseUrl(url) && key.trim().length <= 4096)
        require(models.size in 1..64 && models.distinct().size == models.size)
        val body = buildJsonObject {
            put("id", id); put("name", name.trim()); put("baseUrl", url)
            if (saved == null || key.isNotBlank()) put("apiKey", key.trim().ifBlank { null })
            if (saved == null) putJsonArray("headers") {}
            putJsonArray("models") {
                for (model in models) {
                    require(model.length in 1..128)
                    ModelChoice("opencode","$id/$model").validate()
                    addJsonObject { put("id", model); put("name", saved?.models?.get(model) ?: model) }
                }
            }
        }
        return mutateEndpoint(id, if (saved == null) "save" else "update", body)
    }

    suspend fun deleteEndpoint(id: String) = mutateEndpoint(id, "delete", ref("id", id))

    private suspend fun mutateEndpoint(id: String, action: String, body: JsonObject): String {
        val result = post("$custom/$action", body, true).obj()
        val providers = result["providers"]?.summaries() ?: malformed()
        if (providers.any { it.id == id } == (action == "delete")) malformed()
        return result.string("restart").takeIf { it in setOf("restarted","skipped-busy","not-running") } ?: malformed()
    }
}
