package io.github.ichiro786.openbotnative.data.openbot

import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.serialization.json.*
import java.time.Instant
import bot.openbot.nativeapp.data.AgentAvatar

internal class Home(val bots: List<JsonObject>, val rooms: List<JsonObject>, val invalidRows: Int = 0)

internal val ServerState.awaitingHome: Boolean
    get() = SyncNames.AGENTS !in unavailable && (needsResync || SyncNames.AGENTS !in collections ||
                (SyncNames.CHANNELS !in collections && SyncNames.CHANNELS !in unavailable))

internal const val AGENT_COLORS = "agent-colors-v1"

internal fun JsonObject.agentColors() = rows("agents").associate { row ->
    val id = row.text("agentId") ?: row.string("botId")
    id to (row.string("color").takeIf(AgentAvatar.validColor::matches) ?: malformed())
}

internal fun JsonObject.avatar(custom: String? = null) = AgentAvatar(
    text("avatarSeed")?.takeIf(AgentAvatar.validSeed::matches) ?: string("id"),
    (get("avatarHue") as? JsonPrimitive)?.intOrNull?.takeIf { it in AgentAvatar.hues },
    custom ?: text("avatarColor")?.takeIf(AgentAvatar.validColor::matches),
)

internal val identifier = Regex("[A-Za-z0-9_-]{1,128}")
internal fun JsonObject?.objects(key: String) = (this?.get(key) as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
private fun String?.millis() = runCatching { Instant.parse(this).toEpochMilli() }.getOrDefault(0)
internal val ChatKey.thread get() = "${kind.name}:$id"

internal fun ServerState.metadata(key: ChatKey) =
    chats[key]?.meta ?: collections[key.metaName]?.get(SyncNames.SNAPSHOT)?.value as? JsonObject

internal fun ServerState.turn(id: String): String? {
    val meta = metadata(ChatKey(TargetKind.AGENT, id))
    if (meta != null && "activeTurnId" in meta) return meta.text("activeTurnId")
    return runtime.objects("activeTurns").find { it.text("botId") == id }?.text("turnId")
}

private val internalItems = setOf("commentary", "reasoning", "reasoning_text", "plan", "subagents",
    "tool", "tool_call", "tool_result", "command_execution")
private val narration = Regex(""":narration:\d+(?::aside)?$""")

internal fun JsonObject.visibleChatMessage(): Boolean = when (text("author")) {
    "user" -> true
    "agent", "assistant" -> when (text("itemType")) {
        "final_answer" -> true
        in internalItems -> false
        else -> text("id")?.let(narration::containsMatchIn) != true
    }
    else -> false
}

private fun LogState.messages(chat: ChatKey): List<JsonObject> = rows.values.sortedBy { it.order }.mapNotNull { row ->
    val outer = row.value as? JsonObject ?: return@mapNotNull null
    if (outer.text("id") != row.key) return@mapNotNull null
    val channel = chat.kind == TargetKind.CHANNEL
    if (channel && outer.text("channelId") != chat.id) return@mapNotNull null
    val author = outer["author"] as? JsonObject
    val message = if (channel) outer["message"] as? JsonObject ?: return@mapNotNull null else outer
    if (!message.visibleChatMessage()) return@mapNotNull null
    val text = message.text("text") ?: return@mapNotNull null
    buildJsonObject {
        put("id", row.key)
        if (channel) outer["sequence"]?.let { put("sequence", it) }
        put("role", if (message.text("author") == "user") "user" else "bot")
        put("text", text)
        putJsonArray("attachments") {
            for (file in message.objects("attachments")) {
                val id = file.text("id")?.takeIf(identifier::matches) ?: continue
                val name = file.text("name")?.take(255) ?: continue
                addJsonObject {
                    put("kind", "openbot")
                    put("path", id)
                    put("name", name)
                    file.text("mimeType")?.let { put("mime", it) }
                    file["size"]?.let { put("bytes", it) }
                }
            }
        }
        put("at", message.text("createdAt").millis())
        put("sendId", message.text("clientMessageId"))
        putJsonArray("reactions") {
            val reactions = message.objects("reactions")
            for (reaction in reactions) {
                val actor = reaction["actor"] as? JsonObject ?: continue
                val emoji = reaction.text("emoji") ?: continue
                addJsonObject {
                    put("emoji", emoji)
                    put("by", if (actor.text("kind") == "user") "user" else "bot")
                }
            }
            if (reactions.isEmpty()) message.text("reaction")?.let { emoji ->
                addJsonObject { put("emoji", emoji); put("by", "user") }
            }
        }
        put("replyToId", message.text("replyToMessageId"))
        put("turnId", message.text("turnId"))
        put("from", if (channel) author?.text("id") else message.text("senderBotId"))
    }
}

private fun approvalCard(request: JsonObject, canApprove: Boolean): JsonObject? {
    val id = request["requestId"] as? JsonPrimitive ?: return null
    if (!id.isString && id.longOrNull == null) return null
    val kind = request.text("kind") ?: return null
    val complete = canApprove && request["truncated"] == JsonPrimitive(false) && kind == "command" &&
        !request.text("command").isNullOrBlank() && request["permissions"] == JsonNull
    return buildJsonObject {
        put("id", "approval:$id")
        put("kind", "card")
        putJsonObject("card") {
            put("requestId", id)
            put("requestType", "permission")
            put("title", "Approval requested · $kind")
            put("subtitle", listOfNotNull(request.text("command"), request.text("cwd"), request.text("reason"),
                if (complete) null else "Open on the host to review and allow.").joinToString("\n"))
            putJsonArray("options") {
                if (complete) add("Allow once")
                add("Deny")
            }
        }
    }
}

// Project only fields the inherited renderers need. Never pass host-supplied Dusk card or HTML fields through.
internal fun ServerState.home(canApprove: Boolean = false): Home {
    val pins = (collections[SyncNames.PINS]?.get(SyncNames.SNAPSHOT)?.value as? JsonObject).objects("items")
        .map { it.text("kind") to it.text("id") }.toSet()
    val hidden = (collections[SyncNames.HIDDEN]?.get(SyncNames.SNAPSHOT)?.value as? JsonObject)
        .objects("agents").mapNotNull { it.text("agentId") }.toSet()
    val approvals = runtime.objects("pendingApprovals").groupBy { it.text("botId") }
    var invalidRows = 0
    fun entries(name: String, kind: TargetKind) = collections[name].orEmpty().values.mapNotNull { row ->
        val item = row.value as? JsonObject
        val id = row.key
        if (item?.get("archived") == JsonPrimitive(true)) return@mapNotNull null
        val label = item?.text("name")
        if (item == null || !identifier.matches(id) || item.text("id") != id || label == null) {
            invalidRows++
            return@mapNotNull null
        }
        val chat = ChatKey(kind, id)
        val log = chats[chat]?.takeUnless { chat.metaName in unavailable || chat.logName in unavailable }
        val agent = kind == TargetKind.AGENT
        buildJsonObject {
            put("id", id)
            put("name", label)
            if (agent) {
                val avatar = item.avatar(colors[id])
                put("mascotBody", avatar.body)
                put("color", avatar.hex)
                item.text("model")?.let { model ->
                    putJsonObject("modelSelection") {
                        put("instanceId", item.text("provider"))
                        put("model", model)
                        put("effort", item.text("reasoningEffort"))
                    }
                }
            }
            put("threadId", chat.thread)
            put("title", item.text("title"))
            put("description", item.text("description"))
            put("preview", item.text("preview"))
            if (agent) {
                put("appearanceSeed", item.text("avatarSeed"))
                item["avatarHue"]?.let { put("appearanceHue", it) }
                put("appearanceColor", colors[id])
            }
            put("createdAt", (item.text("updatedAt") ?: item.text("createdAt")).millis())
            put("hidden", agent && id in hidden || item.text("hiddenAt") != null)
            put("pinned", if (agent) ("bot" to id) in pins || ("agent" to id) in pins else ("channel" to id) in pins)
            val read = if (agent) collections[SyncNames.READS]?.get(id)?.value as? JsonObject else null
            put("unread", (((read ?: item)["unreadCount"] as? JsonPrimitive)?.intOrNull ?: 0) > 0)
            put("working", ((item["activeTasks"] as? JsonPrimitive)?.intOrNull ?: 0) > 0)
            putJsonArray("memberIds") {
                item.objects("members").forEach { member -> (member.text("agentId") ?: member.text("botId"))?.let { add(it) } }
            }
            put("hasMore", log?.olderCursor != null)
            if (log != null) putJsonArray("messages") {
                log.messages(chat).forEach { add(it) }
                if (agent) approvals[id].orEmpty().mapNotNull { approvalCard(it, canApprove) }.forEach { add(it) }
            }
        }
    }
    return Home(entries(SyncNames.AGENTS, TargetKind.AGENT), entries(SyncNames.CHANNELS, TargetKind.CHANNEL), invalidRows)
}
