package io.github.ichiro786.openbotnative.data.openbot

import android.content.Context
import bot.openbot.nativeapp.data.openbot.*
import bot.openbot.nativeapp.protocol.openbot.TeamFileChunk
import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.coroutines.*
import android.os.SystemClock
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.selects.select
import kotlinx.serialization.json.JsonObject

/** The callback queue and the peer have exactly the same lifetime. A new peer never drains old events. */
internal class LiveConnection(private val record: StoredSession) {
    val sync = LiveSync(ServerKey(record.account.user.id, record.host.id))
    val sends = Sends()
    var rpc: OpenBotRpc? = null
        private set

    suspend fun run(context: Context, publish: suspend (ServerState) -> Unit): Unit = coroutineScope {
        val events = Channel<JsonObject>(256)
        val authenticated = CompletableDeferred<Unit>()
        val callback = object : OpenBotConnection.Callback {
            override fun onAuthenticated() { authenticated.complete(Unit) }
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
        val peer = OpenBotConnection(context, record.account, record.host.id, record.host.pem, record.identity, callback)
        try {
            peer.connect()
            withTimeoutOrNull(60_000) { authenticated.await() } ?: throw ConnectionFailure(peer.timeoutReason)
            val remote = OpenBotRpc(peer)
            sync.authenticated(remote, peer::sendEvent)
            rpc = remote
            val deadline = HomeDeadline()
            var previous = sync.state
            publish(previous)
            // Consume colour responses on the event loop without blocking ACKs or overwriting newer events.
            var colors: Deferred<Map<String, String>?>? = null
            var colorsLoaded = false
            while (true) {
                val remaining = deadline.remaining(sync.state.awaitingHome, SystemClock.elapsedRealtime())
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
                val frame = raw?.let { withContext(Dispatchers.Default) { SyncCodec.decode(it) } }
                if (frame != null) sync.event(frame)
                if (frame is Reset || frame is Event && (frame.message as? Other)?.payload?.let {
                    (it as? JsonObject)?.text("type") == "agent-colors-changed"
                } == true) {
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
        ConnectionError.EVENTS_TIMEOUT -> "The Team events channel did not open. Retry the connection."
        ConnectionError.PROTOCOL_ERROR, ConnectionError.INVALID_MESSAGE, ConnectionError.PROTOCOL ->
            "Invalid Signal or Team response. Check the server version."
        ConnectionError.TIMEOUT, ConnectionError.RPC -> "The server did not answer the compatibility check. Retry."
        else -> "Remote session ended. Retry to open a new session."
    }
    else -> "OpenBot sync failed. Check the server and retry."
}
