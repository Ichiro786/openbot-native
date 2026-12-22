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
