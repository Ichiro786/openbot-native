package io.github.ichiro786.openbotnative.protocol.openbot

import bot.openbot.nativeapp.protocol.openbot.ProtocolError
import bot.openbot.nativeapp.protocol.openbot.TeamFraming
import bot.openbot.nativeapp.protocol.openbot.string
import kotlinx.serialization.json.*

// packages/contracts/src/team-protocol/sync-v1.ts and webrtc-framing.ts
object SyncCodec {
    const val MAX_HAVE = 50_000
    private val hues = listOf(0, 30, 55, 100, 150, 185, 215, 245, 280, 320).map(::JsonPrimitive)
    private val avatarSeed = Regex("[a-z0-9:-]+")
    private val identifier = Regex("[A-Za-z0-9:_-]+")
    private val base = Regex("[a-z0-9][a-z0-9-]*(\\.[a-z0-9-]+)*")
    private val token = Regex("[A-Za-z0-9_-]+")
    private fun invalid(): Nothing = throw ProtocolError.InvalidSync()
    private fun JsonElement?.obj() = this as? JsonObject ?: invalid()
    private fun JsonElement?.text(max: Int) = string()?.takeIf { it.length in 1..max } ?: invalid()
    private fun JsonElement?.list() = (this as? JsonArray)?.takeIf { it.size <= 2000 } ?: invalid()
    private fun JsonObject.name(field: String): String {
        val name = get(field).text(193)
        val root = name.substringBefore(':')
        if (root.length > 64 || !base.matches(root)) invalid()
        if (':' in name) {
            val param = name.substringAfter(':')
            if (param.length > 128 || !token.matches(param)) invalid()
        }
        return name
    }
    private fun JsonObject.id() = get("id").text(64).takeIf(token::matches) ?: invalid()
    private fun JsonObject.flag(field: String) = when (get(field)) {
        JsonPrimitive(true) -> true
        JsonPrimitive(false) -> false
        else -> invalid()
    }
    private fun JsonObject.limit(): Int {
        val n = (get("limit") as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull ?: invalid()
        if (n !in 1.0..200.0 || n.toInt().toDouble() != n) invalid()
        return n.toInt()
    }
    private fun JsonObject.cursor(field: String) = get(field)?.takeUnless { it === JsonNull }?.text(1024)
    private fun JsonObject.deletes() = get("deletes").list().map { it.text(128) }
    private fun JsonObject.value(): JsonElement {
        val entity = get("value") ?: invalid()
        if (entity.toString().encodeToByteArray().size > 1024 * 1024) invalid()
        return entity
    }
    private fun JsonObject.rows() = get("rows").list().map {
        with(it.obj()) { LogRow(get("key").text(128), get("order").text(128), value()) }
    }
    private fun JsonObject.references() = get("references")?.list()?.map {
        with(it.obj()) { Reference(get("key").text(128), value()) }
    }

    internal fun client(element: JsonElement, initial: Boolean = false): ClientMessage = with(element.obj()) {
        val type = get("type").string() ?: invalid()
        if (initial && !type.startsWith("sync-")) invalid()
        fun member(field: String) = get(field).text(128).takeIf(identifier::matches) ?: invalid()
        when (type) {
            "team-typing" -> TeamTyping(if (get("botId") === JsonNull) null else member("botId"), flag("typing"))
            "team-direct-typing" -> DirectTyping(member("recipientMemberId"), flag("typing"))
            "workflow-spot" -> {
                fun optional(field: String) = if (get(field) === JsonNull) null else get(field).text(128)
                val id = optional("workflowId")
                val selected = optional("selected")
                val point = if (get("at") === JsonNull) null else get("at").obj()
                if (point != null) for (key in listOf("x", "y")) {
                    val n = point[key] as? JsonPrimitive ?: invalid()
                    if (n.isString || (n.doubleOrNull ?: invalid()) !in -1e7..1e7) invalid()
                }
                if (id == null) WorkflowSpot(null, null, null) else WorkflowSpot(id, point, selected)
            }
            "sync-subscribe" -> Subscribe(name("collection"), get("have").list().map {
                val pair = it.list()
                if (pair.size != 2) invalid()
                KeyVersion(pair[0].text(128), pair[1].text(32))
            }, if (get("more") == null || get("more") === JsonNull) false else flag("more"))
            "sync-unsubscribe" -> Unsubscribe(name("collection"))
            "sync-barrier" -> Barrier(id())
            "sync-log-subscribe" -> LogSubscribe(name("log"), cursor("after"), limit())
            "sync-log-older" -> Older(name("log"), id(), get("before").text(1024), limit())
            "runtime-snapshot-request" -> SnapshotRequest
            else -> invalid()
        }
    }

    internal fun server(element: JsonElement): ServerMessage {
        if (element !is JsonObject) return Other(element)
        return with(element) {
            when (get("type").string()) {
                "sync-barrier" -> Barrier(id())
                "sync-unavailable" -> Unavailable(name("collection"))
                "sync-changes" -> Changes(name("collection"), get("upserts").list().map {
                    with(it.obj()) { Upsert(get("key").text(128), get("version").text(32), value()) }
                }, deletes(), flag("synced"))
                "sync-log-changes" -> LogChanges(name("log"), rows(), deletes(), get("cursor").text(1024),
                    flag("reset"), cursor("olderCursor"), flag("synced"), references(), get("meta")?.let {
                        if (it.toString().encodeToByteArray().size > 1024 * 1024) invalid()
                        it.obj()
                    })
                "sync-log-page" -> Page(name("log"), id(), rows(), cursor("olderCursor"), flag("done"), references())
                "runtime-snapshot" -> RuntimeSnapshot(snapshot(get("snapshot").obj()))
                else -> Other(element)
            }
        }
    }

    // provider-aware-codec.ts isProviderAwareRuntimeSnapshot, used by the v8 adapter.
    private fun snapshot(value: JsonObject): JsonObject = with(value) {
        fun JsonElement?.bounded(max: Int) {
            if ((string()?.length ?: invalid()) > max) invalid()
        }
        fun JsonObject.records(key: String, max: Int, check: JsonObject.() -> Unit): Int {
            val items = get(key).list()
            if (items.size > max) invalid()
            items.forEach { it.obj().check() }
            return items.size
        }
        fun JsonObject.turn() {
            get("botId").text(128)
            get("threadId").text(128)
            get("turnId").text(128)
        }
        fun JsonObject.request() {
            turn()
            val id = get("requestId") as? JsonPrimitive ?: invalid()
            if (id.isString) id.text(128) else if (id.doubleOrNull == null) invalid()
        }

        records("bots", 500) {
            get("id").text(128)
            get("name").bounded(80)
            flag("notifications")
            get("preview").bounded(240)
            if (get("updatedAt") !== JsonNull) get("updatedAt").bounded(160)
            if (!avatarSeed.matches(get("avatarSeed").text(128))) invalid()
            if (get("avatarHue") !== JsonNull && get("avatarHue") !in hues) invalid()
            if (get("avatarUrl") !== JsonNull) get("avatarUrl").bounded(2048)
        }
        records("activeTurns", 500) { turn() }
        records("work", 7) {
            get("id").text(128)
            get("botId").text(128)
            if (get("turnId") !== JsonNull) get("turnId").text(128)
            if (get("status").string() !in listOf("starting", "running", "failed")) invalid()
            get("text").bounded(240)
            if (get("error") !== JsonNull) get("error").bounded(240)
        }
        records("latestMessages", 500) {
            get("botId").text(128)
            get("id").text(128)
            get("text").bounded(240)
            get("createdAt").bounded(160)
        }
        records("failedTurns", 500) {
            get("botId").text(128)
            get("turnId").text(128)
        }
        flag("attentionComplete")
        val prompts = records("pendingPrompts", 4) {
            request()
            records("questions", 32) {
                get("id").text(128)
                get("header").bounded(80)
                get("question").bounded(240)
                flag("isSecret")
                if (get("options") !== JsonNull) records("options", 5) {
                    get("label").bounded(120)
                    get("description").bounded(120)
                }
            }
        }
        val approvals = records("pendingApprovals", 4) {
            request()
            if (get("kind").string() !in listOf("command", "file-change", "permissions")) invalid()
            for (key in listOf("command", "cwd", "reason", "grantRoot"))
                if (get(key) !== JsonNull) get(key).bounded(240)
            flag("truncated")
            if (get("permissions") !== JsonNull) with(get("permissions").obj()) {
                flag("network")
                for (key in listOf("read", "write")) {
                    val paths = get("fileSystem").obj()[key].list()
                    if (paths.size > 3) invalid()
                    paths.forEach { it.bounded(240) }
                }
            }
        }
        val takeovers = records("pendingBrowserTakeovers", 4) {
            request()
            get("tabId").text(128)
        }
        if (prompts + approvals + takeovers > 4) invalid()
        value
    }

    fun decode(text: String) = read(TeamFraming.decode(text))
    fun decode(frame: JsonObject): SyncFrame {
        TeamFraming.encode(frame)
        return read(frame)
    }

    private fun read(frame: JsonObject): SyncFrame = with(frame) {
        when (get("type").string()) {
            "event-control" -> Control(client(getValue("control")))
            "event" -> Event(getValue("sequence").jsonPrimitive.long, server(getValue("payload")))
            "event-ack" -> Ack(getValue("throughSequence").jsonPrimitive.long)
            "event-reset" -> Reset(getValue("nextSequence").jsonPrimitive.long)
            else -> invalid()
        }
    }

    fun encode(frame: SyncFrame): String = TeamFraming.encode(buildJsonObject {
        put("version", TeamFraming.VERSION)
        when (frame) {
            is Control -> {
                put("type", "event-control")
                put("control", control(frame.message))
            }
            is Event -> {
                put("type", "event")
                put("sequence", frame.sequence)
                put("payload", payload(frame.message))
            }
            is Ack -> {
                put("type", "event-ack")
                put("throughSequence", frame.throughSequence)
            }
            is Reset -> {
                put("type", "event-reset")
                put("nextSequence", frame.nextSequence)
            }
        }
    })

    fun control(message: ClientMessage) = buildJsonObject {
        when (message) {
            is Subscribe -> {
                put("type", "sync-subscribe")
                put("collection", message.collection)
                put("have", JsonArray(message.have.map { JsonArray(listOf(JsonPrimitive(it.key), JsonPrimitive(it.version))) }))
                put("more", message.more)
            }
            is Unsubscribe -> {
                put("type", "sync-unsubscribe")
                put("collection", message.collection)
            }
            is Barrier -> {
                put("type", "sync-barrier")
                put("id", message.id)
            }
            is LogSubscribe -> {
                put("type", "sync-log-subscribe")
                put("log", message.log)
                put("after", message.after)
                put("limit", message.limit)
            }
            is Older -> {
                put("type", "sync-log-older")
                put("log", message.log)
                put("id", message.id)
                put("before", message.before)
                put("limit", message.limit)
            }
            is TeamTyping -> {
                put("type", "team-typing")
                put("botId", message.botId)
                put("typing", message.typing)
            }
            is DirectTyping -> {
                put("type", "team-direct-typing")
                put("recipientMemberId", message.recipientMemberId)
                put("typing", message.typing)
            }
            is WorkflowSpot -> {
                put("type", "workflow-spot")
                put("workflowId", message.workflowId)
                put("at", message.at ?: JsonNull)
                put("selected", message.selected)
            }
            SnapshotRequest -> put("type", "runtime-snapshot-request")
        }
    }.also { client(it) }

    private fun payload(message: ServerMessage): JsonElement {
        if (message is Other) return message.payload
        return buildJsonObject {
            fun log(name: String, rows: List<LogRow>, older: String?, refs: List<Reference>?) {
                put("log", name)
                put("olderCursor", older)
                put("rows", JsonArray(rows.map { buildJsonObject {
                    put("key", it.key)
                    put("order", it.order)
                    put("value", it.value)
                } }))
                if (refs != null) put("references", JsonArray(refs.map { buildJsonObject {
                    put("key", it.key)
                    put("value", it.value)
                } }))
            }
            when (message) {
                is Barrier -> {
                    put("type", "sync-barrier")
                    put("id", message.id)
                }
                is Unavailable -> {
                    put("type", "sync-unavailable")
                    put("collection", message.collection)
                }
                is Changes -> {
                    put("type", "sync-changes")
                    put("collection", message.collection)
                    put("upserts", JsonArray(message.upserts.map { buildJsonObject {
                        put("key", it.key)
                        put("version", it.version)
                        put("value", it.value)
                    } }))
                    put("deletes", JsonArray(message.deletes.map(::JsonPrimitive)))
                    put("synced", message.synced)
                }
                is LogChanges -> {
                    put("type", "sync-log-changes")
                    log(message.log, message.rows, message.olderCursor, message.references)
                    put("deletes", JsonArray(message.deletes.map(::JsonPrimitive)))
                    put("cursor", message.cursor)
                    put("reset", message.reset)
                    put("synced", message.synced)
                    message.meta?.let { put("meta", it) }
                }
                is Page -> {
                    put("type", "sync-log-page")
                    log(message.log, message.rows, message.olderCursor, message.references)
                    put("id", message.id)
                    put("done", message.done)
                }
                is RuntimeSnapshot -> {
                    put("type", "runtime-snapshot")
                    put("snapshot", message.snapshot)
                }
                is Other -> invalid()
            }
        }
    }
}
