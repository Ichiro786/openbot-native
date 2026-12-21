package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*

/** A capability-checked Team peer. Retire the handle before closing the transport. */
internal class IntegrationSession(
    private val rpc: OpenBotRpc,
    val offered: Set<String> = emptySet(),
    val absent: Set<String> = emptySet(),
    val apiUrl: String = "https://example.org",
    private val changed: () -> Unit = {},
) {
    val creditRevision = MutableStateFlow(0L)
    val sidebarRevision = MutableStateFlow(0L)
    val taskRevision = MutableStateFlow(0L)
    @Volatile private var active = true
    internal fun retire() { active = false }
    private fun checkActive() { if (!active) throw RpcFailure.Unsupported() }

    // Share only overlapping reads. A later operation (and every write) checks the role again.
    private var checking: CompletableDeferred<JsonObject>? = null

    private suspend fun me(write: Boolean): JsonObject {
        val request = CompletableDeferred<JsonObject>()
        val running = if (write) null else synchronized(this) {
            checking.also { if (it == null) checking = request }
        }
        if (running != null) return running.await()
        try {
            return call(Route("GET", "/v1/me")).obj().also { request.complete(it) }
        } catch (e: Throwable) {
            request.completeExceptionally(e)
            throw e
        } finally {
            synchronized(this) { if (checking === request) checking = null }
        }
    }

    suspend fun summary(page: AdminPage): List<Summary> {
        val me = me(false)
        if (me.flag("disabled")) throw RpcFailure.Http(403)
        checkActive()
        return rpc.summary(page, me.string("role"), absent).also { checkActive() }
    }

    suspend fun editors() = Editors.open(rpc, offered, absent, changed) { active }

    suspend fun call(route: Route, body: JsonElement = JsonNull, write: Boolean = false, admin: Boolean = false): JsonElement {
        if (admin) {
            val me = me(write)
            if (me.text("role") !in setOf("owner", "admin") || me.flag("disabled")) throw RpcFailure.Http(403)
        }
        checkActive()
        val result = rpc.http(route, body, capabilities)
        checkActive()
        if (write) changed()
        return result
    }
}

internal class IntegrationHub {
    private val current = MutableStateFlow<IntegrationSession?>(null)
    val session = current.asStateFlow()
    private val updates = MutableStateFlow(0L)
    val revision = updates.asStateFlow()

    fun attach(peer: OpenBotRpc, apiUrl: String, offered: Set<String>, absent: Set<String>) {
        current.value?.retire()
        current.value = IntegrationSession(peer, offered, absent, apiUrl, ::invalidate)
    }

    fun detach() {
        current.value?.retire()
        current.value = null
    }

    fun event(type: String?) {
        when (type) {
            "openbot-credits-changed" -> current.value?.creditRevision?.update { it + 1 }
            "sidebar-folders-changed" -> current.value?.sidebarRevision?.update { it + 1 }
            "agent-tasks-changed", "agent-task-conversation" -> current.value?.taskRevision?.update { it + 1 }
            "vault-changed", "usage-limit-reached", "agent-session-settings-changed", "dashboard-pages-changed",
            "status", "bots-changed", "agents-changed", "channels-changed", "message-pins-changed", "dashboard-changed",
            "channel-memories-changed", "provider-accounts-changed", "skills-changed", "library-folders-changed",
            "agent-access-changed", "workflows-changed", "routines-changed", "channel-routines-changed",
            "workflow-folders-changed", "usage-changed", "usage-credits-changed" -> invalidate()
        }
    }

    fun invalidate() = updates.update { it + 1 }
}

internal fun integrationError(e: Exception): String = when (e) {
    is RpcFailure.Unsupported -> "This operation is unavailable for this account or server."
    is RpcFailure.Malformed -> "OpenBot returned an unexpected response. Check the server version."
    is RpcFailure.Http -> when (e.status) {
        401, 403 -> "Access denied. Check your sign-in and server permissions."
        404 -> "This item or operation is unavailable on the server."
        409 -> "Changed on the server. Refresh before trying again."
        429 -> "Too many requests. Please wait and try again."
        else -> "OpenBot returned HTTP ${e.status}. Check the server before retrying."
    }
    is IllegalArgumentException -> "Check the entered values and try again."
    else -> "Could not confirm the result. Check the connection and refresh."
}
