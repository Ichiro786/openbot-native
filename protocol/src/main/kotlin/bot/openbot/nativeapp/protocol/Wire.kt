package bot.openbot.nativeapp.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.net.URLEncoder

fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.let { it.intOrNull ?: it.doubleOrNull?.toInt() }
fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.let { it.longOrNull ?: it.doubleOrNull?.toLong() }
fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray

@Serializable
data class ModelSelection(val instanceId: String? = null, val model: String? = null, val effort: String? = null, val variant: String? = null)

@Serializable
data class Attachment(val kind: String, val path: String, val mime: String = "", val name: String? = null, val bytes: Long? = null, val durationMs: Long? = null, val text: String? = null)

/** SecretRequestCardData (shared/wire.ts). */
data class SecretCard(
    val target: String,
    val label: String,
    val description: String,
    val placeholder: String,
    val helpUrl: String,
    val delivery: String?,
    val site: String?,
    val address: String?,
    val reason: String?,
    val requestKey: String,
    val kept: String?,
    val provided: Boolean,
    val dismissed: Boolean,
    val superseded: Boolean,
    val resumed: Boolean,
    val stopped: Boolean,
    val error: String?,
    val raw: JsonObject,
) {
    val isCustom get() = target == CUSTOM_TARGET

    companion object {
        const val CUSTOM_TARGET = "custom"
        fun from(o: JsonObject): SecretCard? {
            val target = o.str("target") ?: return null
            return SecretCard(
                target = target,
                label = o.str("label").orEmpty(),
                description = o.str("description").orEmpty(),
                placeholder = o.str("placeholder").orEmpty(),
                helpUrl = o.str("helpUrl").orEmpty(),
                delivery = o.str("delivery"),
                site = o.str("site"),
                address = o.str("address"),
                reason = o.str("reason"),
                requestKey = o.str("requestKey").orEmpty(),
                kept = o.str("kept"),
                provided = o.bool("provided") == true,
                dismissed = o.bool("dismissed") == true,
                superseded = o.bool("superseded") == true,
                resumed = o.bool("resumed") == true,
                stopped = o.bool("stopped") == true,
                error = o.str("error"),
                raw = o,
            )
        }
    }
}

/** SignInRequestCardData (shared/wire.ts). */
data class SignInCard(
    val url: String,
    val site: String,
    val reason: String?,
    val place: String,
    val done: Boolean,
    val cancelled: Boolean,
    val superseded: Boolean,
    val savedLogin: String?,
    val resumed: Boolean,
    val stopped: Boolean,
    val answeredInChat: Boolean,
    val check: Boolean,
    val error: String?,
    val raw: JsonObject,
) {
    companion object {
        fun from(o: JsonObject): SignInCard? {
            val url = o.str("url") ?: return null
            return SignInCard(
                url = url,
                site = o.str("site").orEmpty(),
                reason = o.str("reason"),
                place = o.str("place") ?: "browser",
                done = o.bool("done") == true,
                cancelled = o.bool("cancelled") == true,
                superseded = o.bool("superseded") == true,
                savedLogin = o.str("savedLogin"),
                resumed = o.bool("resumed") == true,
                stopped = o.bool("stopped") == true,
                answeredInChat = o.bool("answeredInChat") == true,
                check = o.bool("check") == true,
                error = o.str("error"),
                raw = o,
            )
        }
    }
}

/** ConnectorCardData (shared/connector-card.ts). */
data class ConnectorCard(
    val source: String,
    val slug: String,
    val label: String,
    val description: String,
    val status: String,
    val resumeKey: String,
    val alias: String?,
    val error: String?,
    val dismissed: Boolean,
    val superseded: Boolean,
    val resumed: Boolean,
    val stopped: Boolean,
    val raw: JsonObject,
) {
    val isMcp get() = source == "mcp"

    companion object {
        fun from(o: JsonObject): ConnectorCard? {
            val slug = o.str("slug") ?: return null
            return ConnectorCard(
                source = o.str("source") ?: "composio",
                slug = slug,
                label = o.str("label") ?: slug,
                description = o.str("description").orEmpty(),
                status = o.str("status") ?: "required",
                resumeKey = o.str("resumeKey").orEmpty(),
                alias = o.str("alias"),
                error = o.str("error"),
                dismissed = o.bool("dismissed") == true,
                superseded = o.bool("superseded") == true,
                resumed = o.bool("resumed") == true,
                stopped = o.bool("stopped") == true,
                raw = o,
            )
        }
    }
}

/** WidgetSettled (shared/widget.ts). */
data class WidgetSettled(val ref: String, val label: String, val tone: String, val at: Long) {
    companion object {
        fun from(o: JsonObject): WidgetSettled? {
            val ref = o.str("ref") ?: return null
            return WidgetSettled(ref, o.str("label").orEmpty(), o.str("tone") ?: "submit", o.long("at") ?: 0)
        }
    }
}

/** WidgetPayload (shared/widget.ts). */
data class WidgetCard(
    val rev: Int,
    val root: JsonObject,
    val settled: WidgetSettled?,
    val raw: JsonObject,
) {
    companion object {
        fun from(o: JsonObject): WidgetCard? {
            val root = o.obj("root") ?: return null
            return WidgetCard(
                rev = o.int("rev") ?: 1,
                root = root,
                settled = o.obj("settled")?.let(WidgetSettled::from),
                raw = o,
            )
        }
    }
}

/** Structured error details for terminal failed-reply rows (shared/wire.ts tool error rows). */
data class FailedReplyInfo(
    val title: String,
    val detail: String,
    val errorRef: String?,
    val signIn: Boolean,
    val pickModel: Boolean,
    val resetsAt: Long?,
    val retryAt: Long?,
    val reason: String? = null,
    val verifyUrl: String? = null,
)

/** A transcript row (shared/wire.ts WireMessage). Card, tool and widget data stay as JSON: each kind reads its own. */
data class Message(
    val id: String,
    val role: String,
    val kind: String,
    val at: Long,
    val text: String,
    val parentId: String?,
    val sendId: String?,
    val from: String?,
    val tool: JsonObject?,
    val card: JsonObject?,
    val attachments: List<Attachment>,
    val raw: JsonObject,
) {
    val isUser get() = role == "user"
    val replyToId: String? get() = raw.str("replyToId")?.takeIf { it.isNotEmpty() }
    val mentions: List<String> get() = raw.arr("mentions")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
    val refs: List<MessageRef> get() = raw.arr("refs")?.mapNotNull { (it as? JsonObject)?.let(MessageRef::from) }.orEmpty()
    val secret: SecretCard? get() = raw.obj("secret")?.let(SecretCard::from)
    val signIn: SignInCard? get() = raw.obj("signIn")?.let(SignInCard::from)
    val connector: ConnectorCard? get() = raw.obj("connector")?.let(ConnectorCard::from)
    val widget: WidgetCard? get() = raw.obj("widget")?.let(WidgetCard::from)
    val artifact: ChatArtifactCard? get() = raw.obj("artifact")?.let(ChatArtifactCard::from)
    val document: ChatDocumentCard? get() = raw.obj("document")?.let(ChatDocumentCard::from)
    /** An app row (kind "app"): bot HTML or an MCP server's UI, drawn in a sandboxed frame; [text] is its fallback. */
    /** A `digest` row's turn summary; the row itself stays hidden and the summary shows under the reply it covers. */
    val digest: TurnDigest? get() = if (kind == "digest") raw.obj("digest")?.let(TurnDigest::from) else null
    val compaction: CompactionInfo? get() = if (kind == "compaction") raw.obj("compaction")?.let(CompactionInfo::from) else null
    val turnId: String? get() = raw.str("turnId")?.takeIf { it.isNotEmpty() }
    val app: AppPayload? get() = if (kind == "app") raw.obj("app")?.let(AppPayload::from) else null

    val failedReply: FailedReplyInfo? get() {
        val t = tool
        val isTerminalError = kind == "error" || (t != null && t.bool("ok") == false && t.bool("terminal") == true)
        if (!isTerminalError) return null
        val hold = t?.obj("limitHold")
        val reason = t?.str("reason")
        val verifyUrl = t?.str("verifyUrl")
        val summary = t?.str("summary")?.takeIf { it.isNotBlank() }
        val detail = text.takeIf { it.isNotBlank() } ?: summary ?: "The reply couldn't finish."
        val title = when {
            hold != null -> "Usage limit reached"
            reason == "account_check" -> "Account verification needed"
            t?.bool("signIn") == true -> "Sign in required"
            t?.bool("pickModel") == true -> "Model unavailable"
            else -> summary?.takeIf { it != detail } ?: "Reply failed"
        }
        return FailedReplyInfo(
            title = title,
            detail = detail,
            errorRef = t?.str("errorRef"),
            signIn = t?.bool("signIn") == true,
            pickModel = t?.bool("pickModel") == true,
            resetsAt = hold?.long("resetsAt"),
            retryAt = hold?.long("retryAt"),
            reason = reason,
            verifyUrl = verifyUrl,
        )
    }

    val isRichCard: Boolean get() = card != null || secret != null || signIn != null || connector != null || widget != null || app != null || artifact != null || document != null || failedReply != null

    val reactions: List<Reaction> get() = raw.arr("reactions")?.mapNotNull { (it as? JsonObject)?.let(Reaction::from) }.orEmpty()

    /** The person's own reactions; a bot's reactor key starts with `bot:` (shared/reactions.ts). */
    val mine: Set<String> get() = reactions.filter { it.by == "user" }.mapTo(HashSet()) { it.emoji }
    val hidden get() = raw.bool("quietRun") == true || raw.bool("autoSummary") == true || kind == "digest" || raw.obj("routineStart") != null || (kind == "compaction" && compaction?.shown != true)

    companion object {
        fun from(o: JsonObject): Message? {
            val id = o.str("id") ?: return null
            return Message(
                id = id,
                role = o.str("role") ?: "bot",
                kind = o.str("kind") ?: "text",
                at = o.long("at") ?: 0,
                text = o.str("text").orEmpty(),
                parentId = o.str("parentId"),
                sendId = o.str("sendId"),
                from = o.str("from") ?: o.obj("from")?.str("botId"),
                tool = o.obj("tool"),
                card = o.obj("card"),
                attachments = o.arr("attachments")?.mapNotNull { runCatching { WireJson.decodeFromJsonElement(Attachment.serializer(), it) }.getOrNull() }.orEmpty(),
                raw = o,
            )
        }
    }
}

data class CompactionInfo(
    val by: String?,
    val fresh: String?,
    val awayHours: Double?,
    val firstKeptId: String?,
) {
    val timeBasedFreshStart: Boolean get() = by == "harness" && (awayHours != null || fresh != null)
    val shown: Boolean get() = by == "person" || timeBasedFreshStart

    companion object {
        fun from(o: JsonObject) = CompactionInfo(
            by = o.str("by"),
            fresh = o.str("fresh")?.takeIf { it.isNotBlank() },
            awayHours = o.double("awayHours"),
            firstKeptId = o.str("firstKeptId"),
        )
    }
}

data class Reaction(val emoji: String, val by: String, val name: String?) {
    companion object {
        /** Every reaction a client offers and the server accepts, in the order clients show them (shared/reactions.ts). */
        val ALL = listOf("👍", "👎", "❤️", "😂", "🎉", "👀")
        fun from(o: JsonObject): Reaction? {
            val emoji = o.str("emoji") ?: return null
            return Reaction(emoji, o.str("by").orEmpty(), o.str("name"))
        }
    }
}

/** Reactions grouped for display: each emoji once, with its count and whether the person is among them. */
fun List<Reaction>.tally(): List<Triple<String, Int, Boolean>> =
    groupBy { it.emoji }.map { (emoji, list) -> Triple(emoji, list.size, list.any { it.by == "user" }) }

data class Task(
    val threadId: String,
    val title: String,
    val createdAt: Long,
    val updatedAt: Long,
    val unread: Boolean,
    val busy: Boolean,
    val activity: String?,
    val pinned: Boolean,
    val archived: Boolean,
    val hidden: Boolean,
) {
    companion object {
        fun from(o: JsonObject): Task? {
            val threadId = o.str("threadId") ?: return null
            val created = o.long("createdAt") ?: 0
            return Task(
                threadId, o.str("title").orEmpty(), created, o.long("updatedAt") ?: o.long("lastThreadOrderAt") ?: created,
                o.bool("unread") == true, o.bool("busy") == true, o.str("activity"), o.bool("pinned") == true,
                o.long("archivedAt") != null, o.str("routineRunId") != null || o.bool("botApi") == true || o.bool("background") == true,
            )
        }
    }
}

data class Bot(
    val id: String,
    val name: String,
    val title: String,
    val description: String,
    val color: String,
    val body: String?,
    val avatarUrl: String?,
    val threadId: String,
    val unread: Boolean,
    val pinned: Boolean,
    val hidden: Boolean,
    val notifications: Boolean,
    val section: String?,
    val model: ModelSelection?,
    val approvalMode: String?,
    val tasks: List<Task>,
    val messages: List<Message>?,
    val hasMore: Boolean,
    val raw: JsonObject,
) {
    val task get() = tasks.firstOrNull { it.threadId == threadId }
    val busy get() = task?.busy == true || task?.activity == "working"
    val waitingOnYou get() = task?.activity == "waiting-on-you"
    val updatedAt get() = tasks.maxOfOrNull { it.updatedAt } ?: (raw.long("createdAt") ?: 0)
    val pinnedMessageId get() = raw.str("pinnedMessageId")?.takeIf { it.isNotEmpty() }
    val chiefOfStaff get() = raw.bool("chiefOfStaff") == true
    val defaultBot get() = raw.bool("defaultBot") == true

    /** `computer`: auto, browser, vm, off and the like; `browser`: false when the bot has no browser at all. */
    val computer get() = raw.str("computer") ?: "auto"
    val vpsAlias get() = raw.str("vpsAlias")?.takeIf { it.isNotBlank() }
    val hasBrowser get() = raw.bool("browser") != false
    /** Which of a paired phone's apps this bot may use (capability → read | write); null: every app the phone offers. */
    val phoneApps: Map<String, String>? get() = raw.obj("phoneApps")?.mapNotNull { (k, v) -> (v as? kotlinx.serialization.json.JsonPrimitive)?.content?.let { k to it } }?.toMap()

    companion object {
        fun from(o: JsonObject, previous: Bot? = null): Bot? {
            val id = o.str("id") ?: return null
            val messages = o.arr("messages")?.mapNotNull { (it as? JsonObject)?.let(Message::from) }
            return Bot(
                id = id,
                name = o.str("name").orEmpty(),
                title = o.str("title").orEmpty(),
                description = o.str("description").orEmpty(),
                color = o.str("color") ?: "blue",
                body = o.str("mascotBody"),
                avatarUrl = o.str("avatarUrl"),
                threadId = o.str("threadId").orEmpty(),
                unread = o.bool("unread") == true,
                pinned = o.bool("pinned") == true,
                hidden = o.bool("hidden") == true,
                notifications = o.bool("notifications") != false,
                section = o.str("section"),
                model = o.obj("modelSelection")?.let { runCatching { WireJson.decodeFromJsonElement(ModelSelection.serializer(), it) }.getOrNull() },
                approvalMode = o.str("approvalMode"),
                tasks = o.arr("tasks")?.mapNotNull { (it as? JsonObject)?.let(Task::from) } ?: previous?.tasks.orEmpty(),
                messages = messages ?: previous?.messages,
                hasMore = o.bool("hasMore") ?: previous?.hasMore ?: false,
                raw = o,
            )
        }
    }
}

data class Room(
    val id: String,
    val name: String,
    val threadId: String,
    val memberIds: List<String>,
    val unread: Boolean,
    val working: Boolean,
    val section: String?,
    val createdAt: Long,
    val messages: List<Message>?,
    val raw: JsonObject,
    val hasMore: Boolean = false,
) {
    companion object {
        fun from(o: JsonObject, previous: Room? = null): Room? {
            val id = o.str("id") ?: return null
            return Room(
                id, o.str("name").orEmpty(), o.str("threadId").orEmpty(),
                o.arr("memberIds")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                o.bool("unread") == true, o.bool("working") == true, o.str("section"), o.long("createdAt") ?: 0,
                o.arr("messages")?.mapNotNull { (it as? JsonObject)?.let(Message::from) } ?: previous?.messages,
                o,
                hasMore = o.bool("hasMore") ?: previous?.hasMore ?: false,
            )
        }
    }
}

val Room.pinnedMessageId get() = raw.str("pinnedMessageId")?.takeIf { it.isNotEmpty() }

data class ModelVariant(val id: String, val label: String, val description: String? = null) {
    companion object {
        fun from(o: JsonObject): ModelVariant? {
            val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return null
            return ModelVariant(id, o.str("label")?.takeIf { it.isNotBlank() } ?: id, o.str("description"))
        }
    }
}

data class ModelOption(
    val id: String,
    val label: String,
    val provider: String? = null,
    val efforts: List<String> = emptyList(),
    val variants: List<ModelVariant> = emptyList(),
    val orgBlocked: Boolean = false,
    val custom: Boolean = false,
)

/** An AI engine the workspace can run bots on (src/state/instance-info.ts), with the models it lists. */
data class Instance(
    val id: String,
    val name: String,
    val kind: String,
    val available: Boolean,
    val reason: String?,
    val defaultModel: String?,
    val models: List<ModelOption>,
    val efforts: List<String>,
    val providerId: String? = null,
    val authenticated: Boolean? = null,
    val freeFallback: Boolean = false,
    val accountEmail: String? = null,
    val accountOrg: String? = null,
    val accountMethod: String? = null,
    val billing: String? = null,
    val warningTitle: String? = null,
    val warningMessage: String? = null,
    val aiTestError: String? = null,
    val modelsProblem: String? = null,
    val modelsUnconfirmed: Boolean = false,
    val found: Boolean = false,
    val unknownDriver: Boolean = false,
    val effortByModel: Boolean = false,
    val modelVariants: Boolean = false,
) {
    val usableModels: List<ModelOption> get() = models.filter { !it.orgBlocked }

    val accountSubtitle: String?
        get() = accountEmail?.takeIf { it.isNotBlank() }
            ?: accountOrg?.takeIf { it.isNotBlank() }
            ?: when (accountMethod) {
                "api-key" -> "API key"
                "login" -> "Signed in"
                else -> null
            }

    companion object {
        private fun strings(a: JsonArray?) = a?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        private fun variantsOf(a: JsonArray?) = a?.mapNotNull { (it as? JsonObject)?.let(ModelVariant::from) }.orEmpty()
        fun from(o: JsonObject): Instance? {
            val id = o.str("instanceId") ?: return null
            val models = o.obj("models")
            val snapshot = o.obj("snapshot")
            val account = snapshot?.obj("account")
            val warning = snapshot?.obj("warning")
            val caps = o.obj("capabilities")
            val problem = o.obj("modelsProblem")
            val state = snapshot?.str("state")
            return Instance(
                id = id,
                name = o.str("displayName") ?: id,
                kind = o.str("driverKind").orEmpty(),
                available = if (state != null) state == "available" else true,
                reason = snapshot?.str("reason"),
                defaultModel = models?.str("default"),
                models = models?.arr("options")?.mapNotNull { (it as? JsonObject)?.let { m ->
                    m.str("id")?.let { mid ->
                        ModelOption(
                            id = mid,
                            label = m.str("label") ?: mid,
                            provider = m.str("provider"),
                            efforts = strings(m.arr("effortLevels")),
                            variants = variantsOf(m.arr("variants")),
                            orgBlocked = m.bool("orgBlocked") == true,
                            custom = m.bool("custom") == true,
                        )
                    }
                } }.orEmpty(),
                efforts = strings(caps?.arr("effortLevels")),
                providerId = o.str("providerId"),
                authenticated = snapshot?.bool("authenticated"),
                freeFallback = snapshot?.bool("freeFallback") == true,
                accountEmail = account?.str("email"),
                accountOrg = account?.str("organization"),
                accountMethod = account?.str("method"),
                billing = snapshot?.str("billing"),
                warningTitle = warning?.str("title"),
                warningMessage = warning?.str("message"),
                aiTestError = o.str("aiTestError"),
                modelsProblem = problem?.str("message") ?: problem?.str("detail") ?: problem?.str("reason"),
                modelsUnconfirmed = o.bool("modelsUnconfirmed") == true,
                found = o.bool("found") == true,
                unknownDriver = o.bool("unknownDriver") == true,
                effortByModel = caps?.bool("effortByModel") == true,
                modelVariants = caps?.bool("modelVariants") == true,
            )
        }
    }
}

/** A skill the bot can use (server/routes/bot-skills.ts). */
data class Skill(val name: String, val description: String, val enabled: Boolean, val origin: String?) {
    companion object {
        fun from(o: JsonObject): Skill? = o.str("name")?.let { Skill(it, o.str("description").orEmpty(), o.bool("enabled") != false, o.str("origin")) }
    }
}

/** The bot's standing instructions, its soul (GET /api/bots/:id/soul). */
data class Soul(val text: String, val limit: Long?)

data class Snapshot(
    val bots: List<Bot>, val rooms: List<Room>, val sections: List<String>, val cursor: String?,
    val queued: Map<String, List<QueuedItem>> = emptyMap(), val control: Map<String, ComputerControlState> = emptyMap(),
) {
    /** As `GET /api/bots` answers, each conversation cut to its last [messages], for keeping on the phone. */
    fun toJson(messages: Int = 60): JsonObject = buildJsonObject {
        fun withMessages(raw: JsonObject, list: List<Message>?) = JsonObject(raw - "messages" + (list?.let { mapOf("messages" to JsonArray(it.takeLast(messages).map { m -> m.raw })) } ?: emptyMap()))
        put("bots", JsonArray(bots.map { withMessages(it.raw, it.messages) }))
        put("groups", JsonArray(rooms.map { withMessages(it.raw, it.messages) }))
        put("sections", JsonArray(sections.map(::JsonPrimitive)))
    }

    companion object {
        fun from(o: JsonObject): Snapshot {
            val bots = o.arr("bots")?.mapNotNull { (it as? JsonObject)?.let { b -> Bot.from(b) } }.orEmpty()
            val rooms = o.arr("groups")?.mapNotNull { (it as? JsonObject)?.let { g -> Room.from(g) } }.orEmpty()
            val sections = o.arr("sections")?.mapNotNull { s -> (s as? JsonPrimitive)?.contentOrNull ?: (s as? JsonObject)?.str("name") }.orEmpty()
            return Snapshot(bots, rooms, sections, o.str("cursor"), QueuedItem.parse(o.obj("botQueuedMessages")), ComputerControlState.parseAll(o.obj("computerControl")))
        }
    }
}

/** One frame of `/api/events` (shared/wire.ts ServerFrame); the kinds the phone acts on are typed, the rest kept raw. */
sealed interface Frame {
    data class Hello(val cursor: String?, val resumed: Boolean) : Frame
    data class BotChanged(val bot: JsonObject) : Frame
    data class BotDeleted(val botId: String) : Frame
    data class Order(val botIds: List<String>) : Frame
    data class RoomChanged(val room: JsonObject) : Frame
    data class RoomDeleted(val roomId: String) : Frame
    data class MessageAdded(val threadId: String, val message: Message, val patch: Boolean) : Frame
    data class Runtime(val threadId: String, val type: String, val streamKind: String?, val delta: String?, val event: JsonObject) : Frame {
        val turnId: String? get() = event.str("turnId")?.takeIf { it.isNotEmpty() }
        val messageId: String? get() = event.str("messageId")?.takeIf { it.isNotEmpty() }
        val instanceId: String? get() = event.str("instanceId")?.takeIf { it.isNotEmpty() }
        val model: String? get() = event.str("model")?.takeIf { it.isNotEmpty() }
        val activity: String? get() = event.str("activity")?.takeIf { it.isNotEmpty() }
        val toolName: String? get() = event.str("tool")?.takeIf { it.isNotEmpty() }
        val itemId: String? get() = event.str("itemId")?.takeIf { it.isNotEmpty() }
        val file: String? get() = event.str("file")?.takeIf { it.isNotEmpty() }
        val label: String? get() = event.str("label")?.takeIf { it.isNotEmpty() }
        val artifactDraft: ArtifactDraft? get() = event.obj("artifact")?.let(ArtifactDraft::from)
        fun variants(): List<ModelVariant> {
            val arr = event.obj("variants")?.arr("options") ?: event.arr("options") ?: return emptyList()
            return arr.mapNotNull { (it as? JsonObject)?.let(ModelVariant::from) }
        }
    }
    data class Notify(val notification: JsonObject) : Frame
    data class NotificationsRead(val threadId: String, val ids: List<String>) : Frame
    data class Sections(val sections: List<String>) : Frame
    /** The home is going to sleep; [byOwner] when its owner paused it. */
    data class PowerOff(val byOwner: Boolean) : Frame
    /** Every thread's pending steer-queue items, whole (`bot.queued`). */
    data class Queued(val queues: Map<String, List<QueuedItem>>) : Frame
    data class ComputerControl(val botId: String, val state: ComputerControlState) : Frame
    data class Other(val kind: String, val raw: JsonObject) : Frame

    companion object {
        fun parse(o: JsonObject): Frame? = when (val kind = o.str("kind")) {
            null -> null
            "hello" -> Hello(o.str("cursor"), o.bool("resumed") == true)
            "bot" -> o.obj("bot")?.let(::BotChanged)
            "bot.deleted" -> o.str("botId")?.let(::BotDeleted)
            "bots.order" -> Order(o.arr("botIds")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty())
            "group" -> o.obj("group")?.let(::RoomChanged)
            "group.deleted" -> o.str("groupId")?.let(::RoomDeleted)
            "message", "message.patch" -> {
                val message = o.obj("message")?.let(Message::from)
                val thread = o.str("threadId")
                if (message != null && thread != null) MessageAdded(thread, message, kind == "message.patch") else null
            }
            "runtime" -> o.obj("event")?.let { e -> Runtime(e.str("threadId").orEmpty(), e.str("type").orEmpty(), e.str("streamKind"), e.str("delta"), e) }
            "notify" -> o.obj("notification")?.let(::Notify)
            "notifications.read" -> o.str("threadId")?.let { tid ->
                NotificationsRead(tid, o.arr("ids")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty())
            }
            "power" -> if (o.str("state") == "sleeping") PowerOff(o.str("by") == "owner") else Other(kind, o)
            "bot.queued" -> Queued(QueuedItem.parse(o.obj("queues")))
            "computer-control" -> o.str("botId")?.let { ComputerControl(it, ComputerControlState.from(o)) } ?: Other(kind, o)
            "sections" -> Sections(o.arr("sections")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty())
            else -> Other(kind, o)
        }
    }
}

data class SearchHit(val botId: String?, val groupId: String?, val threadId: String?, val messageId: String?, val title: String, val snippet: String, val at: Long, val raw: JsonObject) {
    companion object {
        fun from(o: JsonObject) = SearchHit(
            o.str("botId"), o.str("groupId"), o.str("threadId"), o.str("messageId"),
            o.str("name") ?: o.str("title").orEmpty(),
            o.str("snippet") ?: o.str("text").orEmpty(), o.long("at") ?: 0, o,
        )
    }
}

/** Builds `openbot-native://open` URIs for notification taps, routing rooms via `group` and 1:1 chats via `bot`. */
object NotificationRoute {
    private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun buildOpenUri(botId: String?, roomId: String?, threadId: String?, environmentId: String? = null): String {
        val params = buildList {
            if (!environmentId.isNullOrBlank()) add("env=${enc(environmentId)}")
            if (!roomId.isNullOrBlank()) {
                add("group=${enc(roomId)}")
            } else if (!botId.isNullOrBlank()) {
                add("bot=${enc(botId)}")
            }
            if (!threadId.isNullOrBlank()) add("thread=${enc(threadId)}")
        }
        return if (params.isEmpty()) "openbot-native://open" else "openbot-native://open?${params.joinToString("&")}"
    }

    /** Grouping key so room banners stack together under their room rather than under individual bots. */
    fun stackKey(botId: String?, roomId: String?): String = when {
        !roomId.isNullOrBlank() -> "group:$roomId"
        !botId.isNullOrBlank() -> "bot:$botId"
        else -> "OpenBot:general"
    }
}

fun JsonElement?.asObject(): JsonObject? = this as? JsonObject
