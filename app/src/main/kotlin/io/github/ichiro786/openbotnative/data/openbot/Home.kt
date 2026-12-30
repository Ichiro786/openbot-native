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
internal fun String?.millis() = runCatching { Instant.parse(this).toEpochMilli() }.getOrDefault(0)
internal val ChatKey.thread get() = "${kind.name}:$id"

internal fun ServerState.metadata(key: ChatKey) =
    chats[key]?.meta ?: collections[key.metaName]?.get(SyncNames.SNAPSHOT)?.value as? JsonObject

internal fun turnWorking(status: String?, waiting: Boolean) = !waiting &&
    status !in setOf("completed", "cancelled", "canceled", "failed", "stopped", "expired", "finished", "done", "error")

internal fun ServerState.working(id: String): Boolean {
    val turn = turn(id) ?: return false
    fun matches(row: JsonObject) = (row.text("agentId") ?: row.text("botId")) == id && row.text("turnId") == turn
    if (runtime.objects("failedTurns").any(::matches) ||
        runtime.objects("work").any { matches(it) && it.text("status") == "failed" }) return false
    val chat = ChatKey(TargetKind.AGENT, id)
    val finished = chats[chat]?.rows?.values?.any { row ->
        val message = row.value as? JsonObject ?: return@any false
        message.text("turnId") == turn && message.text("author") in setOf("assistant", "agent") &&
            message.text("itemType") == "final_answer" && message.text("status") != "streaming"
    } == true
    if (finished) return false
    val active = runtime.objects("activeTurns").firstOrNull(::matches)
    val waiting = listOf("pendingPrompts", "pendingApprovals", "pendingBrowserTakeovers").any { key ->
        runtime.objects(key).any(::matches)
    }
    return turnWorking(active?.text("status"), waiting)
}

internal fun ServerState.turn(id: String): String? {
    // The runtime snapshot is authoritative when present: conversation meta can lag
    // behind at turn end, which left chats and live notifications stuck on Working.
    if (runtime != null) return runtime.objects("activeTurns")
        .find { (it.text("agentId") ?: it.text("botId")) == id }?.text("turnId")
    val meta = metadata(ChatKey(TargetKind.AGENT, id))
    return if (meta != null && "activeTurnId" in meta) meta.text("activeTurnId") else null
}

private val internalItems = setOf("commentary", "reasoning", "reasoning_text", "plan", "subagents",
    "tool", "tool_call", "tool_result", "command_execution", "question_prompt")
private val narration = Regex(""":(?:narration:\d+(?::aside)?|assistant:\d+|text:\d+)$""")

internal fun JsonObject.visibleChatMessage(): Boolean = when (text("author")) {
    "user" -> true
    "agent", "assistant" -> when (text("itemType")) {
        "final_answer" -> true
        in internalItems -> false
        else -> text("id")?.let(narration::containsMatchIn) != true
    }
    else -> false
}

private val signInMarker = Regex("mcp-sign-in:([A-Za-z0-9_-]{1,116})")

private val appMarker = Regex("marketplace-suggestion:([a-z0-9][a-z0-9-]{0,62})")

internal fun JsonObject.connectionCard(): JsonObject? {
    if (text("author") != "system" || text("source") != "system" || text("status") != "completed") return null
    val item = text("itemType") ?: return null
    val server = signInMarker.matchEntire(item)?.groupValues?.get(1)
    val app = appMarker.matchEntire(item)?.groupValues?.get(1)
    return when {
        server != null -> buildJsonObject { put("kind", "mcp-sign-in"); put("mcpServerId", server) }
        app != null -> buildJsonObject { put("kind", "marketplace-suggestion"); put("appId", app) }
        else -> null
    }
}

internal fun LogState.messages(chat: ChatKey, active: String?, pending: List<JsonObject>,
    live: MutableMap<String, JsonObject>?): List<JsonObject> {
    val ordered = rows.values.sortedBy { it.order }
    val traces = ordered.mapNotNull { row ->
        val value = row.value as? JsonObject ?: return@mapNotNull null
        if (value.text("id") != row.key || value.text("author") !in setOf("agent", "assistant") ||
            value["trace"] !is JsonObject) return@mapNotNull null
        (value.text("turnId") ?: row.key) to row.key
    }.toMap()
    val surfaces = SurfaceStream()
    val cards = mutableMapOf<String, Int>()
    val retired = mutableSetOf<Int>()
    val seenPrompts = HashSet<JsonPrimitive>()
    val newest = HashMap<String, String>()
    val learned = mutableListOf<Pair<Long, String>>()
    if (chat.kind == TargetKind.AGENT) ordered.forEachIndexed { at, row ->
        val value = row.value as? JsonObject ?: return@forEachIndexed
        eventKey(value)?.let { newest[it] = row.key }
        value.text("itemType")?.takeIf { it.startsWith("skill-event:") }?.let { learned += at.toLong() to it }
    }
    return buildList {
        for ((position, row) in ordered.withIndex()) {
            val outer = row.value as? JsonObject ?: continue
            if (outer.text("id") != row.key) continue
            if (chat.kind == TargetKind.AGENT) {
                val turn = outer.text("turnId")
                if (traces[turn ?: row.key] == row.key) addAll(outer.toolSteps(row.key, turn != null && turn == active))
                if (eventKey(outer)?.let { newest[it] != row.key } == true) continue
                val connection = outer.connectionCard() ?: outer.memoryReceipt() ?: outer.workCard() ?: outer.eventCard()?.let { card ->
                    if (card.text("kind") != "skill-suggestion") return@let card
                    val skill = outer.text("itemType")!!.substringAfter("update:", "")
                    val kept = learned.any { (at, item) -> at > position && if (skill.isEmpty()) item.startsWith("skill-event:created:") else ":$skill:" in item }
                    JsonObject(card + ("saved" to JsonPrimitive(kept)))
                }
                if (connection != null) {
                    add(promptRow(row.key, turn, outer.text("createdAt").millis(), connection))
                    continue
                }
                val prompt = (outer["questionPrompt"] as? JsonObject)
                    ?.takeIf { outer.text("author") in setOf("agent", "assistant", "system") }
                val block = outer["uiBlock"] as? JsonObject
                val events = outer.surfaceEvents()?.takeIf {
                    outer.text("author") in setOf("assistant", "agent", "system") &&
                        (prompt != null || outer.visibleChatMessage() || outer.text("itemType") == "custom") &&
                        !TeamPrompt.isProtected(prompt, block)
                }
                val surface = events?.let(surfaces::apply)
                val changed = if (events != null) surfaces.changed else null
                if (changed != null) cards.remove(changed)?.let(retired::add)
                if (prompt == null && surface != null && changed != null) {
                    cards[changed] = size
                    val card = buildJsonObject { put("kind", "a2ui"); put("surface", surface) }
                    add(promptRow("surface:${row.key}", turn, outer.text("createdAt").millis(), card))
                }
                if (prompt != null) {
                    val id = (prompt["requestId"] as? JsonPrimitive)?.also(seenPrompts::add)
                    // Host pendingPrompts is the live set; its turnId may not match the
                    // message row's turnId, so do not require both to agree.
                    val isActive = (turn != null && turn == active) ||
                        pending.any { it["requestId"] == id }
                    TeamPrompt.project(prompt, block, isActive, surface)?.let { card ->
                        add(promptRow(row.key, turn, outer.text("createdAt").millis(), card))
                    }
                    continue
                }
            }
            if (live != null && active != null && outer.text("turnId") == active &&
                outer.text("status") == "streaming" && outer.text("author") != "user" &&
                outer.visibleChatMessage() && outer.text("text") != null) {
                live[chat.thread] = outer
                continue
            }
            row.message(chat)?.let(::add)
        }
        for (request in pending) {
            val id = request["requestId"] as? JsonPrimitive ?: continue
            if (id in seenPrompts || active == null || request.text("turnId") != active) continue
            val prompt = JsonObject(request + ("resolution" to JsonNull))
            // Runtime snapshots omit the UI block's action constraints and full preview.
            TeamPrompt.project(prompt, null, false)?.let {
                add(promptRow("prompt:${request.text("turnId")}:${id.content}", request.text("turnId"), 0, it))
            }
        }
    }.filterIndexed { index, _ -> index !in retired }
}

private fun promptRow(id: String, turn: String?, time: Long, card: JsonObject) = buildJsonObject {
    put("id", id)
    put("role", "bot")
    put("turnId", turn)
    put("at", time)
    put("card", card)
}

private fun LogRow.message(chat: ChatKey): JsonObject? {
    val row = this
    val outer = row.value as? JsonObject ?: return null
    val channel = chat.kind == TargetKind.CHANNEL
    if (channel && outer.text("channelId") != chat.id) return null
    val author = outer["author"] as? JsonObject
    val message = if (channel) outer["message"] as? JsonObject ?: return null else outer
    if (!message.visibleChatMessage()) return null
    val text = message.text("text")?.let(::readTags) ?: return null
    return buildJsonObject {
        put("id", row.key)
        if (channel) outer["sequence"]?.let { put("sequence", it) }
        put("role", if (message.text("author") == "user") "user" else "bot")
        put("text", text)
        putJsonArray("attachments") {
            for (file in message.objects("attachments") + message.objects("moreAttachments")) {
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
        if (!channel && message.text("author") == "user") {
            val delivery = message["delivery"] as? JsonObject
            if (delivery?.text("status") == "cancelled") put("cancelledDelivery", true)
            if (delivery?.text("status") == "queued") {
                delivery.text("id")?.takeIf { it.length in 1..128 }?.let { put("queuedDelivery", it) }
                (delivery["position"] as? JsonPrimitive)?.intOrNull?.let { put("queuePosition", it) }
            }
        }
        putJsonArray("reactions") {
            val reactions = message.objects("reactions")
            val seen = HashSet<String>()
            for (reaction in reactions) {
                val actor = reaction["actor"] as? JsonObject ?: continue
                val emoji = reaction.text("emoji") ?: continue
                val by = if (actor.text("kind") == "user") "user"
                    else actor.text("agentId")?.let { "bot:$it" } ?: "bot"
                if (!seen.add("$by\u0000$emoji")) continue
                addJsonObject {
                    put("emoji", emoji)
                    put("by", by)
                    actor.text("name")?.let { put("name", it) }
                    reaction.text("updatedAt")?.millis()?.takeIf { it > 0 }?.let { put("at", it) }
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

internal fun approvalDetails(request: JsonObject): String? {
    if (request["truncated"] != JsonPrimitive(false)) return null
    val permissions = request["permissions"]
    val details = mutableListOf<String>()
    for ((key, label) in mapOf("command" to "Command", "cwd" to "Directory", "grantRoot" to "Grant root", "reason" to "Reason")) {
        request.text(key)?.let { details += "$label · $it" }
    }
    when (request.text("kind")) {
        "command" -> if (request.text("command").isNullOrBlank()) return null
        "file-change" -> if (request["grantRoot"] == JsonNull) details += "Files · Agent workspace"
            else if (request.text("grantRoot").isNullOrBlank()) return null
        // A request for one app, tool, payment, report or skill has no folders or network to list. Its reason and text say it all.
        "permissions" -> if (permissions !is JsonObject && request.text("reason").isNullOrBlank()) return null
        else -> return null
    }
    if (permissions != null && permissions != JsonNull) {
        if (permissions !is JsonObject || permissions.keys != setOf("fileSystem", "network")) return null
        val fs = permissions["fileSystem"] as? JsonObject ?: return null
        if (fs.keys != setOf("read", "write")) return null
        for (mode in listOf("read", "write")) {
            for (path in fs[mode] as? JsonArray ?: return null) {
                if (path !is JsonPrimitive || !path.isString || path.content.isBlank()) return null
                details += "$mode · ${path.content}"
            }
        }
        when (permissions["network"]) {
            JsonPrimitive(true) -> details += "Network access"
            JsonPrimitive(false) -> details += "No network access"
            else -> return null
        }
    }
    return details.joinToString("\n").takeIf { it.length in 1..150000 }
}

internal const val REQUEST_ALLOW = "Allow tool for this request"

private fun JsonObject.toolRequest(): Boolean {
    val reason = text("reason") ?: return false
    return text("kind") == "permissions" && (Regex("Use the .+ app: .+").matches(reason) ||
        Regex("Run the tool .+ of the MCP server .+[.]").matches(reason))
}

internal fun approvalAnswer(card: JsonObject, option: String): JsonObject {
    require(option in setOf("Deny", "Allow once", REQUEST_ALLOW) &&
        JsonPrimitive(option) in card.getValue("options").jsonArray)
    return buildJsonObject {
        put("requestId", card.getValue("requestId"))
        if (option == REQUEST_ALLOW) put("scope", "request")
        put("decision", if (option == "Deny") "decline" else "accept")
    }
}

internal fun approvalCard(request: JsonObject, canApprove: Boolean): JsonObject? {
    val id = request["requestId"] as? JsonPrimitive ?: return null
    if (id.isString && id.content.length !in 1..128 || !id.isString && id.longOrNull == null) return null
    val kind = request.text("kind") ?: return null
    val review = approvalDetails(request)
    val complete = canApprove && review != null
    return buildJsonObject {
        put("id", "approval:$id")
        put("kind", "card")
        putJsonObject("card") {
            put("requestId", id)
            put("requestType", "permission")
            if (request["truncated"] == JsonPrimitive(true)) put("partial", true)
            request.text("turnId")?.let { put("turnId", it) }
            request.text("threadId")?.let { put("threadId", it) }
            put("title", "Approval requested · $kind")
            putJsonObject("approval") {
                put("kind", kind)
                for (key in listOf("command", "cwd", "reason", "grantRoot")) request.text(key)?.take(100_000)?.let { put(key, it) }
                (request["permissions"] as? JsonObject)?.let { asked ->
                    put("network", asked["network"] == JsonPrimitive(true))
                    for (mode in listOf("read", "write")) put(mode, JsonArray(((asked["fileSystem"] as? JsonObject)?.get(mode) as? JsonArray).orEmpty()
                        .mapNotNull { (it as? JsonPrimitive)?.takeIf(JsonPrimitive::isString) }))
                }
            }
            put("subtitle", if (complete) review else listOfNotNull(request.text("command"), request.text("cwd"), request.text("reason"),
                "Open on the host to review and allow.").joinToString("\n"))
            putJsonArray("options") {
                if (complete) add("Allow once")
                if (complete && request.toolRequest()) add(REQUEST_ALLOW)
                add("Deny")
            }
        }
    }
}

// Project only fields the inherited renderers need. Never pass host-supplied OpenBot card or HTML fields through.
internal fun ServerState.home(canApprove: Boolean = false, live: MutableMap<String, JsonObject>? = null): Home {
    val pins = (collections[SyncNames.PINS]?.get(SyncNames.SNAPSHOT)?.value as? JsonObject).objects("items")
        .map { it.text("kind") to it.text("id") }.toSet()
    val hidden = (collections[SyncNames.HIDDEN]?.get(SyncNames.SNAPSHOT)?.value as? JsonObject)
        .objects("agents").mapNotNull { it.text("agentId") }.toSet()
    val approvals = runtime.objects("pendingApprovals").groupBy { it.text("agentId") ?: it.text("botId") }
    val prompts = runtime.objects("pendingPrompts").groupBy { it.text("agentId") ?: it.text("botId") }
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
                if (!approvals[id].isNullOrEmpty()) put("needsApproval", true)
                put("avatarUrl", item.text("avatarUrl"))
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
            if (!agent) for (key in listOf("icon", "imageUrl")) item[key]?.takeIf { it != JsonNull }?.let { put(key, it) }
            putJsonArray("memberIds") {
                item.objects("members").forEach { member -> (member.text("agentId") ?: member.text("botId"))?.let { add(it) } }
            }
            put("hasMore", log?.olderCursor != null)
            if (log != null) putJsonArray("messages") {
                log.messages(chat, if (agent) turn(id) else null, if (agent) prompts[id].orEmpty() else emptyList(),
                    live?.takeIf { agent && working(id) })
                    .forEach { add(it) }
                if (agent) approvals[id].orEmpty().mapNotNull { approvalCard(it, canApprove) }.forEach { add(it) }
            }
        }
    }
    return Home(entries(SyncNames.AGENTS, TargetKind.AGENT), entries(SyncNames.CHANNELS, TargetKind.CHANNEL), invalidRows)
}

internal fun queuedDeliveries(messages: List<bot.openbot.nativeapp.protocol.Message>, turn: String?) =
    messages.filter { it.isUser && it.raw["queuedDelivery"] != null }
        .sortedBy { (it.raw["queuePosition"] as? JsonPrimitive)?.intOrNull ?: Int.MAX_VALUE }
        .map { bot.openbot.nativeapp.protocol.QueuedItem(it.raw.string("queuedDelivery"), it.text, null, turn,
            it.attachments.map { file -> file.path }) }
