package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.protocol.Message
import io.github.ichiro786.openbotnative.protocol.openbot.LogRow
import kotlinx.serialization.json.*

// agent-tasks-v1.ts and the agent-thread*-v1.ts files beside it. The host calls these tasks, people see threads.
internal data class AgentTask(val id: String, val title: String, val state: String, val thread: String = "", val outcome: String? = null,
    val hold: String? = null, val progress: String? = null, val error: String? = null, val waiting: Int = 0, val model: ModelChoice? = null,
    val updated: Long = 0, val byAgent: Boolean = false, val naming: Boolean = false) {
    val closed get() = state == "closed"
    val busy get() = state == "running" || state == "queued"

    /** What the thread is doing, in a few words. */
    val status get() = when {
        hold != null -> threadHolds[hold] ?: "Waiting"
        state == "running" -> progress?.takeIf { it.isNotBlank() } ?: "Working"
        state == "queued" -> "Waiting to start"
        closed -> "Archived"
        outcome == "failed" -> error?.let { "Failed · $it" } ?: "Failed"
        outcome == "interrupted" -> "Stopped"
        outcome == "completed" -> "Done"
        else -> "Ready"
    }
}

private val threadHolds = mapOf("task-limit" to "Waiting for another thread to finish", "agent-restarting" to "Waiting while the agent restarts",
    "usage-limit" to "Waiting for the plan limit to reset", "server-busy" to "Waiting, the server is busy", "agent-busy" to "Waiting for the agent",
    "one-turn" to "Waiting for the current turn", "sign-in" to "Waiting for a sign-in to the model")

internal data class ThreadRead(val task: AgentTask?, val messages: List<Message>, val older: String?, val turn: String?)
internal data class UnreadThread(val count: Int, val through: String?)
internal data class ArchivedPage(val tasks: List<AgentTask>, val next: JsonObject?)

private fun JsonObject.agentTask(agent: String): AgentTask {
    checked(agent, "agentId")
    val model = (this["model"] as? JsonObject)?.let { row ->
        runCatching { ModelChoice(row.string("provider"), row.string("model"), row.text("providerAccountId"), row.text("reasoningEffort")).apply { validate() } }.getOrNull()
    }
    return AgentTask(checked().string("id"), string("title"), string("state"), text("threadId").orEmpty(), text("outcome"), text("hold"), text("progress"),
        text("error"), objects("queuedMessages").size, model, text("updatedAt").millis(), text("origin") == "agent", this["naming"] == JsonPrimitive(true))
}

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
    taskCall("list", agent).checked(agent, "agentId").rows("tasks").map { it.agentTask(agent) }

/** Builds the same rows that a chat shows. The raw row keeps the thread, so that an answer goes to the right place. */
private fun JsonObject.threadMessages(agent: String, task: String): List<Message> {
    val rows = rows("messages").mapIndexedNotNull { index, row ->
        row.text("id")?.let { LogRow(it, index.toString().padStart(8, '0'), row) }
    }
    val log = LogState(rows.associateBy { it.key })
    return log.messages(ChatKey(TargetKind.AGENT, agent), text("activeTurnId"), emptyList(), null)
        .mapNotNull { Message.from(JsonObject(it + ("taskId" to JsonPrimitive(task)))) }
}

private fun JsonObject.olderMessage() = (this["pageInfo"] as? JsonObject)?.takeIf { it["hasOlder"] == JsonPrimitive(true) }
    ?.let { objects("messages").firstOrNull()?.text("id") }

internal suspend fun IntegrationSession.readThread(agent: String, task: String): ThreadRead {
    val snapshot = taskCall("read", agent, task)
    if ((snapshot.text("agentId") ?: snapshot.text("botId")) != agent) malformed()
    // Older hosts do not say whether there is more. A full page suggests that there is.
    val older = snapshot.olderMessage() ?: snapshot.objects("messages").takeIf { "pageInfo" !in snapshot && it.size >= 50 }?.first()?.text("id")
    return ThreadRead(null, snapshot.threadMessages(agent, task), older, snapshot.text("activeTurnId"))
}

internal suspend fun IntegrationSession.readOlder(agent: String, task: String, before: String): ThreadRead {
    needs("agent-thread-pages-v1")
    val page = call(Route("POST", "/v1/agent-threads/read-older"), buildJsonObject {
        put("agentId", segment(agent)); put("taskId", segment(task)); put("beforeMessageId", before); put("limit", 50)
    }).obj()
    val conversation = page.record("conversation")
    return ThreadRead(null, conversation.threadMessages(agent, task),
        if (page.flag("hasOlder")) conversation.objects("messages").firstOrNull()?.text("id") else null, null)
}

/** Starts a thread, or adds to [task]. The same [clientId] never sends twice. Returns the thread. */
internal suspend fun IntegrationSession.sendTask(agent: String, task: String?, text: String, clientId: String,
    files: List<String> = emptyList(), model: ModelChoice? = null, reply: String? = null): String {
    require(text.length <= 100_000 && (text.isNotBlank() || files.isNotEmpty()) && files.size <= 50)
    val plain = files.isEmpty() && reply == null && (model == null || task != null)
    if (plain && task == null) return taskCall("start", agent, text = text, clientId = clientId).checked(agent, "agentId").checked().string("id")
    if (plain) {
        taskCall("send", agent, task, text, clientId).checked(key = "messageId").rows("deliveries")
        return checkNotNull(task)
    }
    val path = when {
        task == null && model != null -> { needs("thread-models-v1"); "thread-models/start" }
        reply != null -> { needs("agent-thread-replies-v1"); "agent-threads/send-reply" }
        else -> { needs("agent-thread-files-v1"); if (task == null) "agent-threads/start-with-files" else "agent-threads/send-with-files" }
    }
    val result = call(Route("POST", "/v1/$path"), buildJsonObject {
        put("agentId", segment(agent))
        task?.let { put("taskId", segment(it)) }
        put("text", text)
        put("attachmentDraftIds", JsonArray(files.map(::JsonPrimitive)))
        if (task == null && model != null) put("model", model.fields())
        reply?.let { put("replyToMessageId", it) }
        put("clientMessageId", clientId)
    }).obj()
    return task ?: result.checked(agent, "agentId").checked().string("id")
}

internal suspend fun IntegrationSession.changeTask(agent: String, task: String, action: String) {
    require(action in setOf("stop", "close", "reopen"))
    if (taskCall(action, agent, task) != emptyBody) malformed()
}

internal suspend fun IntegrationSession.renameThread(agent: String, task: String, title: String) {
    needs("agent-threads-v1")
    require(title.trim().length in 1..120)
    call(Route("POST", "/v1/agent-threads/rename"), buildJsonObject {
        put("agentId", segment(agent)); put("taskId", segment(task)); put("title", title.trim())
    })
}

internal suspend fun IntegrationSession.deleteThread(agent: String, task: String) {
    needs("agent-threads-v1")
    call(Route("POST", "/v1/agent-threads/delete"), buildJsonObject { put("agentId", segment(agent)); put("taskId", segment(task)) })
}

/** Archives finished threads together. Returns those that the host archived. */
internal suspend fun IntegrationSession.archiveThreads(agent: String, tasks: List<String>): Set<String> {
    if (!can("agent-threads-archive-v1")) return tasks.onEach { changeTask(agent, it, "close") }.toSet()
    return tasks.distinct().chunked(128).flatMap { part ->
        val done = call(Route("POST", "/v1/agent-threads/archive"), buildJsonObject {
            put("agentId", segment(agent)); put("taskIds", JsonArray(part.map(::JsonPrimitive)))
        }).obj()["taskIds"] as? JsonArray ?: malformed()
        done.map { it.jsonPrimitive.content }
    }.toSet()
}

internal suspend fun IntegrationSession.archivedThreads(agent: String, before: JsonObject? = null): ArchivedPage {
    needs("agent-archived-threads-v1")
    val page = call(Route("POST", "/v1/agent-threads/list-archived"), buildJsonObject {
        put("agentId", segment(agent)); put("before", before ?: JsonNull)
    }).obj()
    val rows = page.rows("tasks")
    val last = rows.lastOrNull()?.takeIf { page.flag("hasMore") }
    return ArchivedPage(rows.map { it.agentTask(agent) }, last?.let { row ->
        buildJsonObject { put("updatedAt", row.string("updatedAt")); put("threadId", row.string("threadId")) }
    })
}

internal suspend fun IntegrationSession.setThreadModel(agent: String, task: String, model: ModelChoice?) {
    needs("thread-models-v1")
    call(Route("POST", "/v1/thread-models/set"), buildJsonObject {
        put("agentId", segment(agent)); put("taskId", segment(task)); put("model", model?.fields() ?: JsonNull)
    })
}

private fun JsonObject.unread() = string("taskId") to UnreadThread(count("unreadCount").coerceAtMost(9_999).toInt(), text("throughMessageId"))

internal suspend fun IntegrationSession.unreadThreads(agent: String): Map<String, UnreadThread> {
    if (!can("agent-thread-reads-v1")) return emptyMap()
    return call(Route("POST", "/v1/agent-threads/reads"), ref("agentId", agent)).obj().rows("reads").associate { it.unread() }
}

internal suspend fun IntegrationSession.markThreadRead(agent: String, task: String, through: String) {
    if (!can("agent-thread-reads-v1")) return
    call(Route("POST", "/v1/agent-threads/read"), buildJsonObject {
        put("agentId", segment(agent)); put("taskId", segment(task)); put("throughMessageId", through)
    })
}

/** Unread answers in threads, by agent. Empty where the host cannot say. */
internal suspend fun IntegrationSession.unreadByAgent(): Map<String, Map<String, UnreadThread>> {
    if (!can("agent-thread-unread-v1")) return emptyMap()
    return call(Route("POST", "/v1/agent-threads/unread"), emptyBody).obj().rows("agents")
        .associate { row -> row.string("agentId") to row.rows("reads").associate { it.unread() } }
}

internal suspend fun IntegrationSession.reorderThreadQueue(agent: String, task: String, deliveries: List<String>) {
    needs("agent-thread-queue-v1")
    call(Route("POST", "/v1/agent-thread-queue/reorder"), buildJsonObject {
        put("agentId", segment(agent)); put("taskId", segment(task)); put("deliveryIds", JsonArray(deliveries.map(::JsonPrimitive)))
    })
}

// channel-threads-v1.ts. A thread of a channel is a channel of its own, named by the same kind of ID.
internal data class ChannelThread(val id: String, val channel: String, val title: String, val archived: Boolean, val updated: Long,
    val unread: Int, val active: Int, val preview: String?)

internal suspend fun IntegrationSession.channelThreads(channel: String): List<ChannelThread> {
    needs("channel-threads-v1")
    val rows = mutableListOf<JsonObject>()
    var after: String? = null
    do {
        val page = call(Route("POST", "/v1/channel-threads/list"), buildJsonObject { after?.let { put("after", it) } }).obj()
        rows += page.rows("threads")
        after = page.text("next")
    } while (after != null && rows.size < 5_000)
    return rows.filter { it.string("parentChannelId") == channel }.map { row ->
        val last = row["lastMessage"] as? JsonObject
        ChannelThread(row.checked().string("id"), channel, row.string("title"), row.flag("archived"), row.text("updatedAt").millis(),
            row.count("unreadCount").coerceAtMost(9_999).toInt(), row.count("activeTasks").coerceAtMost(9_999).toInt(),
            last?.let { listOfNotNull(it.text("authorName"), it.text("text")).joinToString(": ").takeIf { line -> line.isNotBlank() } })
    }.sortedByDescending { it.updated }
}

/** [action] is create, rename, archive, restore or delete. Returns the thread. */
internal suspend fun IntegrationSession.channelThread(action: String, thread: String?, channel: String? = null, title: String? = null): String {
    needs("channel-threads-v1")
    require(action in setOf("create", "rename", "archive", "restore", "delete") && (action != "create" || channel != null))
    val id = thread ?: operationId()
    call(Route("POST", "/v1/channel-threads/command"), buildJsonObject {
        put("type", action)
        put("operationId", operationId())
        put("threadId", segment(id))
        if (action == "create") put("channelId", segment(checkNotNull(channel)))
        if (action == "create" || action == "rename") put("title", requireNotNull(title).trim().also { require(it.length in 1..80) })
    })
    return id
}

/** One page of a channel's or a channel thread's messages, newest last. */
internal suspend fun IntegrationSession.readChannel(channel: String, before: String? = null): ThreadRead {
    val page = call(Route("POST", "/v1/channels/read"), buildJsonObject {
        put("channelId", segment(channel))
        before?.let { put("beforeSequence", it.toLong()) }
    }).obj()
    page.record("channel").checked(channel)
    val rows = page.rows("messages").mapNotNull { row ->
        row.text("id")?.let { LogRow(it, row.count("sequence").toString().padStart(16, '0'), row) }
    }
    val messages = LogState(rows.associateBy { it.key }).messages(ChatKey(TargetKind.CHANNEL, channel), null, emptyList(), null).mapNotNull(Message::from)
    val through = page.count("throughSequence")
    if (before == null && rows.isNotEmpty()) call(channelCommand, buildJsonObject {
        put("type", "read"); put("operationId", operationId()); put("channelId", channel); put("throughSequence", through)
    })
    return ThreadRead(null, messages, (page["olderCursor"] as? JsonPrimitive)?.longOrNull?.toString(),
        page.rows("tasks").firstOrNull { it.text("state") == "running" }?.text("id"))
}

internal suspend fun IntegrationSession.sendToChannel(channel: String, text: String, id: String, files: List<String> = emptyList(), reply: String? = null) {
    require(text.length <= 100_000 && (text.isNotBlank() || files.isNotEmpty()))
    call(channelCommand, buildJsonObject {
        put("type", "send")
        put("operationId", id)
        put("channelId", segment(channel))
        put("text", text)
        put("recipientAgentId", JsonNull)
        put("replyToMessageId", reply)
        put("attachmentDraftIds", JsonArray(files.take(10).map(::JsonPrimitive)))
        if (files.size > 10) put("moreAttachmentDraftIds", JsonArray(files.drop(10).map(::JsonPrimitive)))
    }).obj().checked(channel)
}

/** Work in a channel that is waiting, with the reason in plain words. */
internal data class ChannelWait(val task: String, val agent: String?, val instruction: String, val reason: String, val revision: Long, val state: String)

internal suspend fun IntegrationSession.channelWaits(channel: String): List<ChannelWait> {
    val read = call(Route("POST", "/v1/channels/read"), ref("channelId", channel)).obj()
    val waits = read.objects("waits").associateBy { it.text("taskId") }
    return read.rows("tasks").filter { it.text("state") in setOf("queued", "running", "waiting", "paused") }.map { task ->
        val id = task.checked().string("id")
        val state = task.string("state")
        ChannelWait(id, task.text("ownerAgentId"), task.string("instruction").trim(), waits[id]?.waitReason() ?: when (state) {
            "running" -> "Working"
            "paused" -> task.text("error")?.let { "Paused · $it" } ?: "Paused"
            "waiting" -> "Waiting for other work in this channel"
            else -> "Waiting to start"
        }, task.count("revision"), state)
    }
}

private fun JsonObject.waitReason(): String = when (text("reason")) {
    "channel-full" -> "Waiting, because this channel already has as many agents at work as it allows"
    "agent-busy" -> text("channelName")?.let { "The agent is busy in $it" } ?: "The agent is busy elsewhere"
    "agent-working" -> "The agent is finishing something else"
    "resource" -> if (text("resource") == "folder") "Waiting for the folder ${text("folderName").orEmpty()}" else "Waiting for the browser"
    "queue-held" -> threadHolds[text("hold")] ?: "Held in the queue"
    "service-silent" -> "No answer from ${text("service").orEmpty()} yet"
    else -> "Waiting"
}

/** [action] is stop, resume or cancel. */
internal suspend fun IntegrationSession.channelTask(channel: String, task: String, action: String) {
    require(action in setOf("stop", "resume", "cancel"))
    call(channelCommand, buildJsonObject {
        put("type", action)
        put("operationId", operationId())
        put("channelId", segment(channel))
        put("taskId", segment(task))
        put("recipientAgentId", JsonNull)
    })
}
