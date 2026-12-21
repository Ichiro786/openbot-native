package io.github.ichiro786.openbotnative.data.openbot

import android.content.Context
import bot.openbot.nativeapp.data.openbot.*
import bot.openbot.nativeapp.protocol.openbot.TeamFileChunk
import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.JsonObject

/** The callback queue and the peer have exactly the same lifetime. A new peer never drains old events. */
internal class LiveConnection(private val record: StoredSession) {
    val sync = LiveSync(ServerKey(record.account.user.id, record.host.id))
    val sends = Sends()
    var rpc: OpenBotRpc? = null
        private set

    suspend fun run(context: Context, publish: suspend (ServerState) -> Unit): Nothing {
        val events = Channel<JsonObject>(64)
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
            withTimeoutOrNull(60_000) { authenticated.await() } ?: throw ConnectionFailure(ConnectionError.TIMEOUT)
            val remote = OpenBotRpc(peer)
            sync.authenticated(remote, peer::sendEvent)
            rpc = remote
            var previous: ServerState? = null
            while (true) {
                val raw = if (sync.state.awaitingHome) {
                    withTimeoutOrNull(30_000) { events.receive() } ?: throw Gap()
                } else events.receive()
                val frame = withContext(Dispatchers.Default) { SyncCodec.decode(raw) }
                sync.event(frame)
                val next = sync.state
                // ACK-only changes and partial batches must not rebuild every transcript.
                if (previous == null || previous.collections !== next.collections || previous.chats !== next.chats ||
                    previous.lastBarrier != next.lastBarrier || previous.runtime !== next.runtime || previous.needsResync != next.needsResync ||
                    previous.unavailable !== next.unavailable) publish(next)
                previous = next
            }
        } finally {
            rpc = null
            sync.disconnected()
            peer.close()
            events.cancel()
        }
    }
}
