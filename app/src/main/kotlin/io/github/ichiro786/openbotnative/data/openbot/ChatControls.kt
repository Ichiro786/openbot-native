package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// Turn, queue and context controls: team-api-routes.ts, queue-edit-v1.ts, agent-queue-task-v1.ts, context-compact-v1.ts,
// chat-history-v1.ts, side-question-v1.ts and agent-thread-branches-v1.ts.
internal fun IntegrationSession.can(feature: String) = !offline && hostHas(feature, offered, absent)

internal fun IntegrationSession.needs(feature: String) { if (!can(feature)) throw RpcFailure.Unsupported() }

/** One request of a feature. The feature is named in it, so the host answers in full. */
internal suspend fun IntegrationSession.ask(feature: String, path: String, body: JsonObject = emptyBody, write: Boolean = false, wait: Long = 30_000): JsonElement {
    needs(feature)
    return callFor(Route("POST", "/v1/$path"), body, wait, feature).also { if (write) notifyChanged() }
}

internal suspend fun IntegrationSession.retryTurn(agent: String, turn: String, model: ModelChoice?) {
    needs("agent-turn-retry-v1")
    call(Route("POST", "/v1/agents/${segment(agent)}/retry-turn" + if (model == null) "" else "/model"), buildJsonObject {
        put("turnId", segment(turn))
        if (model != null) putJsonObject("model") {
            model.validate()
            put("provider", model.provider)
            put("model", model.model)
            model.account?.let { put("providerAccountId", it) }
        }
    })
}

internal suspend fun IntegrationSession.reorderQueue(agent: String, deliveries: List<String>) {
    require(deliveries.size in 1..100 && deliveries.distinct().size == deliveries.size)
    call(Route("POST", "/v1/agents/${segment(agent)}/queue/reorder"), buildJsonObject {
        put("deliveryIds", JsonArray(deliveries.map { JsonPrimitive(segment(it)) }))
    })
}

/** Holds a waiting message while it is edited, so that the agent can't start on the old text. */
internal class QueueEdit(private val peer: IntegrationSession, private val agent: String, private val delivery: String) {
    private val id = operationId()
    private suspend fun step(action: String, more: JsonObjectBuilder.() -> Unit = {}) {
        peer.needs("queue-edit-v1")
        peer.call(Route("POST", "/v1/agents/${segment(agent)}/queue/edit"), buildJsonObject {
            put("action", action)
            put("deliveryId", segment(delivery))
            put("editId", id)
            more()
        })
    }

    suspend fun begin() = step("begin")
    suspend fun cancel() = step("cancel")
    suspend fun save(text: String, keep: List<String>) {
        require(text.length <= 100_000 && (text.isNotBlank() || keep.isNotEmpty()))
        step("save") {
            put("text", text)
            put("keepAttachmentIds", JsonArray(keep.map(::JsonPrimitive)))
            putJsonArray("attachmentDraftIds") {}
        }
    }
}

/** Takes a message out of the queue and runs it in a thread of its own. Returns the thread. */
internal suspend fun IntegrationSession.runInThread(agent: String, delivery: String): String {
    needs("agent-queue-task-v1")
    return call(Route("POST", "/v1/agent-tasks/from-queued-message"), buildJsonObject {
        put("agentId", segment(agent))
        put("deliveryId", segment(delivery))
    }).obj().checked().string("id")
}

internal suspend fun IntegrationSession.compact(agent: String, task: String? = null) {
    needs("context-compact-v1")
    if (task == null) call(Route("POST", "/v1/agent-context/compact"), ref("agentId", agent))
    else call(Route("POST", "/v1/agent-context/compact-task"), buildJsonObject { put("agentId", segment(agent)); put("taskId", segment(task)) })
}

internal suspend fun IntegrationSession.clearChannelContext(channel: String) {
    needs("chat-history-v1")
    call(Route("POST", "/v1/channels/context/clear"), ref("channelId", channel))
}

/** Null when the host cannot tell. The button then stays, and the host decides. */
internal suspend fun IntegrationSession.canCompactChannel(channel: String): Boolean? {
    if (!can("channel-compact-availability-v1")) return null
    return call(Route("POST", "/v1/channels/context/compact-availability"), ref("channelId", channel)).obj().flag("available")
}

internal suspend fun IntegrationSession.compactChannel(channel: String) {
    needs("chat-history-v1")
    call(Route("POST", "/v1/channels/context/compact"), ref("channelId", channel))
}

internal data class SideAnswer(val question: String, val answer: String)

/** Asks an agent something without adding to its chat. [earlier] is what was asked before in this sitting. */
internal suspend fun IntegrationSession.askAside(agent: String, task: String?, question: String, earlier: List<SideAnswer>): String {
    needs("side-question-v1")
    require(question.isNotBlank() && question.length <= 100_000)
    return callFor(Route("POST", "/v1/side-questions/ask"), buildJsonObject {
        put("agentId", segment(agent))
        put("question", question.trim())
        putJsonArray("earlier") {
            earlier.takeLast(20).forEach { addJsonObject { put("question", it.question); put("answer", it.answer.take(32_000)) } }
        }
        if (task != null && can("side-question-threads-v1")) put("taskId", segment(task))
    }, 180_000).obj().string("answer")
}

/** Opens a new thread that knows the chat up to [message]. Returns the thread. */
internal suspend fun IntegrationSession.branchFrom(agent: String, task: String?, message: String): String {
    needs("agent-thread-branches-v1")
    return call(Route("POST", "/v1/agent-threads/branch"), buildJsonObject {
        put("agentId", segment(agent))
        put("taskId", task?.let(::segment))
        put("messageId", message)
        put("requestId", operationId())
    }).obj().checked().string("id")
}

// agent-background-work-v1.ts: stop what an agent left running after its answer.
internal suspend fun IntegrationSession.stopBackgroundWork(agent: String) {
    ask("agent-background-work-stop-v1", "agent-background-work/stop", ref("agentId", agent), true)
}

/** Every device drops a failed turn's card once one of them dismisses it. */
internal suspend fun IntegrationSession.acknowledgeFailure(agent: String, turn: String) {
    call(Route("POST", "/v1/agents/${segment(agent)}/failures/acknowledge"), buildJsonObject { put("turnId", segment(turn)) }, write = true)
}
