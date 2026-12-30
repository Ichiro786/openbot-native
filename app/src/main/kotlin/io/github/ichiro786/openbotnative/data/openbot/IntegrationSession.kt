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
    private val screens: ScreenReads? = null,
    val offline: Boolean = false,
    val hostVersion: String? = null,
) {
    val adminChecked = MutableStateFlow<Boolean?>(null)
    val voiceEvents = kotlinx.coroutines.flow.MutableSharedFlow<JsonObject>(extraBufferCapacity = 64)
    /** What websites wait for: a yes to share a place, or a name and password. Read again after each event. */
    val browserAsks = MutableStateFlow(0L)
    val browserHolds = MutableStateFlow<Set<String>>(emptySet())
    val browserRequests = MutableStateFlow<List<JsonObject>>(emptyList())
    val creditRevision = MutableStateFlow(0L)
    val sidebarRevision = MutableStateFlow(0L)
    val taskRevision = MutableStateFlow(0L)
    val noticeRevision = MutableStateFlow(0L)
    val turns = TurnNotices()
    @Volatile private var active = true
    internal val mcpChecks = McpChecks()
    internal fun retire() { active = false; mcpChecks.clear() }
    private fun checkActive() { if (!active) throw RpcFailure.Unsupported("retired") }
    internal fun notifyChanged() {
        mcpChecks.clear()
        if (!offline) changed()
    }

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

    suspend fun download(id: String, avatarVersion: String? = null): ByteArray {
        checkActive()
        val path = if (avatarVersion == null) "/v1/attachments/${segment(id)}" else {
            require(avatarVersion.length in 1..256)
            "/v1/agents/${segment(id)}/avatar?v=" + java.net.URLEncoder.encode(avatarVersion, "UTF-8")
        }
        return rpc.download(path, if (avatarVersion != null) 524288 else INLINE_BYTES).also { checkActive() }
    }

    internal suspend fun channelImage(id: String): ByteArray {
        checkActive()
        return rpc.download("/v1/channels/image?channelId=${segment(id)}", 524288).also { checkActive() }
    }

    /** A small picture of an image or of a video's first frame, made by the host. */
    internal suspend fun preview(id: String, video: Boolean): ByteArray {
        checkActive()
        return rpc.download("/v1/attachments/${segment(id)}/preview" + if (video) "?poster=1" else "", 4 * 1024 * 1024).also { checkActive() }
    }

    /**
     * Brings an attachment to [into], in pieces where the host can, so a dropped link continues where it stopped.
     * What has arrived so far waits beside it under another name.
     */
    internal suspend fun fetch(id: String, size: Long?, into: java.io.File, progress: (Float) -> Unit = {}): java.io.File {
        checkActive()
        if (into.length() > 0 && (size == null || into.length() == size)) return into
        val limit = bot.openbot.nativeapp.data.openbot.OPENBOT_ATTACHMENT_BYTES
        if (size != null && size > limit) throw RpcFailure.Http(413)
        val ranges = size != null && size > RANGE_BYTES && "attachment-ranges-v1" in offered
        return pullFile("/v1/attachments/${segment(id)}", size, ranges, into, progress) { path, out, received ->
            rpc.download(path, limit, out, received).also { checkActive() }
        }
    }

    suspend fun editors() = Editors.open(rpc, offered, absent, changed) { active }

    internal suspend fun browserView(tab: String, viewport: BrowserViewport?, ready: (suspend (JsonObject) -> Unit) -> Unit,
        note: (BrowserNote) -> Unit = {}, frame: suspend (bot.openbot.nativeapp.protocol.openbot.BrowserFrame) -> Unit) {
        if (offline || "browser-view" in absent) throw RpcFailure.Unsupported()
        checkActive()
        rpc.browserView(tab, browserViewOptions(viewport, absent, offered), ready, { text -> browserNote(text)?.let(note) }, frame)
    }

    /** The page that shows the server's screen, and what it loads. Only paths of its own session go through. */
    internal suspend fun screenCall(method: String, path: String, body: JsonElement, upload: Pair<String, ByteArray>?) = run { checkActive(); rpc.exchange(method, path, body, upload) }
    internal suspend fun screenStream(path: String, text: (String) -> Unit, binary: (ByteArray) -> Unit, end: (String?) -> Unit) = run { checkActive(); rpc.screenStream(path, text, binary, end) }

    internal val cached: IntegrationSession?
        get() = if (offline) this else screens?.let { IntegrationSession(rpc, offered, absent, apiUrl, screens = it, offline = true) }

    internal suspend fun catalogRead(key: String): JsonObject? =
        if (offline) screens?.get("catalog:$key")?.obj() else null

    internal suspend fun saveCatalog(key: String, data: JsonObject) {
        screens?.save("catalog:$key", data)
    }

    internal suspend fun connectorRead(id: String): JsonObject =
        screens?.get("connector:$id", admin = true)?.obj() ?: throw RpcFailure.Unsupported()

    internal suspend fun saveConnector(id: String, data: JsonObject) {
        screens?.save("connector:$id", data)
    }

    /** For the few calls that wait for a model to answer. */
    internal suspend fun callFor(route: Route, body: JsonElement, timeoutMillis: Long, feature: String? = null): JsonElement {
        if (offline) throw RpcFailure.Unsupported("offline")
        checkActive()
        return rpc.http(route, body, naming(listOfNotNull(feature)), timeoutMillis).also { checkActive() }
    }

    suspend fun call(route: Route, body: JsonElement = JsonNull, write: Boolean = false, admin: Boolean = false): JsonElement {
        val key = if (write) null else route.screenRead(body)
        if (offline) return key?.let { screens?.get(it, admin) } ?: throw RpcFailure.Unsupported("offline")
        if (admin && !mayAdminister(me(write))) throw RpcFailure.Http(403)
        checkActive()
        try {
            val result = rpc.http(route, body, capabilities)
            checkActive()
            if (key != null) screens?.save(key, screenProjection(route.path, result))
            if (route.path == "/v1/me") {
                val adminAccess = mayAdminister(result.obj())
                adminChecked.value = adminAccess
                if (!adminAccess) screens?.revokeAdmin()
            }
            if (write) {
                if ("mcp-servers" in route.path) mcpChecks.clear()
                changed()
            }
            return result
        } catch (e: RpcFailure.Http) {
            if ((admin || route.path == "/v1/me") && e.status in setOf(401, 403)) {
                adminChecked.value = false
                screens?.revokeAdmin()
            }
            throw e
        }
    }

}

/** What may be read into memory at once. Anything larger goes through [IntegrationSession.fetch]. */
private const val INLINE_BYTES = 10 * 1024 * 1024
internal const val RANGE_BYTES = 4L * 1024 * 1024

internal class IntegrationHub {
    private val current = MutableStateFlow<IntegrationSession?>(null)
    val session = current.asStateFlow()
    private val updates = MutableStateFlow(0L)
    private val stored = MutableStateFlow<IntegrationSession?>(null)
    val cached = stored.asStateFlow()
    private var screens: ScreenReads? = null

    fun useCache(store: ScreenReads, apiUrl: String) {
        screens = store
        stored.value = IntegrationSession(OpenBotRpc { _, _, _ -> throw RpcFailure.Unsupported() },
            apiUrl = apiUrl, screens = store, offline = true)
    }

    fun forgetCache() {
        stored.value = null
        screens = null
        detach()
    }
    val revision = updates.asStateFlow()

    fun attach(peer: OpenBotRpc, apiUrl: String, offered: Set<String>, absent: Set<String>, hostVersion: String? = null) {
        current.value?.retire()
        current.value = IntegrationSession(peer, offered, absent, apiUrl, ::invalidate, screens, hostVersion = hostVersion)
        stored.value = current.value?.cached
    }

    fun detach() {
        current.value?.retire()
        current.value = null
    }

    fun event(type: String?) {
        when (type) {
            "openbot-credits-changed" -> current.value?.creditRevision?.update { it + 1 }
            "notification-rules-changed" -> current.value?.noticeRevision?.update { it + 1 }
            "sidebar-folders-changed" -> current.value?.sidebarRevision?.update { it + 1 }
            "agent-tasks-changed", "agent-task-conversation" -> current.value?.taskRevision?.update { it + 1 }
            "browser-permissions-changed", "browser-http-sign-in-changed" -> current.value?.browserAsks?.update { it + 1 }
            "vault-changed", "usage-limit-reached", "agent-session-settings-changed", "dashboard-pages-changed",
            "status", "bots-changed", "agents-changed", "channels-changed", "message-pins-changed", "dashboard-changed",
            "channel-memories-changed", "provider-accounts-changed", "skills-changed", "library-folders-changed",
            "agent-access-changed", "workflows-changed", "routines-changed", "channel-routines-changed",
            "workflow-folders-changed", "browser-profiles-changed", "browser-proxies-changed", "email-changed", "email-templates-changed", "email-sync-changed", "follow-ups-changed", "proactive-assistance-changed", "usage-changed", "usage-credits-changed" -> invalidate()
        }
    }

    fun invalidate() = updates.update { it + 1 }
}

internal fun integrationError(e: Exception): String = when (e) {
    is RpcFailure.Unsupported -> when (e.reason) {
        "retired" -> "The server reconnected. Refresh to use the new session."
        "offline" -> "Waiting for a live connection to check this account."
        "unsupported_operation" -> "The host rejected the Team API request format."
        "capabilities_required" -> "The host requires capability negotiation. Reconnect to the server."
        "client_update_required" -> "The host requires a newer OpenBot client."
        "sign-in-relay-v1" -> "The host disabled remote browser sign-in (sign-in-relay-v1)."
        "mcp-servers-v1" -> "The host disabled MCP server management (mcp-servers-v1)."
        "mcp-sign-in-v1" -> "The host disabled MCP sign-in (mcp-sign-in-v1)."
        else -> "The connected session does not support this action."
    }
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

/** Only display fixed labels and the validated numeric version. Unknown host
 * capabilities can contain arbitrary strings and must never be copied out. */
internal fun IntegrationSession.diagnostics(admin: Boolean?, firebase: Boolean, registered: Boolean?): String {
    val features = listOf(
        "Routine calendar" to CALENDAR, "Attention queue" to "attention-queue-v1",
        "Compressed frames" to "frame-deflate-v1", "Typed deltas" to "conversation-delta-item-type-v1",
        "Hosted sign-in return" to "sign-in-relay-return-v1", "Workflow pause" to "workflows-pause-v1",
        "Email" to "email-v1", "Vault receipts" to "vault-receipt-v1",
    )
    val baseline = listOf(
        "Memory receipts" to "memory-changes-v1", "Fast mode" to "agent-fast-mode-v1",
        "Library folders" to "library-folders-v1", "GitHub skills" to "github-skills-v1",
        "Workflow GitHub" to "workflows-github-v1",
    )
    return buildList {
        add("OpenBot ${hostVersion ?: "version unknown"} · Team 10")
        add(when (admin) {
            true -> "Admin access confirmed"
            false -> "Admin actions unavailable"
            null -> "Admin access not checked"
        })
        add(when {
            ANDROID_PUSH in absent -> "Push unavailable on host"
            !firebase -> "Firebase not configured"
            registered == true -> "Push registered"
            registered == false -> "Push off or not registered"
            else -> "Push registration unknown"
        })
        for ((label, flag) in features + baseline) {
            val available = flag !in absent && (flag in offered || baseline.any { it.second == flag })
            add("$label · " + if (available) "Available" else "Not advertised")
        }
    }.joinToString("\n")
}

/** Fills [into] from [read], a piece at a time when [ranges] is set. An earlier attempt's checked pieces are kept. */
internal suspend fun pullFile(path: String, size: Long?, ranges: Boolean, into: java.io.File, progress: (Float) -> Unit,
    read: suspend (String, java.io.OutputStream, (Int) -> Unit) -> Int): java.io.File {
    val io = kotlinx.coroutines.Dispatchers.IO
    val part = java.io.File(into.path + ".part")
    kotlinx.coroutines.withContext(io) {
        into.parentFile?.mkdirs()
        if (!ranges || part.length() > checkNotNull(size)) part.delete()
    }
    while (!ranges || part.length() < checkNotNull(size)) {
        val start = part.length()
        val query = if (ranges) "?offset=$start&length=${minOf(RANGE_BYTES, checkNotNull(size) - start)}" else ""
        var whole = false
        val done = try {
            java.io.FileOutputStream(part, true).use { out ->
                read(path + query, out) { received -> if (size != null && size > 0) progress((start + received).toFloat() / size) }
            }.also { whole = true }
        } finally {
            // Keep only what was checked against its own sum.
            if (!whole) java.io.RandomAccessFile(part, "rw").use { it.setLength(start) }
        }
        if (!ranges) break
        // A short piece means that the file changed on the server.
        if (done == 0 || part.length() != start + done) { part.delete(); malformed() }
    }
    kotlinx.coroutines.withContext(io) { if (!part.renameTo(into)) throw java.io.IOException("Could not keep the file") }
    return into
}
