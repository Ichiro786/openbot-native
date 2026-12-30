package io.github.ichiro786.openbotnative.data.openbot

import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.serialization.json.*
import java.io.IOException
import java.util.UUID

private const val BASELINE = "capability-baseline-v1"
private const val IDS = "message-client-id-v1"
private const val CHANNELS = "channel-chats-v1"
private const val PINS = "sidebar-pins-v1"
internal const val REQUEST_SCOPE = "approval-request-scope-v1"
private val required = setOf(BASELINE, SyncNames.CAPABILITY, SyncNames.LOG_META_CAPABILITY)
internal val capabilities = required + dashboardExtras + setOf("large-agent-lists-v1", "long-capability-lists-v1", REQUEST_SCOPE, "pending-approval-v1", "file-request-id-v1", CALENDAR, ANDROID_PUSH,
    "frame-deflate-v1", "conversation-delta-item-type-v1", "memory-changes-v1",
    "agent-memories-v1", "agent-builtin-memory-v1", "context-reset-v1",
    "vault-v1", "vault-v2", "agent-fast-mode-v1", "openbot-credits-events-v1", "usage-limit-event-v1",
    "message-pins-v1", "message-delete-v1", "agent-tasks-v1", "channel-chats-v1",
    "sidebar-pins-v1", "agent-hidden-v1", "channel-picture-v1", "channel-parallel-limit-v1", "channel-assignment-limit-v1", "channel-isolation-v1", "conversation-unread", "conversation-unread-from-v1", "attention-queue-v1",
    "provider-account-code-v1", "antigravity-account-code-sign-in-v1", "provider-account-pool-v1",
    "provider-account-keys-v1", "provider-account-api-keys-v1", "provider-many-accounts-v1", "provider-many-accounts-v2",
    LIVE_VOICE, HOST_HEARING, "live-voice-threads-v1", "live-voice-languages-v1", "live-voice-unsent-words-v1", "browser-view", BROWSER_PLACES, BROWSER_SIGN_IN, "browser-local-http-sign-in", "browser-view-dialog-v1", "browser-view-file-chooser-v1", "browser-site-data-v1", "browser-profiles-v1", "browser-profiles-events-v1", "browser-proxies-v1", "browser-user-control", "browser-navigation", "installed-skills", "github-skills-v1", "password-managers-v1",
    "antigravity-code-sign-in-v1", "providers-v1", "providers-v3", "providers-v4", "mistral-code-sign-in-v1", "providers-v5", "providers-v8", "claude-api-key-v1", "codex-api-key-v1",
    "custom-provider-edit-v1", "custom-provider-harness-v1", "provider-default-v1", "model-visibility-v1",
    "model-visibility-kept-v1", "provider-use-v1", "provider-accounts-v1", "provider-accounts-events-v1",
    "mcp-access-v1", "whatsapp-agent-connector-v1", "mcp-servers-v1", "mcp-member-access-v1", "mcp-sign-in-app-v1", "mcp-many-servers-v1", "mcp-sign-in-v1", "sign-in-relay-v1", "sign-in-relay-return-v1", "sign-in-relay-deep-link-v1", "provider-sign-in-relay-v2",
    "plugin-catalog-v1", "connectors-v1", "github-accounts-v1", "whatsapp-connector-v1",
    "onepassword-connector-v1", "bitwarden-connector-v1", "agent-install-v1", "agent-update-v1",
    "ui-block-vault-v1", "ui-block-location-v1", "ui-block-health-v1",
    "sidebar-folders-v1", "skills-admin-v1", "skills-events-v1", "library-folders-events-v1", NOTIFICATION_RULES, MANY_ATTACHMENTS, "attachment-ranges-v1", "attachment-preview-v1",
    "agent-turn-retry-v1", "prompt-suggestion-v1", "model-switch-error-v1", "agent-error-link-v1", "context-estimate-v1", "side-question-threads-v1",
    "agent-threads-archive-v1", "agent-archived-threads-v1", "thread-models-v1", "agent-thread-unread-v1", "agent-thread-reads-events-v1", "agent-thread-naming-v1",
    "channel-compact-availability-v1", "channel-threads-v1",
    "channel-task-waits-v2", "channel-task-waits-v3", "channel-task-waits-v4", "channel-parallel-limit-v1", "channel-assignment-limit-v1", "channel-task-retry-v1", "email-v1", "email-templates-v1", "email-sync-v1", "follow-ups-v1", "proactive-assistance-v1", "agent-background-work-v1")

internal const val MANY_ATTACHMENTS = "message-attachments-v1"

internal fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content
internal class Gap : IOException("Event sequence gap")
internal class HomeTimeout : IOException("Home sync timed out")

internal class HomeDeadline {
    private var started: Long? = null
    fun remaining(waiting: Boolean, now: Long): Long? {
        if (!waiting) {
            started = null
            return null
        }
        val start = started ?: now.also { started = it }
        return (30_000 - (now - start)).coerceAtLeast(0)
    }
}

internal val ChatKey.metaName get() =
    (if (kind == TargetKind.AGENT) SyncNames.CONVERSATION_META else SyncNames.CHANNEL_META) + ":" + id
internal val ChatKey.logName get() =
    (if (kind == TargetKind.AGENT) SyncNames.AGENT_MESSAGES else SyncNames.CHANNEL_MESSAGES) + ":" + id

/** One serialized owner per workspace. A gap needs a new peer, only the host may send a Reset. */
internal class LiveSync(private val key: ServerKey) {
    private val store = SyncStore()
    private val flow = store.state(key)
    val state get() = flow.value
    private lateinit var session: SyncStore.Session
    private lateinit var write: (SyncFrame) -> Unit
    private var active: ChatKey? = null
    private var ready = false
    var canPush = false
        private set
    var canCalendar = false
    var absentCapabilities: Set<String> = emptySet()
        private set
    var hostVersion: String? = null
        private set
    var offeredFeatures = emptySet<String>()
        private set

    var canApprove = false
        private set

    suspend fun authenticated(rpc: OpenBotRpc, inline: JsonObject? = null, send: (SyncFrame) -> Unit) {
        val host = (inline?.takeIf { it["status"] == JsonPrimitive(200) }?.get("body")
            ?: rpc.http(Route("GET", "/v1/compatibility"), JsonNull, capabilities)).obj()
        val protocol = host.record("protocol")
        val offered = host.getValue("capabilities").jsonArray.map { it.jsonPrimitive.content }
        val absent = (host["absent"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
        // current.ts expands the v9 baseline except for the v10 absent list.
        if (host["absent"] !is JsonArray || 10 !in protocol.getValue("minimum").jsonPrimitive.int..protocol.getValue("maximum").jsonPrimitive.int ||
            !offered.containsAll(required) || IDS in absent)
            throw RpcFailure.Unsupported()
        canPush = ANDROID_PUSH !in absent
        canCalendar = CALENDAR in offered
        hostVersion = host.text("appVersion")?.takeIf { it.matches(Regex("""[0-9]{1,4}(\.[0-9]{1,4}){2}""")) }
        // current.ts encodes pre-v10 features by absence. This fallback is
        // needed when a host does not offer the newer hosted OAuth return.
        offeredFeatures = (offered + "sign-in-relay-deep-link-v1").toSet() - absent.toSet()
        absentCapabilities = absent.toSet()
        canApprove = REQUEST_SCOPE in offered
        write = send
        session = store.connect(key)
        ready = true
        subscribe()
    }

    fun colors(colors: Map<String, String>) = session.colors(colors)

    fun reconcileTurns() {
        if (ready && !state.awaitingHome) write(Control(SnapshotRequest))
    }

    fun refresh(): Boolean {
        if (!ready || state.awaitingHome) return false
        subscribe(refresh = true)
        return true
    }

    private fun subscribe(refresh: Boolean = false) {
        fun collection(name: String, feature: String? = null) {
            if (feature in absentCapabilities) session.unavailable(name)
            else session.subscribe(name).forEach { write(Control(it)) }
        }
        collection(SyncNames.AGENTS)
        collection(SyncNames.CHANNELS, CHANNELS)
        collection(SyncNames.PINS, PINS)
        collection(SyncNames.READS, "conversation-unread")
        collection(SyncNames.HIDDEN, "agent-hidden-v1")
        write(Control(SnapshotRequest))
        if (!refresh) active?.let(::subscribeLog)
        val barrier = Barrier(UUID.randomUUID().toString())
        session.recovering(barrier)
        write(Control(barrier))
    }

    private fun subscribeLog(chat: ChatKey) {
        if (chat.kind == TargetKind.CHANNEL && CHANNELS in absentCapabilities) return
        // sync-log-meta-v1 is required above. Android skips the redundant page-meta collection.
        val request = LogSubscribe(chat.logName, state.chats[chat]?.cursor, 100)
        session.subscribe(request)
        write(Control(request))
    }

    fun disconnected() { ready = false }

    fun open(chat: ChatKey?) {
        if (active == chat) return
        if (ready) active?.let {
            session.unsubscribe(it)
            write(Control(Unsubscribe(it.logName)))
        }
        active = chat
        if (ready && chat != null) subscribeLog(chat)
    }

    fun older() {
        val chat = active ?: return
        val before = state.chats[chat]?.olderCursor ?: return
        val request = Older(chat.logName, UUID.randomUUID().toString(), before, 100)
        session.requestPage(request)
        write(Control(request))
    }

    fun event(frame: SyncFrame) {
        session.apply(frame)
        when (frame) {
            is Reset -> {
                write(state.ack)
                subscribe()
            }
            is Event -> {
                if (frame.sequence > state.ack.throughSequence) throw Gap()
                write(state.ack)
            }
            else -> throw Gap()
        }
    }
}

internal val channelCommand = Route("POST", "/v1/channels/commands")

internal suspend fun OpenBotRpc.stopTurn(chat: ChatKey, turn: String) {
    if (chat.kind == TargetKind.AGENT) http(Routes.stop(chat.id), buildJsonObject { put("turnId", turn) }, capabilities)
    else http(channelCommand, buildJsonObject {
        put("type", "stop")
        put("channelId", chat.id)
        put("taskId", turn)
        put("operationId", UUID.randomUUID().toString())
        put("recipientAgentId", JsonNull)
    }, capabilities)
}

/** A busy host can take a while to accept a message. The link is checked separately, so waiting costs nothing. */
private const val SEND_WAIT = 120_000L

/** Keep a bounded receipt history. A failed call can be retried with the original idempotency key. */
internal class Sends {
    private val pending = mutableSetOf<String>()
    private val accepted = linkedSetOf<String>()

    suspend fun send(rpc: OpenBotRpc, chat: ChatKey, text: String, id: String, reply: String?, attachments: List<String> = emptyList(),
        recipient: String? = null): Boolean {
        if (id in accepted || !pending.add(id)) return false
        try {
            val channel = chat.kind == TargetKind.CHANNEL
            val body = buildJsonObject {
                put("text", text)
                put("replyToMessageId", reply)
                // Hosts before message-attachments-v1 take ten. The composer allows more only where the host does.
                put("attachmentDraftIds", JsonArray(attachments.take(10).map(::JsonPrimitive)))
                if (attachments.size > 10) put("moreAttachmentDraftIds", JsonArray(attachments.drop(10).map(::JsonPrimitive)))
                if (channel) {
                    put("type", "send")
                    put("channelId", chat.id)
                    put("operationId", id)
                    put("recipientAgentId", recipient)
                } else put("clientMessageId", id)
            }
            val receipt = rpc.http(if (channel) channelCommand else Routes.send(chat.id), body, capabilities, SEND_WAIT).jsonObject
            val valid = if (channel) receipt.text("id") == chat.id
                else !receipt.text("messageId").isNullOrBlank() && receipt["deliveries"] is JsonArray
            if (!valid) throw RpcFailure.Malformed()
            if (accepted.size >= 1024) accepted.remove(accepted.first())
            accepted.add(id)
            return true
        } finally {
            pending.remove(id)
        }
    }
}

/** Match Native's plain @name picker to Android's leading channelRecipient rule.
 * Only a current, unambiguous member can be the recipient. */
internal fun channelRecipient(text: String, members: Map<String, String>): String? {
    val start = text.trimStart()
    if (!start.startsWith('@') || start.startsWith("@everyone", ignoreCase = true)) return null
    val matches = members.filter { (_, name) ->
        name.isNotBlank() && start.startsWith("@$name", ignoreCase = true) &&
            start.getOrNull(name.length + 1).let { it == null || it.isWhitespace() || it in ".,!?;:" }
    }
    val longest = matches.values.maxOfOrNull { it.length } ?: return null
    return matches.entries.singleOrNull { it.value.length == longest }?.key
}

internal suspend fun OpenBotRpc.queueCommand(agent: String, delivery: String, steer: Boolean, turn: String?) {
    val action = if (steer) "steer" else "cancel"
    val body = buildJsonObject {
        put("deliveryId", delivery)
        if (steer) put("expectedTurnId", requireNotNull(turn))
    }
    http(Route("POST", "/v1/agents/${segment(agent)}/queue/$action"), body, capabilities)
}
