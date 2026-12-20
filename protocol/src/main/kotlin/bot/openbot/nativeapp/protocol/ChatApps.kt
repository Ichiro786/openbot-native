package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.net.URLEncoder
import java.util.UUID

/** An app row's payload (shared/app.ts AppPayload). It never carries the HTML: the frame fetches the [AppDocument]. */
data class AppPayload(
    val source: String,
    val title: String,
    val doc: String,
    val rev: Int,
    val format: String?,
    val bytes: Long,
    val height: Int?,
    val border: Boolean,
    val connect: List<String>,
    val resources: List<String>,
    val blocked: String?,
) {
    companion object {
        fun from(o: JsonObject): AppPayload? {
            val network = o.obj("network")
            return AppPayload(
                source = o.str("source") ?: "html",
                title = o.str("title").orEmpty().ifBlank { "App" },
                doc = o.str("doc").orEmpty(),
                rev = o.int("rev") ?: 0,
                format = o.str("format"),
                bytes = o.long("bytes") ?: 0,
                height = o.int("height"),
                border = o.bool("border") ?: true,
                connect = network?.strings("connect").orEmpty(),
                resources = network?.strings("resources").orEmpty(),
                blocked = o.str("blocked"),
            )
        }
    }
}

/** What the frame loads (shared/app.ts AppDocument). [raw] goes to the host page as it is. */
data class AppDocument(
    val messageId: String,
    val rev: Int,
    val connect: List<String>,
    val resources: List<String>,
    val canMessage: Boolean,
    val canOpenLinks: Boolean,
    val canContext: Boolean,
    val blockedText: String?,
    val raw: JsonObject,
) {
    companion object {
        fun from(o: JsonObject): AppDocument? {
            val messageId = o.str("messageId") ?: return null
            if (o.str("srcdoc") == null) return null
            val can = o.obj("can")
            val network = o.obj("network")
            return AppDocument(
                messageId = messageId,
                rev = o.int("rev") ?: 0,
                connect = network?.strings("connect").orEmpty(),
                resources = network?.strings("resources").orEmpty(),
                canMessage = can?.bool("message") == true,
                canOpenLinks = can?.bool("openLinks") == true,
                canContext = can?.bool("modelContext") == true,
                blockedText = o.obj("blocked")?.str("text"),
                raw = o,
            )
        }
    }

    /**
     * The frame's network, enforced again on the phone: a request leaves only when its origin is one the document's
     * policy names (`connect` for fetch/XHR/WebSocket, `resources` for everything a page loads). The server's CSP
     * already says the same; this is the second lock.
     */
    fun allows(url: String): Boolean {
        val origin = originOf(url) ?: return false
        return (connect + resources).any { sameOrigin(it, origin) }
    }
}

private fun JsonObject.strings(key: String): List<String> =
    arr(key)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

internal fun originOf(url: String): String? = runCatching {
    val uri = URI(url)
    val scheme = uri.scheme?.lowercase() ?: return null
    if (scheme != "https" && scheme != "wss") return null
    val host = uri.host?.lowercase() ?: return null
    val port = if (uri.port == -1 || uri.port == 443) "" else ":${uri.port}"
    "$scheme://$host$port"
}.getOrNull()

/** A policy entry is an origin, or a wildcard host (`*.example.com` after the scheme) for its subdomains. */
internal fun sameOrigin(entry: String, origin: String): Boolean {
    val e = entry.trimEnd('/').lowercase()
    if (e == origin) return true
    val scheme = e.substringBefore("://", "")
    val host = e.substringAfter("://", "")
    if (!host.startsWith("*.")) return false
    val o = originOf(origin) ?: return false
    if (o.substringBefore("://") != scheme) return false
    val suffix = host.removePrefix("*")
    return o.substringAfter("://").endsWith(suffix)
}

/**
 * The phone app host page's wire (shared/app-frame/host-page.ts): native → page is `{v:1, call, args}` over the web
 * message reply proxy, page → native is `{v:1, type, ...}` on the injected `appHost` object.
 */
object AppHostWire {
    const val VERSION = 1
    const val ORIGIN = "https://appassets.androidplatform.net"
    const val PAGE = "$ORIGIN/app/app-host.html"
    /** Server error code for a refusal the page shows ("Offline", "Sign-in needed"). */
    const val REFUSED = -32000

    sealed interface FromPage {
        data object Ready : FromPage
        data object Initialized : FromPage
        data class Size(val height: Int) : FromPage
        data class Call(val callId: String, val op: String, val params: JsonObject) : FromPage
        data object TeardownRequest : FromPage
        data object TornDown : FromPage
    }

    fun parse(text: String): FromPage? {
        val o = runCatching { WireJson.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return null
        if (o.int("v") != VERSION) return null
        return when (o.str("type")) {
            "ready" -> FromPage.Ready
            "initialized" -> FromPage.Initialized
            "size" -> o.long("height")?.let { FromPage.Size(it.toInt().coerceIn(0, 100_000)) }
            "call" -> {
                val id = o.str("callId") ?: return null
                val op = o.str("op") ?: return null
                FromPage.Call(id, op, o.obj("params") ?: JsonObject(emptyMap()))
            }
            "teardown-request" -> FromPage.TeardownRequest
            "torn-down" -> FromPage.TornDown
            else -> null
        }
    }

    private fun call(name: String, vararg args: JsonElement): String = buildJsonObject {
        put("v", VERSION); put("call", name)
        put("args", kotlinx.serialization.json.JsonArray(args.toList()))
    }.toString()

    fun load(doc: JsonObject, hostContext: JsonObject, maxHeight: Int?, height: Int?, engagedAt: Long?, hostVersion: String?): String =
        call("load", buildJsonObject {
            put("v", VERSION)
            put("doc", doc)
            put("hostContext", hostContext)
            if (maxHeight != null || height != null) put("limits", buildJsonObject {
                if (maxHeight != null) put("maxHeight", maxHeight)
                if (height != null) put("height", height)
            })
            if (engagedAt != null) put("engagedAt", engagedAt)
            if (hostVersion != null) put("hostVersion", hostVersion)
        })

    fun contextChanged(partial: JsonObject): String = call("contextChanged", partial)
    fun engaged(atMs: Long): String = call("engaged", JsonPrimitive(atMs))
    fun teardown(): String = call("teardown")
    fun reply(callId: String, result: JsonElement?): String =
        call("reply", JsonPrimitive(callId), buildJsonObject { put("result", result ?: JsonObject(emptyMap())) })
    fun refuse(callId: String, code: Int, message: String): String =
        call("reply", JsonPrimitive(callId), buildJsonObject { put("error", buildJsonObject { put("code", code); put("message", message) }) })

    /** hostContext (shared/app-frame/bridge.ts AppHostContext) for a phone row. */
    fun hostContext(dark: Boolean, widthPx: Int, maxHeight: Int, locale: String, timeZone: String, variables: Map<String, String>): JsonObject =
        buildJsonObject {
            put("theme", if (dark) "dark" else "light")
            put("displayMode", "inline")
            put("availableDisplayModes", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("inline"))))
            put("containerDimensions", buildJsonObject { put("width", widthPx); put("maxHeight", maxHeight) })
            put("locale", locale)
            put("timeZone", timeZone)
            put("platform", "mobile")
            put("deviceCapabilities", buildJsonObject { put("touch", true); put("hover", false) })
            if (variables.isNotEmpty()) put("styles", buildJsonObject {
                put("variables", buildJsonObject { variables.forEach { (k, v) -> put(k, v) } })
            })
        }
}

private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

/** GET /api/threads/:threadId/messages/:messageId/app: the document to mount, never cached. */
suspend fun WorkspaceClient.appDocument(threadId: String, messageId: String): AppDocument? =
    (request("GET", "/api/threads/${enc(threadId)}/messages/${enc(messageId)}/app") as? JsonObject)?.let(AppDocument::from)

/**
 * POST /api/bots/:botId/apps/:messageId/rpc. The server answers with the JSON-RPC body, `{result}` or
 * `{error:{code,message}}`, whatever its HTTP status, so a refusal comes back as a body too.
 */
suspend fun WorkspaceClient.appRpc(botId: String, messageId: String, threadId: String, method: String, params: JsonObject?): JsonObject =
    answered {
        request("POST", "/api/bots/${enc(botId)}/apps/${enc(messageId)}/rpc", buildJsonObject {
            put("threadId", threadId); put("method", method)
            if (params != null) put("params", params)
        }, timeoutMs = 60_000)
    }

/** POST /api/bots/:botId/apps/:messageId/context: the app's ui/update-model-context. */
suspend fun WorkspaceClient.appContext(botId: String, messageId: String, threadId: String, update: JsonObject): JsonObject =
    answered {
        request("POST", "/api/bots/${enc(botId)}/apps/${enc(messageId)}/context", buildJsonObject {
            put("threadId", threadId)
            update["content"]?.let { put("content", it) }
            update["structuredContent"]?.let { put("structuredContent", it) }
        })
    }

/** The app's ui/message: a user row "Sent from <title>", sent on the bot's messages route. */
suspend fun WorkspaceClient.appMessage(botId: String, threadId: String, messageId: String, text: String, sendId: String = UUID.randomUUID().toString()): JsonObject =
    answered {
        request("POST", "/api/bots/${enc(botId)}/messages", buildJsonObject {
            put("threadId", threadId); put("sendId", sendId)
            put("appMessage", buildJsonObject { put("messageId", messageId); put("text", text) })
        })
    }

/** Turns a refusal into the body the page reads, `{error:{code,message}}`; a success with no error is kept as it is. */
private suspend fun answered(block: suspend () -> JsonElement?): JsonObject = try {
    block() as? JsonObject ?: JsonObject(emptyMap())
} catch (e: HttpError) {
    val answer = e.answer as? JsonObject
    val err = answer?.get("error")
    when {
        err is JsonObject -> answer
        err is JsonPrimitive -> appRefusal(err.contentOrNull ?: "Refused (${e.status}).")
        e.power != null -> appRefusal("Offline")
        else -> appRefusal("Refused (${e.status}).")
    }
}

/** The body the page reads for a refusal. */
fun appRefusal(message: String, code: Int = AppHostWire.REFUSED): JsonObject =
    buildJsonObject { put("error", buildJsonObject { put("code", code); put("message", message) }) }
