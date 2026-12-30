package io.github.ichiro786.openbotnative.data.openbot

import android.content.Context
import bot.openbot.nativeapp.data.openbot.*
import bot.openbot.nativeapp.protocol.openbot.TeamFileChunk
import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.util.concurrent.atomic.AtomicInteger

/** Parsed OpenBot `conversation-delta` streaming chunk (Team protocol `provider-aware-codec.ts`). */
internal data class ConversationDelta(
    val threadId: String,
    val turnId: String?,
    val messageId: String?,
    val delta: String,
    val revision: Long?,
    val publicThread: String?,
)

private val HIDDEN_DELTA_ITEMS = setOf(
    "commentary", "reasoning", "reasoning_text", "plan", "subagents",
    "tool", "tool_call", "tool_result", "command_execution", "question_prompt",
)

internal fun parseConversationDelta(payload: JsonObject?): ConversationDelta? {
    if (payload == null || payload.text("type") != "conversation-delta") return null
    val itemType = payload.text("itemType")
    if (itemType != null && itemType in HIDDEN_DELTA_ITEMS) return null
    val botId = payload.text("botId") ?: payload.text("agentId") ?: return null
    val delta = payload.text("delta")?.takeIf { it.isNotEmpty() } ?: return null
    return ConversationDelta(
        threadId = "AGENT:$botId",
        turnId = payload.text("turnId"),
        messageId = payload.text("messageId"),
        delta = delta,
        revision = (payload["revision"] as? JsonPrimitive)?.longOrNull,
        publicThread = payload.text("threadId"),
    )
}

/** The same event while an agent is still thinking. Kept apart from the answer. */
internal fun parseThought(payload: JsonObject?): ConversationDelta? {
    if (payload == null || payload.text("type") != "conversation-delta" || payload.text("itemType") !in setOf("reasoning", "reasoning_text")) return null
    val agent = payload.text("botId") ?: payload.text("agentId") ?: return null
    val delta = payload.text("delta")?.takeIf { it.isNotEmpty() } ?: return null
    return ConversationDelta("AGENT:$agent", payload.text("turnId"), payload.text("messageId"), delta, null, payload.text("threadId"))
}

/** The callback queue and the peer have exactly the same lifetime. A new peer never drains old events. */
internal class LiveConnection(
    private val record: StoredSession,
    private val decoder: CoroutineDispatcher = Dispatchers.Default,
    val hub: IntegrationHub = IntegrationHub(),
) {
    val sync = LiveSync(ServerKey(record.account.user.id, record.host.id))
    val sends = Sends()
    var rpc: OpenBotRpc? = null
        private set
    @Volatile private var link: OpenBotConnection? = null
    /** The server is offline, and Signal will connect us when it is back. */
    val hostWaiting = MutableStateFlow(false)

    /** See [OpenBotConnection.resumed]. */
    fun resumed(awayMs: Long) { link?.resumed(awayMs) }

    /** False when no link is up yet, so there is nothing to repair. */
    fun networkChanged(): Boolean {
        if (rpc == null) return false
        link?.networkChanged()
        return true
    }

    suspend fun run(
        context: Context,
        progress: (String) -> Unit = {},
        onDelta: (ConversationDelta) -> Unit = {},
        onThought: (ConversationDelta) -> Unit = {},
        onStreamReset: () -> Unit = {},
        publish: suspend (ServerState) -> Unit,
    ) =
        run({ OpenBotConnection(context, record.account, record.host.id, record.host.pem, record.identity, it) },
            progress, onDelta, onStreamReset, onThought, publish)

    suspend fun run(
        connect: (OpenBotConnection.Callback) -> OpenBotConnection,
        progress: (String) -> Unit,
        publish: suspend (ServerState) -> Unit,
    ): Unit = run(connect, progress, {}, {}, {}, publish)

    suspend fun run(
        connect: (OpenBotConnection.Callback) -> OpenBotConnection,
        progress: (String) -> Unit,
        onDelta: (ConversationDelta) -> Unit,
        onStreamReset: () -> Unit,
        onThought: (ConversationDelta) -> Unit = {},
        publish: suspend (ServerState) -> Unit,
    ): Unit = coroutineScope {
        // Bounded by size: the host may send its whole backlog at once after a stall.
        val events = Channel<Pair<JsonObject, Int>>(Channel.UNLIMITED)
        val waiting = AtomicInteger()
        hostWaiting.value = false
        val authenticated = CompletableDeferred<JsonObject?>()
        val callback = object : OpenBotConnection.Callback {
            override fun onStage(stage: ConnectionStage) { launch { progress(stage.label) } }
            override fun onAuthenticated(compatibility: JsonObject?) { authenticated.complete(compatibility) }
            override fun onEvent(frame: JsonObject) = onEvent(frame, 0)
            override fun onEvent(frame: JsonObject, characters: Int) {
                if (waiting.addAndGet(characters) > EVENT_BACKLOG) events.close(Gap())
                else events.trySend(frame to characters)
            }
            override fun onHostWaiting(waiting: Boolean) { hostWaiting.value = waiting }
            override fun onError(error: ConnectionError) {
                val failure = ConnectionFailure(error)
                authenticated.completeExceptionally(failure)
                events.close(failure)
            }
            override fun onFile(frame: JsonObject) = Unit
            override fun onChunk(chunk: TeamFileChunk) = Unit
        }
        val peer = connect(callback)
        try {
            peer.connect()
            link = peer
            while (!authenticated.isCompleted) {
                val parked = hostWaiting.value
                // Signal holds our place while the server is away. Everything else has a minute to finish.
                val step: suspend () -> Unit = {
                    val change = async { hostWaiting.first { it != parked } }
                    try { select<Unit> { authenticated.onJoin {}; change.onJoin {} } } finally { change.cancel() }
                }
                if (parked) step()
                else withTimeoutOrNull(60_000) { step(); true } ?: throw ConnectionFailure(peer.timeoutReason)
            }
            val compatibility = authenticated.await()
            progress("Checking Team compatibility")
            val remote = OpenBotRpc(peer)
            sync.authenticated(remote, compatibility, peer::sendEvent)
            rpc = remote
            hub.attach(remote, record.account.api, sync.offeredFeatures, sync.absentCapabilities, sync.hostVersion)
            val deadline = HomeDeadline()
            var previous = sync.state
            publish(previous)
            // Consume colour responses on the event loop without blocking ACKs or overwriting newer events.
            var colors: Deferred<Map<String, String>?>? = null
            var colorsLoaded = false
            var published = System.nanoTime()
            while (true) {
                val remaining = deadline.remaining(sync.state.awaitingHome, System.nanoTime() / 1_000_000)
                val next = if (remaining != null) {
                    withTimeoutOrNull(remaining) { events.receive() } ?: throw HomeTimeout()
                } else select<Pair<JsonObject, Int>?> {
                    events.onReceive { it }
                    colors?.onAwait { result ->
                        colors = null
                        result?.let(sync::colors)
                        null
                    }
                }
                next?.let { waiting.addAndGet(-it.second) }
                val frame = next?.let { withContext(decoder) { SyncCodec.decode(it.first) } }
                val replay = frame is Event && frame.sequence <= sync.state.ack.throughSequence
                if (frame != null) sync.event(frame)
                if (replay) { // Re-ACK, but never repeat side effects outside SyncStore.
                    if (previous !== sync.state && events.isEmpty) {
                        publish(sync.state)
                        previous = sync.state
                    }
                    continue
                }
                val message = (frame as? Event)?.message
                val event = (message as? Other)?.payload as? JsonObject
                val change = event?.text("type")
                if (frame is Reset) onStreamReset()
                else parseConversationDelta(event)?.let(onDelta) ?: parseThought(event)?.let(onThought)
                hub.session.value?.let { session ->
                    if (message is RuntimeSnapshot) session.turns.runtime(message.snapshot)
                    else if (event != null) session.turns.event(event)
                    when {
                        frame is Reset -> session.browserRequests.value = emptyList()
                        message is RuntimeSnapshot -> session.browserSnapshot(message.snapshot)
                        event != null && change?.startsWith("browser-") == true -> session.browserEvent(event)
                        event != null && change == "live-voice" -> session.voiceEvents.tryEmit(event)
                    }
                }
                if (frame is Reset || message is RuntimeSnapshot ||
                    message is Changes && message.synced && message.collection == SyncNames.AGENTS) hub.invalidate()
                else hub.event(change)
                if (frame is Reset || change == "agent-colors-changed") {
                    colors?.cancel()
                    colors = null
                    colorsLoaded = frame !is Reset
                }
                val current = sync.state
                // ACK-only changes and partial batches must not rebuild every transcript.
                val changed = previous.colors !== current.colors || previous.collections !== current.collections || previous.chats !== current.chats ||
                    previous.lastBarrier != current.lastBarrier || previous.runtime !== current.runtime || previous.needsResync != current.needsResync ||
                    previous.unavailable !== current.unavailable
                // A burst draws once, when it has been read, or every quarter second while it lasts.
                if (changed && (events.isEmpty || previous.awaitingHome != current.awaitingHome || frame is Reset ||
                    System.nanoTime() - published > 250_000_000L)) {
                    publish(current)
                    previous = current
                    published = System.nanoTime()
                }
                if (!colorsLoaded && !current.awaitingHome && SyncNames.AGENTS in current.collections &&
                    AGENT_COLORS !in sync.absentCapabilities) {
                    colorsLoaded = true
                    colors = async {
                        try {
                            remote.http(Route("POST", "/v1/agent-colors"), emptyBody, capabilities, 5_000).obj().agentColors()
                        } catch (_: java.io.IOException) {
                            null // Keep the synced hue until the next baseline or colour event.
                        }
                    }
                }
            }
        } finally {
            onStreamReset()
            hub.detach()
            rpc = null
            link = null
            hostWaiting.value = false
            sync.disconnected()
            peer.close()
            events.cancel()
        }
    }
}

// Only local, bounded descriptions reach the UI. Never display Signal, SDP or server error text.
internal fun connectionProblem(error: Exception): String = when (error) {
    is HomeTimeout -> "The server did not finish syncing bots and rooms. Retry sync."
    is Gap -> "OpenBot missed a sync update. Reconnecting to refresh."
    is RpcFailure.Unsupported -> "This server lacks Team v10 sync support. Check the server version."
    is RpcFailure.Http -> "Server compatibility check failed (HTTP ${error.status}). Check server access."
    is RpcFailure.Malformed -> "Invalid server capability response. Check the OpenBot version."
    is ConnectionFailure -> when (error.error) {
        ConnectionError.AUTH -> "Server identity could not be verified. If its key was changed on purpose, pair again."
        ConnectionError.BOOTSTRAP -> "Could not obtain a remote session ticket. Check sign-in and server access."
        ConnectionError.AUTHENTICATION_REQUIRED -> "Signal rejected the session ticket. Check the device clock and retry."
        ConnectionError.SIGNAL_TIMEOUT, ConnectionError.NETWORK -> "Cannot reach OpenBot Signal. Check your network."
        ConnectionError.HOST_UNAVAILABLE -> "Host unavailable. Start OpenBot on the server and check remote access."
        ConnectionError.ACCESS_REMOVED -> "You no longer have access to this server. Ask its owner to add you again."
        ConnectionError.PERMISSION_DENIED -> "The server refused this phone. Check your membership with its owner."
        ConnectionError.RATE_LIMITED, ConnectionError.HOST_BUSY -> "Server busy. Wait before retrying."
        ConnectionError.ICE_TIMEOUT, ConnectionError.PEER -> "WebRTC connection failed. Check TURN and relay connectivity."
        ConnectionError.AUTH_TIMEOUT -> "Team authentication timed out. Check the remote host."
        ConnectionError.CHANNELS_TIMEOUT -> "The Team data channels did not all open. Retry the connection."
        ConnectionError.PROTOCOL_ERROR, ConnectionError.INVALID_MESSAGE, ConnectionError.PROTOCOL ->
            "Invalid Signal or Team response. Check the server version."
        ConnectionError.TIMEOUT, ConnectionError.RPC -> "The server did not answer the compatibility check. Retry."
        else -> "Remote session ended. Retry to open a new session."
    }
    else -> "OpenBot sync failed. Check the server and retry."
}
