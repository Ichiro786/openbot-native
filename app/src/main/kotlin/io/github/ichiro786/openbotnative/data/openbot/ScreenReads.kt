package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.data.SealedPlaceStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*

internal class ScreenReads(private val store: SealedPlaceStore) {
    private val lock = Mutex()

    suspend fun get(key: String, admin: Boolean = false): JsonElement = lock.withLock {
        if (admin && (store.screenRead("/v1/me") as? JsonObject)?.let(::mayAdminister) != true)
            throw RpcFailure.Http(403)
        store.screenRead(key) ?: throw RpcFailure.Unsupported()
    }

    suspend fun revokeAdmin() {
        try { lock.withLock { store.removeAdminScreenReads() } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { }
    }

    suspend fun save(key: String, data: JsonElement) {
        try { lock.withLock { store.saveScreenRead(key, data) } }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { /* Cache writes must not break a successful refresh. */ }
    }
}

private val providerReads = setOf("providers/accounts/list", "provider-use/list", "host/default-provider",
    "host/model-visibility", "providers/v8/runtimes/status", "providers/custom/list", "providers/custom-edit/list", "providers/custom-harness/list")

internal fun Route.screenRead(body: JsonElement): String? = when {
    method == "GET" && path in setOf("/v1/me", "/v1/agents", "/v1/agents/status", "/v1/mcp-servers") -> path
    method == "POST" && path.removePrefix("/v1/admin/") in providerReads -> "$path $body"
    else -> null
}

internal fun screenProjection(path: String, value: JsonElement): JsonElement = when (path) {
    "/v1/me" -> JsonObject(value.obj().filterKeys { it in setOf("role", "disabled") })
    "/v1/agents" -> JsonArray(value.rows().map {
        JsonObject(it.filterKeys { key -> key in setOf("id", "name", "provider", "model", "marketplaceSource") })
    })
    "/v1/mcp-servers" -> JsonArray(value.rows().map {
        JsonObject(it.filterKeys { key -> key in setOf("id", "name", "transport", "enabled") } + ("url" to JsonPrimitive("")))
    })
    "/v1/agents/status" -> buildJsonObject {
        val status = value.obj()
        status.text("phase")?.let { put("phase", it) }
        (status["providers"] as? JsonArray)?.let { providers ->
            put("providers", JsonArray(providers.rows().map { provider ->
                JsonObject(provider.filterKeys { it in setOf("id", "displayName", "state") })
            }))
        }
    }
    "/v1/admin/providers/accounts/list" -> buildJsonObject {
        putJsonArray("providers") {
            for (provider in value.obj().rows("providers")) addJsonObject {
                put("provider", provider.string("provider"))
                put("accounts", JsonArray(provider.rows("accounts").map { account ->
                    JsonObject(account.filterKeys { it in setOf("id", "label", "state") })
                }))
            }
        }
    }
    "/v1/admin/providers/custom/list",
    "/v1/admin/providers/custom-edit/list",
    "/v1/admin/providers/custom-harness/list" -> JsonArray(value.rows().map { row ->
        JsonObject(row.filterKeys { it in setOf("id", "name", "baseUrl", "models", "hasApiKey", "headerNames", "harness") })
    })
    else -> value
}

internal fun mayAdminister(me: JsonObject) =
    me.text("role") in setOf("owner", "admin") && me["disabled"] == JsonPrimitive(false)
