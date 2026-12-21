package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.protocol.SearchHit
import kotlinx.serialization.json.*
import java.net.URLEncoder
import java.time.Instant

// apps/mobile/src/features/workspace/context/{host-request-actions,use-conversation-reads}.ts
internal suspend fun IntegrationSession.searchMessages(query: String, names: Map<String,String>): List<SearchHit> {
    val path = Routes.SEARCH.path + "?q=" + URLEncoder.encode(query, "UTF-8") + "&limit=50"
    return call(Route("GET", path)).obj().rows("results").mapNotNull { result ->
        val agent = result.text("agentId") ?: result.string("botId")
        val name = names[agent] ?: return@mapNotNull null
        val message = result.record("message")
        SearchHit(agent, null, "AGENT:$agent", message.string("id"), name, message.string("text"),
            runCatching { Instant.parse(message.string("createdAt")).toEpochMilli() }.getOrDefault(0), emptyBody)
    }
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
    }).obj()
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

internal suspend fun IntegrationSession.deleteMessage(agent: String?, channel: String?, message: String) {
    if ("message-delete-v1" in absent) throw RpcFailure.Unsupported()
    require((agent == null) != (channel == null))
    val path = if (agent != null) "/v1/messages/delete" else "/v1/channels/messages/delete"
    val result = call(Route("POST", path), buildJsonObject {
        if (agent != null) put("agentId", segment(agent)) else put("channelId", segment(requireNotNull(channel)))
        put("messageId", message)
    }, write = true)
    if (result != emptyBody) malformed()
}

internal data class AgentTask(val id: String, val title: String, val state: String)
internal data class TaskMessage(val user: Boolean, val text: String)

private suspend fun IntegrationSession.taskCall(action: String, agent: String, task: String? = null,
    text: String? = null, clientId: String? = null): JsonObject {
    if ("agent-tasks-v1" in absent) throw RpcFailure.Unsupported()
    val body = buildJsonObject {
        put("agentId", segment(agent))
        task?.let { put("taskId", it) }
        text?.let { put("text", it) }
        clientId?.let { put("clientMessageId", it) }
    }
    return call(Route("POST", "/v1/agent-tasks/$action"), body).obj()
}

internal suspend fun IntegrationSession.tasks(agent: String) =
    taskCall("list", agent).checked(agent, "agentId").rows("tasks").map {
        it.checked(agent, "agentId")
        AgentTask(it.checked().string("id"), it.string("title"), it.string("state"))
    }

internal suspend fun IntegrationSession.taskMessages(agent: String, task: String): List<TaskMessage> {
    val snapshot = taskCall("read", agent, task)
    if ((snapshot.text("agentId") ?: snapshot.text("botId")) != agent) malformed()
    return snapshot.rows("messages").map { TaskMessage(it.string("author") == "user", it.string("text")) }
}

internal suspend fun IntegrationSession.sendTask(agent: String, task: String?, text: String, clientId: String): String {
    require(text.isNotBlank() && text.length <= 100_000)
    if (task == null) return taskCall("start", agent, text = text, clientId = clientId)
        .checked(agent, "agentId").checked().string("id")
    taskCall("send", agent, task, text, clientId).checked(key = "messageId").rows("deliveries")
    return task
}

internal suspend fun IntegrationSession.changeTask(agent: String, task: String, action: String) {
    require(action in setOf("stop", "close", "reopen"))
    if (taskCall(action, agent, task) != emptyBody) malformed()
}
