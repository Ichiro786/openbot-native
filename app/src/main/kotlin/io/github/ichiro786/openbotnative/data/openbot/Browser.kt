package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder
import java.text.BreakIterator

internal fun browserUrl(address: String): String? {
    val raw = address.trim()
    val candidate = when {
        raw.isEmpty() -> return null
        raw.startsWith("https://", true) || raw.startsWith("http://", true) -> raw
        Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:(?![0-9]+(?:/|$))").containsMatchIn(raw) -> return null
        raw.none(Char::isWhitespace) && ('.' in raw || ':' in raw || raw == "localhost") -> "https://$raw"
        else -> "https://duckduckgo.com/?q=" + URLEncoder.encode(raw, "UTF-8")
    }
    return candidate.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }?.toString()
}

internal fun browserKey(key: String, character: Boolean = false): List<JsonObject> {
    val code = when {
        !character -> key
        key == " " -> "Space"
        key.length == 1 && key[0].lowercaseChar() in 'a'..'z' -> "Key" + key.uppercase()
        key.length == 1 && key[0] in '0'..'9' -> "Digit$key"
        else -> ""
    }
    val actions = if (character) listOf("down", "char", "up") else listOf("down", "up")
    return actions.map { action ->
        buildJsonObject {
            put("type", "key")
            put("action", action)
            put("key", key)
            put("code", code)
            put("text", if (action == "char") key else "")
            put("modifiers", 0)
        }
    }
}

// IMEs can replace several characters during composition. The remote caret stays at the end.
internal fun browserEdit(before: String, after: String): List<JsonObject> = buildList {
    val boundaries = BreakIterator.getCharacterInstance().apply { setText(before) }
    val prefix = before.commonPrefixWith(after).length
    val shared = if (boundaries.isBoundary(prefix)) prefix else boundaries.preceding(prefix)
    var end = boundaries.last()
    while (end > shared) {
        addAll(browserKey("Backspace"))
        end = boundaries.previous()
    }
    for (point in after.substring(shared).codePoints().toArray()) {
        addAll(when (point) {
            9 -> browserKey("Tab")
            10, 13 -> browserKey("Enter")
            else -> browserKey(String(Character.toChars(point)), character = true)
        })
    }
}

internal fun JsonObject.browserOwner() = text("agentId") ?: text("botId")

internal fun JsonObject.takeoverTab(bot: String, now: Long = System.currentTimeMillis()): String? {
    val id = this["requestId"] as? JsonPrimitive ?: return null
    if (browserOwner() != bot || id.contentOrNull.isNullOrBlank() || !id.isString && id.longOrNull == null) return null
    if ("expiresAt" in this && text("expiresAt").millis() <= now) return null
    return text("tabId")?.takeIf { it.isNotBlank() }
}

internal fun IntegrationSession.browserSnapshot(snapshot: JsonObject) {
    val incoming = snapshot.objects("pendingBrowserTakeovers")
    browserRequests.update { previous ->
        if (snapshot["attentionComplete"] != JsonPrimitive(false)) incoming
        else {
            val active = snapshot.objects("activeTurns").mapNotNull { it.text("turnId") }.toSet()
            val retained = previous.filter { request ->
                "activeTurns" !in snapshot || request.text("turnId")?.let { it in active } != false
            }
            (incoming + retained).distinctBy { it["requestId"] }
        }
    }
}

internal fun IntegrationSession.browserEvent(event: JsonObject) {
    when (event.text("type")) {
        "browser-user-control-changed" -> browserHolds.value = event.heldTabs().orEmpty()
        "browser-takeover-requested" -> (event["request"] as? JsonObject)?.let { request ->
            browserRequests.update { (listOf(request) + it).distinctBy { row -> row["requestId"] } }
        }
        "browser-takeover-resolved" -> browserRequests.update { rows ->
            rows.filterNot { it["requestId"] == event["requestId"] }
        }
    }
}

private fun JsonObject.heldTabs(): Set<String>? {
    val tabs = this["tabIds"] as? JsonArray ?: return null
    return tabs.map { (it as? JsonPrimitive)?.takeIf { id -> id.isString }?.content ?: return null }.toSet()
}

internal suspend fun IntegrationSession.browserControl(tab: String, take: Boolean) {
    if ("browser-user-control" in absent || offline) throw RpcFailure.Unsupported()
    val body = ref("tabId", tab)
    val path = "/v1/browser/user-control"
    if (take) {
        // The host treats taking an already held tab as success, even for a different device.
        val held = call(Route("POST", path), emptyBody).obj().heldTabs() ?: malformed()
        browserHolds.value = held
        if (tab in held) throw RpcFailure.Http(409)
    } else if (tab !in browserHolds.value) return
    val action = if (take) "take" else "release"
    val held = call(Route("POST", "$path/$action"), body, write = true).obj().heldTabs() ?: malformed()
    browserHolds.value = held
    if ((tab in held) != take) malformed()
}

internal fun IntegrationSession.takeover(bot: String, tab: String, requestId: JsonPrimitive) =
    browserRequests.value.firstOrNull { it["requestId"] == requestId && it.takeoverTab(bot) == tab }

internal suspend fun IntegrationSession.completeBrowserRequest(bot: String, tab: String, requestId: JsonPrimitive) {
    val request = takeover(bot, tab, requestId) ?: return
    val id = request["requestId"] as? JsonPrimitive ?: malformed()
    if (!id.isString && id.longOrNull == null) malformed()
    call(Route("POST", "/v1/browser-takeovers/respond"), buildJsonObject {
        put("requestId", id)
        put("decision", "complete")
    }, write = true)
    browserRequests.update { it - request }
}

internal const val BROWSER_HOME = "https://duckduckgo.com/"

internal data class BrowserTab(val id: String, val title: String, val url: String, val loading: Boolean = false,
    val owner: String? = null, val thread: String? = null) {
    val host get() = browserHost(url)
    val label get() = title.ifBlank { host ?: "New tab" }
}

internal fun browserHost(url: String): String? = url.toHttpUrlOrNull()?.host?.removePrefix("www.")

/** The host's own conversation ID. The app's chat keys are not one, and the host would file the tab where no bot looks. */
internal fun browserThread(thread: String?): String? =
    thread?.takeIf { it.isNotBlank() && !it.startsWith("AGENT:") && !it.startsWith("CHANNEL:") }

// The v10 wire calls the owner ownerBotId in both directions (provider-aware-codec.ts). Older hosts answer ownerAgentId.
internal fun browserTab(row: JsonObject) = BrowserTab(
    id = segment(row.string("id")), title = row.text("title").orEmpty(), url = row.text("url").orEmpty(),
    loading = row["loading"] == JsonPrimitive(true),
    owner = row.text("ownerBotId") ?: row.text("ownerAgentId"), thread = row.text("ownerThreadId"),
)

internal fun BrowserTab.belongsTo(bot: String, thread: String?): Boolean =
    if (owner != null) owner == bot else this.thread != null && this.thread == browserThread(thread)

internal suspend fun IntegrationSession.browserTabs(bot: String, thread: String?): List<BrowserTab> =
    call(Route("GET", "/v1/browser/tabs")).rows().map(::browserTab).filter { it.belongsTo(bot, thread) }

/**
 * ownerBotId is the only owner key the v10 wire keeps. The codec drops ownerAgentId without an error, and the host then
 * opens a tab that belongs to nobody and that no bot's browser lists.
 */
internal fun browserOpenBody(bot: String, thread: String?, url: String) = buildJsonObject {
    put("url", url)
    put("ownerThreadId", browserThread(thread))
    put("ownerBotId", segment(bot))
    put("focus", true)
}

internal class BrowserFailure(message: String) : java.io.IOException(message)

internal suspend fun IntegrationSession.openBrowserTab(bot: String, thread: String?, url: String): BrowserTab {
    val tab = browserTab(call(Route("POST", "/v1/browser/open"), browserOpenBody(bot, thread, url), write = true).obj())
    if (!tab.belongsTo(bot, thread))
        throw BrowserFailure("The server opened the page but didn't give the tab to this bot. Close it in OpenBot on the computer, then try again.")
    return tab
}

/** Puts a tab the host just opened in the list at once, whatever the next poll says. */
internal fun List<BrowserTab>?.with(tab: BrowserTab): List<BrowserTab> {
    val rows = orEmpty()
    return if (rows.any { it.id == tab.id }) rows.map { if (it.id == tab.id) tab else it } else rows + tab
}

/** The tab to show after [closed] goes: the one on its right, else the one on its left. */
internal fun List<BrowserTab>.neighbour(closed: String): String? {
    val at = indexOfFirst { it.id == closed }
    return if (at < 0) null else (getOrNull(at + 1) ?: getOrNull(at - 1))?.id
}

internal data class BrowserViewport(val width: Int, val height: Int)

// A phone-width page at the host's own density is soft on a phone screen. A slightly wider page stays a phone layout.
private const val PAGE_SCALE = 1.25f

/** The page size that fills a [width] by [height] dp area with no bars, within browser-view-v1's limits. */
internal fun browserViewport(width: Float, height: Float): BrowserViewport? {
    if (!(width >= 1f && height >= 1f)) return null
    val scale = maxOf(PAGE_SCALE, 320f / width, 240f / height)
    return BrowserViewport((width * scale).toInt().coerceIn(320, 2560), (height * scale).toInt().coerceIn(240, 2560))
}

internal data class BrowserViewOptions(val viewport: BrowserViewport? = null, val acks: Boolean = false) {
    fun query(): String = listOfNotNull("frameAck=1".takeIf { acks }, viewport?.let { "viewport=${it.width}x${it.height}" })
        .joinToString("&").let { if (it.isEmpty()) "" else "?$it" }
}

/** An older host closes the view when it is sent an ack it does not know, so ask only for what it has. */
internal fun browserViewOptions(viewport: BrowserViewport?, absent: Set<String>) = BrowserViewOptions(
    viewport.takeIf { "browser-view-viewport" !in absent }, "browser-view-frame-point" !in absent)

/** One bounded line of the host's own error text. */
internal fun String.hostText(): String? =
    replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim().take(300).takeIf { it.isNotEmpty() }

/** What went wrong in the browser, in words that say what to do next. */
internal fun browserError(e: Exception): String = when {
    e is BrowserFailure -> e.message.orEmpty()
    e is bot.openbot.nativeapp.data.openbot.BrowserViewEnded -> e.reason.hostText() ?: "The live view ended."
    e is RpcFailure.Http && e.detail != null -> e.detail
    e is RpcFailure.Http && e.status == 404 -> "That tab is no longer open on the server."
    e is RpcFailure.Http && e.status == 409 -> "Someone else is using that tab. Try again when they finish."
    e is RpcFailure.Http && e.status == 429 -> "Too many live views are open on the server. Close one and try again."
    e is RpcFailure.Http && e.status >= 500 -> "The server's browser failed (HTTP ${e.status}). Check OpenBot on the computer."
    e is bot.openbot.nativeapp.data.openbot.ConnectionFailure && e.error == bot.openbot.nativeapp.data.openbot.ConnectionError.TIMEOUT ->
        "The server took too long to answer. The page may still open; check the tabs, then try again."
    e is bot.openbot.nativeapp.data.openbot.ConnectionFailure -> "The connection to the server dropped. Try again when it is back."
    else -> integrationError(e)
}
