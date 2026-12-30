package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.protocol.SearchHit
import kotlinx.serialization.json.*
import java.net.URLEncoder
import java.time.Instant

// apps/mobile/src/features/workspace/context/{host-request-actions,use-conversation-reads}.ts
internal class Found<T>(val rows: List<T>, val next: String?)
private const val THREAD_SEARCH = "thread-message-search-v1"

/** Messages in chats, and in threads where the host can look there. A hit in a thread names it in raw.taskId. */
internal suspend fun IntegrationSession.searchMessages(query: String, names: Map<String,String>, agent: String? = null, cursor: String? = null): Found<SearchHit> {
    val page = if (can(THREAD_SEARCH)) ask(THREAD_SEARCH, "messages/search-threads", buildJsonObject {
        put("query", query); put("agentId", agent); put("cursor", cursor); put("limit", 50)
    }).obj() else call(Route("GET", Routes.SEARCH.path + "?q=" + URLEncoder.encode(query, "UTF-8") + "&limit=50" +
        (agent?.let { "&botId=${segment(it)}" } ?: "") + (cursor?.let { "&cursor=" + URLEncoder.encode(it, "UTF-8") } ?: ""))).obj()
    return Found(page.rows("results").mapNotNull { result ->
        val owner = result.text("agentId") ?: result.string("botId")
        val name = names[owner] ?: return@mapNotNull null
        val message = result.record("message")
        val task = result.text("taskId")
        SearchHit(owner, null, "AGENT:$owner", message.string("id"), name, message.string("text"),
            runCatching { Instant.parse(message.string("createdAt")).toEpochMilli() }.getOrDefault(0), if (task == null) emptyBody else buildJsonObject { put("taskId", task) })
    }, page.text("nextCursor"))
}

internal class FileHit(val agent: String, val message: String, val at: Long, val file: bot.openbot.nativeapp.protocol.Attachment)
internal const val FILE_SEARCH = "conversation-file-search-v1"
internal suspend fun IntegrationSession.searchFiles(query: String, cursor: String? = null): Found<FileHit> =
    ask(FILE_SEARCH, "conversation-files/search", buildJsonObject { put("query", query.take(255)); put("cursor", cursor); put("limit", 50) }).obj().let { page ->
        Found(page.rows("results").map { row ->
            val file = row.record("attachment")
            FileHit(row.string("agentId"), row.string("messageId"), row.string("createdAt").millis(), bot.openbot.nativeapp.protocol.Attachment("openbot", file.string("id"), file.string("mimeType"), file.string("name"), file.count("size")))
        }, page.text("nextCursor"))
    }

internal suspend fun IntegrationSession.setPinned(kind: String, id: String, pinned: Boolean) {
    if ("sidebar-pins-v1" in absent) throw RpcFailure.Unsupported()
    require(kind == "agent" || kind == "channel")
    val pin = buildJsonObject { put("kind", kind); put("id", segment(id)) }
    val old = call(Route("POST", "/v1/sidebar-pins"), emptyBody).obj().rows("items")
    if ((pin in old) == pinned) return
    val items = JsonArray(if (pinned) old + pin else old - pin)
    val result = call(Route("POST", "/v1/sidebar-pins/set"), buildJsonObject { put("items", items) }, write = true)
    if (result.obj()["items"] != items) malformed()
}

internal suspend fun IntegrationSession.react(agent: String, message: String, emoji: String?) {
    require(emoji == null || emoji.length in 1..32)
    call(Route("POST", "/v1/agents/${segment(agent)}/reactions"), buildJsonObject {
        put("messageId", message)
        put("emoji", emoji)
    })
}

internal suspend fun IntegrationSession.hideAgent(agent: String, hidden: Boolean) {
    if ("agent-hidden-v1" in absent) throw RpcFailure.Unsupported()
    val result = call(Route("POST", "/v1/hidden-agents/set"), buildJsonObject {
        put("agentId", segment(agent))
        put("hidden", hidden)
    }, write = true, admin = true).obj()
    if (result.rows("agents").any { it.string("agentId") == agent } != hidden) malformed()
}

internal suspend fun IntegrationSession.unreadFrom(agent: String, message: String) {
    if ("conversation-unread-from-v1" in absent) throw RpcFailure.Unsupported()
    call(Route("POST", "/v1/conversations/unread-from"), buildJsonObject {
        put("agentId", segment(agent))
        put("fromMessageId", segment(message))
    }).obj().count("unreadCount")
}

internal suspend fun IntegrationSession.mark(agent: String, unread: Boolean, through: String? = null) {
    if ("conversation-unread" in absent) throw RpcFailure.Unsupported()
    val path = "/v1/agents/${segment(agent)}/conversation"
    val body = if (unread) emptyBody else {
        val latest = through ?: call(Route("GET", "$path-page?limit=1")).obj().rows("messages").lastOrNull()?.string("id") ?: return
        buildJsonObject { put("throughMessageId", latest) }
    }
    call(Route("POST", path + if (unread) "/unread" else "/read"), body).obj().count("unreadCount")
}

internal suspend fun IntegrationSession.markChannelRead(channel: String, through: Long? = null) {
    if ("channel-chats-v1" in absent) throw RpcFailure.Unsupported()
    val sequence = through ?: call(Route("POST", "/v1/channels/read"), ref("channelId", channel)).obj().let {
        it.record("channel").checked(channel)
        it.count("throughSequence")
    }
    call(channelCommand, buildJsonObject {
        put("type", "read")
        put("operationId", operationId())
        put("channelId", channel)
        put("throughSequence", sequence)
    }).obj().checked(channel)
}

internal data class MessagePin(val id: String, val text: String)

private fun JsonElement.rootPins(agent: String) = obj().checked(agent, "agentId").rows("pins")
    .filter { it["taskId"] == JsonNull }
    .map { MessagePin(it.checked(key = "messageId").string("messageId"), it.string("text")) }

internal suspend fun IntegrationSession.messagePins(agent: String): List<MessagePin> {
    if ("message-pins-v1" in absent) throw RpcFailure.Unsupported()
    return call(Route("POST", "/v1/message-pins/list"), ref("agentId", agent)).rootPins(agent)
}

internal suspend fun IntegrationSession.setMessagePin(agent: String, message: String, pinned: Boolean) {
    if ("message-pins-v1" in absent) throw RpcFailure.Unsupported()
    val result = call(Route("POST", "/v1/message-pins/set"), buildJsonObject {
        put("agentId", segment(agent))
        put("messageId", message)
        put("taskId", JsonNull)
        put("pinned", pinned)
    }, write = true)
    if (result.rootPins(agent).any { it.id == message } != pinned) malformed()
}

internal suspend fun IntegrationSession.deleteMessage(agent: String?, channel: String?, message: String, task: String? = null) {
    if ("message-delete-v1" in absent) throw RpcFailure.Unsupported()
    require((agent == null) != (channel == null))
    val path = if (agent == null) "/v1/channels/messages/delete" else if (task != null) "/v1/messages/delete-task" else "/v1/messages/delete"
    val result = call(Route("POST", path), buildJsonObject {
        if (agent != null) put("agentId", segment(agent)) else put("channelId", segment(requireNotNull(channel)))
        if (agent != null && task != null) put("taskId", task)
        put("messageId", message)
    }, write = true)
    if (result != emptyBody) malformed()
}
