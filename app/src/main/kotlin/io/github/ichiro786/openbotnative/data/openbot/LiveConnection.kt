package io.github.ichiro786.openbotnative.data.openbot

import android.content.Context
import bot.openbot.nativeapp.data.openbot.*
import bot.openbot.nativeapp.protocol.openbot.TeamFileChunk
import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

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

/** The callback queue and the peer have exactly the same lifetime. A new peer never drains old events. */
internal class LiveConnection(
    private val record: StoredSession,
    private val decoder: CoroutineDispatcher = Dispatchers.Default,
    private val hub: IntegrationHub = IntegrationHub(),
) {
    val sync = LiveSync(ServerKey(record.account.user.id, record.host.id))
    val sends = Sends()
    var rpc: OpenBotRpc? = null
        private set

    suspend fun run(
        context: Context,
        progress: (String) -> Unit = {},
        onDelta: (ConversationDelta) -> Unit = {},
        onStreamReset: () -> Unit = {},
        publish: suspend (ServerState) -> Unit,
    ) =
        run({ OpenBotConnection(context, record.account, record.host.id, record.host.pem, record.identity, it) },
            progress, onDelta, onStreamReset, publish)

    suspend fun run(
        connect: (OpenBotConnection.Callback) -> OpenBotConnection,
        progress: (String) -> Unit,
        publish: suspend (ServerState) -> Unit,
    ): Unit = run(connect, progress, {}, {}, publish)

    suspend fun run(
        connect: (OpenBotConnection.Callback) -> OpenBotConnection,
        progress: (String) -> Unit,
        onDelta: (ConversationDelta) -> Unit,
        onStreamReset: () -> Unit,
        publish: suspend (ServerState) -> Unit,
    ): Unit = coroutineScope {
        val events = Channel<JsonObject>(256)
        val authenticated = CompletableDeferred<JsonObject?>()
        val callback = object : OpenBotConnection.Callback {
            override fun onStage(stage: ConnectionStage) { launch { progress(stage.label) } }
            override fun onAuthenticated(compatibility: JsonObject?) { authenticated.complete(compatibility) }
            override fun onEvent(frame: JsonObject) {
                if (!events.trySend(frame).isSuccess) events.close(Gap())
            }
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
            withTimeoutOrNull(60_000) { authenticated.join() } ?: throw ConnectionFailure(peer.timeoutReason)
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
            while (true) {
                val remaining = deadline.remaining(sync.state.awaitingHome, System.nanoTime() / 1_000_000)
                val raw = if (remaining != null) {
                    withTimeoutOrNull(remaining) { events.receive() } ?: throw HomeTimeout()
                } else select<JsonObject?> {
                    events.onReceive { it }
                    colors?.onAwait { result ->
                        colors = null
                        result?.let(sync::colors)
                        null
                    }
                }
                val frame = raw?.let { withContext(decoder) { SyncCodec.decode(it) } }
                val replay = frame is Event && frame.sequence <= sync.state.ack.throughSequence
                if (frame != null) sync.event(frame)
                if (replay) continue // Re-ACK, but never repeat side effects outside SyncStore.
                val message = (frame as? Event)?.message
                val event = (message as? Other)?.payload as? JsonObject
                val change = event?.text("type")
                if (frame is Reset) onStreamReset()
                else parseConversationDelta(event)?.let(onDelta)
                hub.session.value?.let { session ->
                    when {
                        frame is Reset -> session.browserRequests.value = emptyList()
                        message is RuntimeSnapshot -> session.browserSnapshot(message.snapshot)
                        event != null && change?.startsWith("browser-") == true -> session.browserEvent(event)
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
                val next = sync.state
                // ACK-only changes and partial batches must not rebuild every transcript.
                if (previous.colors !== next.colors || previous.collections !== next.collections || previous.chats !== next.chats ||
                    previous.lastBarrier != next.lastBarrier || previous.runtime !== next.runtime || previous.needsResync != next.needsResync ||
                    previous.unavailable !== next.unavailable) publish(next)
                previous = next
                if (!colorsLoaded && !next.awaitingHome && SyncNames.AGENTS in next.collections &&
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
        ConnectionError.AUTH -> "Server identity could not be verified. Check the host key before pairing again."
        ConnectionError.BOOTSTRAP -> "Could not obtain a remote session ticket. Check sign-in and server access."
        ConnectionError.AUTHENTICATION_REQUIRED -> "Signal rejected the session ticket. Check the device clock and retry."
        ConnectionError.SIGNAL_TIMEOUT, ConnectionError.NETWORK -> "Cannot reach OpenBot Signal. Check your network."
        ConnectionError.HOST_UNAVAILABLE -> "Host unavailable. Start OpenBot on the server and check remote access."
        ConnectionError.PERMISSION_DENIED -> "Server access denied. Check your membership."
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
