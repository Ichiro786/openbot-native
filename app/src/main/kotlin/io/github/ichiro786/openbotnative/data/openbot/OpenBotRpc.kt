package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.data.openbot.ConnectionError
import bot.openbot.nativeapp.data.openbot.ConnectionFailure
import bot.openbot.nativeapp.data.openbot.OpenBotConnection
import kotlinx.serialization.json.*
import java.io.IOException

sealed class RpcFailure(message: String) : IOException(message) {
    class Unsupported(val reason: String? = null) : RpcFailure("Unsupported operation or capabilities")
    class Malformed : RpcFailure("Invalid RPC response")
    /** [detail] is the host's own explanation. Show it on screen only, it can name a page address. */
    class Http(val status: Int, val detail: String? = null) : RpcFailure("HTTP $status")
}

class Route internal constructor(val method: String, val path: String)

// packages/contracts/src/team-protocol/v1.ts route mapping, channels-v1.ts and webrtc-bodyless-requests.ts.
object Routes {
    val AGENTS = Route("GET", "/v1/agents")
    val DIRECT_CHATS = Route("GET", "/v1/direct/threads")
    val CHANNELS = Route("GET", "/v1/channels")
    val APPROVAL = Route("POST", "/v1/approvals/respond")
    val PROMPT = Route("POST", "/v1/prompts/respond")
    val ATTACHMENTS = Route("POST", "/v1/attachments")
    val SEARCH = Route("GET", "/v1/messages/search")

    private fun agent(method: String, id: String, action: String): Route {
        require(id.matches(Regex("[A-Za-z0-9_-]{1,128}")))
        return Route(method, "/v1/agents/$id/$action")
    }
    fun messages(id: String) = agent("GET", id, "conversation-page")
    fun send(id: String) = agent("POST", id, "messages")
    fun stop(id: String) = agent("POST", id, "interrupt")
}

class OpenBotRpc internal constructor(private val connection: OpenBotConnection? = null, private val request: suspend (String, JsonElement, Long) -> JsonElement) {
    constructor(connection: OpenBotConnection) : this(connection, connection::request)

    suspend fun call(operation: String, payload: JsonElement, timeoutMillis: Long = 30_000): JsonElement =
        try {
            request(operation, payload, timeoutMillis)
        } catch (error: ConnectionFailure) {
            // capability-session-v1.ts and src/main/team-webrtc-host-peer.ts
            when (error.rpcCode) {
                "unsupported_operation", "capabilities_required", "client_update_required" -> throw RpcFailure.Unsupported(error.rpcCode)
                else -> {
                    val status = error.status
                    if (error.error == ConnectionError.RPC && status != null && status in 400L..599L)
                        throw RpcFailure.Http(status.toInt())
                    throw error
                }
            }
        }

    internal suspend fun browserView(tab: String, options: BrowserViewOptions, ready: (suspend (JsonObject) -> Unit) -> Unit,
        note: (String) -> Unit = {}, frame: suspend (bot.openbot.nativeapp.protocol.openbot.BrowserFrame) -> Unit) {
        val peer = connection ?: throw RpcFailure.Unsupported()
        val result = http(Route("POST", "/v1/browser/view/sessions"), ref("tabId", tab), capabilities).obj()
        val id = segment(result.checked().string("id"))
        val path = "/v1/browser/view/sessions/$id"
        try {
            if (result.string("tabId") != tab || result.string("streamPath") != "$path/stream") malformed()
            peer.browserStream("$path/stream" + options.query(), options.acks, ready, note, frame)
        } finally {
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                try { http(Route("DELETE", path), JsonNull, capabilities, 3_000) }
                catch (_: Exception) { /* The host also releases it on peer close. */ }
            }
        }
    }

    internal suspend fun download(path: String, limit: Int) =
        connection?.download(path, limit) ?: throw RpcFailure.Unsupported()

    internal suspend fun download(path: String, limit: Int, into: java.io.OutputStream, progress: (Int) -> Unit) =
        connection?.download(path, limit, into, progress)?.first ?: throw RpcFailure.Unsupported()

    /** A file that the host answers to a POST. */
    internal suspend fun fetch(path: String, body: JsonObject, limit: Int, named: Set<String>) =
        connection?.download(path, limit, null, body = body, named = named)?.second ?: throw RpcFailure.Unsupported()

    /** Sends [bytes] as the body of a POST. */
    internal suspend fun part(path: String, name: String, mime: String, bytes: ByteArray, named: Set<String>, wait: Long = 60_000): JsonElement {
        val peer = connection ?: throw RpcFailure.Unsupported()
        return http(Route("POST", path), JsonNull, named, wait, peer.upload(name, mime, bytes) {} to mime)
    }

    internal suspend fun exchange(method: String, path: String, body: JsonElement, upload: Pair<String, ByteArray>?): bot.openbot.nativeapp.data.openbot.HostAnswer {
        val peer = connection ?: throw RpcFailure.Unsupported()
        return peer.exchange(method, path, body, upload?.let { (mime, bytes) -> peer.upload("viewer-request", mime, bytes) {} to mime }, capabilities, 64 * 1024 * 1024)
    }

    internal suspend fun screenStream(path: String, text: (String) -> Unit, binary: (ByteArray) -> Unit, end: (String?) -> Unit) =
        connection?.openScreenStream(path, text, binary, end) ?: throw RpcFailure.Unsupported()

    internal suspend fun avatarTransfer(bytes: ByteArray): String {
        require(bytes.size in 1..524288)
        val peer = connection ?: throw RpcFailure.Unsupported()
        return peer.upload("avatar.jpg", "image/jpeg", bytes) {}
    }

    internal suspend fun upload(name: String, mime: String, bytes: bot.openbot.nativeapp.data.openbot.UploadSource, progress: (Float) -> Unit): JsonObject {
        val peer = connection ?: throw RpcFailure.Unsupported()
        val uploadName = name.replace(Regex("[\\p{Cntrl}/\\\\]"), "_").take(255).ifBlank { "attachment" }
        val encoded = java.net.URLEncoder.encode(uploadName, "UTF-8")
        val media = java.net.URLEncoder.encode(mime, "UTF-8")
        val id = peer.upload(uploadName, mime, bytes, progress)
        return http(Route("POST", "/v1/attachments?name=$encoded&mime=$media"),
            JsonNull, capabilities, transfer = id to mime).obj()
    }

    // packages/team-client/src/remote-peer.ts sends a single operation for all HTTP routes.
    suspend fun http(
        route: Route, body: JsonElement, capabilities: Set<String>, timeoutMillis: Long = 30_000, transfer: Pair<String, String>? = null,
    ): JsonElement {
        val result = call("http.request", buildJsonObject {
            put("client", "phone")
            put("method", route.method)
            put("path", route.path)
            put("body", body)
            transfer?.let { (id, mime) ->
                put("bodyTransferId", id)
                put("contentType", mime)
            }
            put("capabilities", JsonArray(capabilities.map(::JsonPrimitive)))
        }, timeoutMillis) as? JsonObject ?: throw RpcFailure.Malformed()
        val status = (result["status"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
            ?.takeIf { it in 100..599 } ?: throw RpcFailure.Malformed()
        val value = result["body"] ?: throw RpcFailure.Malformed()
        if (status !in 200..299) throw RpcFailure.Http(status, (value as? JsonObject)?.text("error")?.hostText())
        return value
    }
}
