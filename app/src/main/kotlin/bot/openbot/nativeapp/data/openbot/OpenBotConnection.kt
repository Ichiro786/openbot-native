package bot.openbot.nativeapp.data.openbot

import android.content.Context
import io.github.ichiro786.openbotnative.data.openbot.RpcFailure
import io.github.ichiro786.openbotnative.data.openbot.capabilities
import io.github.ichiro786.openbotnative.protocol.openbot.SyncCodec
import io.github.ichiro786.openbotnative.protocol.openbot.SyncFrame
import bot.openbot.nativeapp.data.openbot.TeamPeer.Channel
import bot.openbot.nativeapp.protocol.openbot.*
import bot.openbot.nativeapp.protocol.openbot.SignalMessage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel as Mailbox
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest
import kotlinx.serialization.json.*
import okhttp3.*
import okio.ByteString
import java.io.Closeable
import java.io.IOException
import java.security.KeyPair
import java.util.concurrent.atomic.AtomicBoolean

internal interface ConnectionPeer {
    fun applyAnswer(sdp: String)
    fun addIceCandidate(candidate: IceCandidate)
    fun sendText(channel: Channel, text: String)
    fun sendBinary(channel: Channel, bytes: ByteArray) { error("Binary channel unavailable") }
    /** Fresh TURN credentials for a link that stays open. */
    fun refreshServers(ready: Ready) {}
    /** Repairs the same link: the new offer arrives through [TeamPeer.Callback.onLocalOffer] with the same fingerprint. */
    fun restartIce() {}
    fun dispose()
}

enum class ConnectionError {
    BOOTSTRAP, NETWORK, GO_AWAY, SESSION_ENDED, PEER, PROTOCOL, AUTH, NOT_AUTHENTICATED, CLOSED, TIMEOUT, RPC,
    AUTHENTICATION_REQUIRED, INVALID_MESSAGE, HOST_UNAVAILABLE, HOST_BUSY, PERMISSION_DENIED, RATE_LIMITED,
    SESSION_REVOKED, ACCESS_REMOVED, PROTOCOL_ERROR, SIGNAL_TIMEOUT, ICE_TIMEOUT, AUTH_TIMEOUT, CHANNELS_TIMEOUT,
}

enum class ConnectionStage(val label: String, val timeout: ConnectionError) {
    TICKET("Requesting a session ticket", ConnectionError.BOOTSTRAP),
    SIGNAL("Connecting to Signal", ConnectionError.SIGNAL_TIMEOUT),
    HOST("Waiting for the host", ConnectionError.HOST_UNAVAILABLE),
    ICE("Negotiating WebRTC", ConnectionError.ICE_TIMEOUT),
    CHANNELS("Opening Team data channels", ConnectionError.CHANNELS_TIMEOUT),
    RELAY("Trying the encrypted relay", ConnectionError.PEER),
    AUTH("Verifying the host", ConnectionError.AUTH_TIMEOUT),
    CONFIRM("Waiting for Team confirmation", ConnectionError.AUTH_TIMEOUT),
}

/** The host closed a live browser view and said why. */
/** What the host answered to one call: JSON, or a file with its kind. */
internal class HostAnswer(val status: Int, val body: JsonElement, val mime: String?, val file: ByteArray?)

internal interface ScreenStream {
    suspend fun send(text: String)
    suspend fun send(bytes: ByteArray)
    suspend fun close()
}

internal class BrowserViewEnded(val reason: String) : IOException("Browser view ended")

class ConnectionFailure(
    val error: ConnectionError,
    internal val rpcCode: String? = null,
    val retryable: Boolean = false,
    val status: Long? = null,
) : IOException(error.name)

/** One logical session. Callbacks run serially off the UI thread and must return promptly. */
class OpenBotConnection internal constructor(
    private val session: AccountSession,
    private val hostId: String,
    private val hostPublicKeyPem: String,
    private val identity: KeyPair,
    private val callback: Callback,
    client: OkHttpClient,
    private val sockets: WebSocket.Factory,
    private val createPeer: (Ready, TeamPeer.Callback) -> ConnectionPeer,
    private val dispatcher: CoroutineDispatcher,
    private val now: () -> Long,
    /** Directory calls made while a link is live must not hold up its messages. */
    private val io: CoroutineDispatcher = dispatcher,
    private val random: () -> Double = { 0.5 },
) : Closeable {
    constructor(
        context: Context, session: AccountSession, hostId: String, hostPublicKeyPem: String,
        identity: KeyPair, callback: Callback, client: OkHttpClient = OkHttpClient(),
    ) : this(session, hostId, hostPublicKeyPem, identity, callback, client,
        client.newBuilder().followRedirects(false).build(),
        peerFactory(context.applicationContext), Dispatchers.IO.limitedParallelism(1), System::currentTimeMillis,
        Dispatchers.IO, { kotlin.random.Random.nextDouble() })

    interface Callback {
        fun onStage(stage: ConnectionStage) {}
        fun onAuthenticated(compatibility: JsonObject?)
        fun onEvent(frame: JsonObject)
        /** [characters] is the frame's size on the wire, for bounding a backlog. */
        fun onEvent(frame: JsonObject, characters: Int) = onEvent(frame)
        /** Signal keeps this phone's place in line until the host is back, or the wait has ended. */
        fun onHostWaiting(waiting: Boolean) {}
        fun onFile(frame: JsonObject)
        fun onChunk(chunk: TeamFileChunk)
        fun onError(error: ConnectionError)
    }

    private val directory = RemoteDirectory(session, client)
    private val scope = CoroutineScope(dispatcher)
    private val closed = AtomicBoolean()
    private var started = false
    private var active: Attempt? = null
    private var resume: String? = null
    private var retries = 0
    @Volatile var timeoutReason = ConnectionError.BOOTSTRAP
        private set

    private fun stage(stage: ConnectionStage) {
        timeoutReason = stage.timeout
        callback.onStage(stage)
    }

    private val pem = TeamAuth.encodePublicKeyPem(identity.public)
    private lateinit var hostKey: String

    fun connect() {
        scope.launch {
            if (started || closed.get()) return@launch
            started = true
            try {
                require(session.binding.hostId == hostId)
                require(remoteHostFingerprint(hostPublicKeyPem) == session.binding.fingerprint)
                hostKey = TeamAuth.base64Url(TeamAuth.rawPublicKey(TeamAuth.decodePublicKeyPem(hostPublicKeyPem)))
            } catch (_: Exception) {
                return@launch finish(ConnectionError.AUTH)
            }
            open(null)
        }
    }

    private fun requestTicket(previous: Bootstrap?): Bootstrap? {
        stage(ConnectionStage.TICKET)
        try {
            return directory.createBootstrap(hostId, pem, previous?.sessionId)
        } catch (e: TransportError.Http) {
            finish(e.ticketError())
        } catch (_: TransportError.Network) {
            retry(previous, ConnectionError.NETWORK)
        } catch (_: Exception) {
            finish(ConnectionError.BOOTSTRAP)
        }
        return null
    }

    private fun open(previous: Bootstrap?) {
        if (closed.get()) return
        val ticket = previous?.takeIf { resume != null && it.expiresAt > now() }
            ?: requestTicket(previous) ?: return
        if (closed.get()) return
        if (ticket.sessionId != previous?.sessionId) resume = null
        if (ticket.expiresAt <= now()) return finish(ConnectionError.BOOTSTRAP)
        stage(ConnectionStage.SIGNAL)
        val attempt = Attempt(ticket, previous === ticket)
        active = attempt
        try {
            attempt.start()
        } catch (_: Exception) {
            finish(ConnectionError.BOOTSTRAP)
        }
    }

    /** The app came back after [awayMs] in the background: a link that died unnoticed must not go on looking live. */
    fun resumed(awayMs: Long) = live { it.resumed(awayMs) }

    /** The phone moved to another network. The link is repaired in place, and replaced only if that fails. */
    fun networkChanged() = live { it.networkChanged() }

    private fun live(action: (Attempt) -> Unit) {
        scope.launch {
            if (!closed.get()) active?.takeIf { it.authenticated }?.let(action)
        }
    }

    private fun retry(ticket: Bootstrap?, reason: ConnectionError, withinMs: Long = Long.MAX_VALUE) {
        if (active?.authenticated == true || retries >= 1) return finish(reason)
        active?.dispose(reason)
        active = null
        val wait = minOf(250L shl retries++, 5_000L, withinMs)
        scope.launch {
            delay(wait)
            open(ticket)
        }
    }

    private fun finish(error: ConnectionError) {
        if (closed.compareAndSet(false, true)) {
            shutdown(error)
            callback.onError(error)
        }
    }

    private fun shutdown(error: ConnectionError) {
        active?.dispose(error)
        active = null
        resume = null
        scope.cancel()
    }

    override fun close() {
        if (closed.compareAndSet(false, true)) scope.launch { shutdown(ConnectionError.CLOSED) }
    }

    internal fun sendEvent(frame: SyncFrame) {
        val encoded = SyncCodec.encode(frame)
        scope.launch {
            val attempt = active?.takeIf { it.authenticated } ?: return@launch
            if (!closed.get()) attempt.sendEvent(encoded)
        }
    }

    suspend fun request(operation: String, payload: JsonElement, timeoutMillis: Long = 30_000): JsonElement =
        withContext(dispatcher) {
            require(timeoutMillis > 0)
            if (closed.get()) throw ConnectionFailure(ConnectionError.CLOSED)
            val attempt = active?.takeIf { it.authenticated }
                ?: throw ConnectionFailure(ConnectionError.NOT_AUTHENTICATED)
            requestOn(attempt, operation, payload, timeoutMillis)
        }

    private suspend fun requestOn(attempt: Attempt, operation: String, payload: JsonElement, timeoutMillis: Long): JsonElement {
            val id = TeamAuth.randomNonce(16)
            val reply = CompletableDeferred<JsonElement>()
            attempt.pending[id] = reply
            return try {
                attempt.send("request") {
                    put("requestId", id)
                    put("operation", operation)
                    put("payload", payload)
                }
                withTimeoutOrNull(timeoutMillis) { reply.await() } ?: throw ConnectionFailure(ConnectionError.TIMEOUT)
            } catch (_: ProtocolError) {
                throw ConnectionFailure(ConnectionError.PROTOCOL)
            } finally {
                attempt.pending.remove(id)
            }
        }

    private val downloading = Mutex()

    internal suspend fun download(path: String, limit: Int): ByteArray = download(path, limit, null).second

    /** The size and, unless it went [into] a stream, the bytes. A slow link may take as long as it likes, a silent one may not. */
    internal suspend fun download(path: String, limit: Int, into: java.io.OutputStream?, progress: (Int) -> Unit = {}, body: JsonObject? = null, named: Set<String> = emptySet()): Pair<Int, ByteArray> = downloading.withLock {
        withContext(dispatcher) {
            val attempt = active?.takeIf { it.authenticated && !closed.get() }
                ?: throw ConnectionFailure(ConnectionError.NOT_AUTHENTICATED)
            val id = TeamAuth.randomNonce(16)
            val receiver = TeamDownload(id, limit, into)
            val reply = CompletableDeferred<JsonElement>()
            attempt.pending[id] = reply
            attempt.download = receiver
            try {
                attempt.send("request") {
                    put("requestId", id)
                    put("operation", "http.request")
                    putJsonObject("payload") {
                        put("method", if (body == null) "GET" else "POST")
                        put("client", "phone")
                        put("path", path)
                        put("body", body ?: JsonNull)
                        put("capabilities", JsonArray((capabilities + named).map(::JsonPrimitive)))
                    }
                }
                val finished = async {
                    val result = reply.await().jsonObject
                    val status = (result["status"] as? JsonPrimitive)?.intOrNull
                    if (status != 200 && status != 206) throw RpcFailure.Http(status ?: 500)
                    val file = result.getValue("file").jsonObject
                    val bytes = receiver.complete.await()
                    require(file["transferId"] == JsonPrimitive(receiver.transfer) && file["size"] == JsonPrimitive(receiver.size))
                    receiver.size to bytes
                }
                try {
                    while (true) {
                        val before = receiver.received.value
                        val moved = withTimeoutOrNull(TRANSFER_SILENCE) {
                            val more = launch { receiver.received.first { it != before } }
                            try { select { finished.onJoin { true }; more.onJoin { true } } } finally { more.cancel() }
                        }
                        if (finished.isCompleted) break
                        if (moved == null) throw ConnectionFailure(ConnectionError.TIMEOUT)
                        progress(receiver.received.value)
                    }
                    finished.await()
                } finally { finished.cancel() }
            } finally {
                attempt.pending.remove(id)
                attempt.download = null
                if (!receiver.complete.isCompleted) receiver.transfer?.let { runCatching { attempt.fileReply(it, null) } }
            }
        }
    }

    /** One HTTP call whose answer can be a file or plain JSON, whichever the host sends. */
    internal suspend fun exchange(method: String, path: String, body: JsonElement, transfer: Pair<String, String>?, named: Set<String>, limit: Int): HostAnswer = downloading.withLock {
        withContext(dispatcher) {
            val attempt = active?.takeIf { it.authenticated && !closed.get() } ?: throw ConnectionFailure(ConnectionError.NOT_AUTHENTICATED)
            val id = TeamAuth.randomNonce(16)
            val receiver = TeamDownload(id, limit)
            val reply = CompletableDeferred<JsonElement>()
            attempt.pending[id] = reply
            attempt.download = receiver
            try {
                attempt.send("request") {
                    put("requestId", id)
                    put("operation", "http.request")
                    putJsonObject("payload") {
                        put("method", method)
                        put("client", "phone")
                        put("path", path)
                        put("body", body)
                        transfer?.let { (file, mime) -> put("bodyTransferId", file); put("contentType", mime) }
                        put("capabilities", JsonArray((capabilities + named).map(::JsonPrimitive)))
                    }
                }
                withTimeoutOrNull(60_000) {
                    val result = reply.await().jsonObject
                    val status = (result["status"] as? JsonPrimitive)?.intOrNull ?: 502
                    val file = result["file"] as? JsonObject
                    if (file == null) HostAnswer(status, result["body"] ?: JsonNull, null, null)
                    else HostAnswer(status, JsonNull, (file["mimeType"] as? JsonPrimitive)?.contentOrNull, receiver.complete.await())
                } ?: throw ConnectionFailure(ConnectionError.TIMEOUT)
            } finally {
                attempt.pending.remove(id)
                attempt.download = null
                if (!receiver.complete.isCompleted) receiver.transfer?.let { runCatching { attempt.fileReply(it, null) } }
            }
        }
    }

    /** The stream that sets up a view of the server's screen. Picture and sound go straight between the page and the host. */
    internal suspend fun openScreenStream(path: String, text: (String) -> Unit, binary: (ByteArray) -> Unit, end: (String?) -> Unit): ScreenStream {
        val stream = TeamAuth.randomNonce(16)
        val opened = CompletableDeferred<Unit>()
        val attempt = withContext(dispatcher) {
            val current = active?.takeIf { it.authenticated && !closed.get() } ?: throw ConnectionFailure(ConnectionError.NOT_AUTHENTICATED)
            current.browserStreams[stream] = BrowserStream(opened, Mailbox(Mailbox.CONFLATED), text, binary, end)
            current.desktop(stream, "open", "path", path)
            current
        }
        suspend fun close() = withContext(NonCancellable + dispatcher) {
            attempt.browserStreams.remove(stream)
            if (active === attempt && !closed.get()) runCatching { attempt.desktop(stream, "close") }
        }
        try {
            if (withTimeoutOrNull(8_000) { opened.await(); true } != true) throw ConnectionFailure(ConnectionError.TIMEOUT)
        } catch (e: Exception) { close(); throw e }
        return object : ScreenStream {
            override suspend fun send(text: String) = withContext(dispatcher) { if (active === attempt && !closed.get()) attempt.desktop(stream, "text", "data", text) }
            override suspend fun send(bytes: ByteArray) = withContext(dispatcher) { if (active === attempt && !closed.get()) attempt.desktopBytes(screenFrame(stream, bytes)) }
            override suspend fun close() = close()
        }
    }

    private val uploading = Mutex()

    internal suspend fun upload(name: String, mime: String, bytes: ByteArray, progress: (Float) -> Unit): String =
        upload(name, mime, UploadSource(bytes), progress)

    internal suspend fun upload(name: String, mime: String, source: UploadSource, progress: (Float) -> Unit): String =
        uploading.withLock {
            require(source.size in 1..OPENBOT_ATTACHMENT_BYTES)
            require(name.isNotBlank() && name.length <= 255 && mime.length in 1..255)
            val digest = withContext(io) {
                val hash = MessageDigest.getInstance("SHA-256")
                source.open().use { input ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        hash.update(buffer, 0, read)
                    }
                }
                hash.digest().joinToString("") { "%02x".format(it) }
            }
            withContext(io) { source.open() }.use { input ->
                withContext(dispatcher) {
                    val attempt = active?.takeIf { it.authenticated && !closed.get() }
                        ?: throw ConnectionFailure(ConnectionError.NOT_AUTHENTICATED)
                    attempt.upload(name, mime, source.size, input, digest, progress)
                }
            }
        }

    internal suspend fun browserStream(path: String, acks: Boolean, ready: (suspend (JsonObject) -> Unit) -> Unit,
        note: (String) -> Unit = {}, frame: suspend (BrowserFrame) -> Unit) {
        val stream = TeamAuth.randomNonce(16)
        val opened = CompletableDeferred<Unit>()
        val frames = Mailbox<BrowserFrame>(Mailbox.CONFLATED)
        val attempt = withContext(dispatcher) {
            val current = active?.takeIf { it.authenticated && !closed.get() }
                ?: throw ConnectionFailure(ConnectionError.NOT_AUTHENTICATED)
            current.browserStreams[stream] = BrowserStream(opened, frames, note)
            current.desktop(stream, "open", "path", path)
            current
        }
        try {
            if (withTimeoutOrNull(8_000) { opened.await(); true } != true) throw ConnectionFailure(ConnectionError.TIMEOUT)
            ready { input ->
                withContext(dispatcher) {
                    if (active === attempt && !closed.get()) attempt.desktop(stream, "text", "data", input.toString())
                }
            }
            for (image in frames) {
                frame(image)
                // The host holds back frames until the last ones are drawn, so a slow link never falls behind.
                if (acks) withContext(dispatcher) {
                    if (active === attempt && !closed.get()) attempt.desktop(stream, "text", "data", buildJsonObject {
                        put("type", "ack")
                        put("sequence", image.sequence)
                    }.toString())
                }
            }
        } finally {
            withContext(NonCancellable + dispatcher) {
                attempt.browserStreams.remove(stream)
                frames.cancel()
                if (active === attempt && !closed.get()) runCatching { attempt.desktop(stream, "close") }
            }
        }
    }

    private class BrowserStream(val opened: CompletableDeferred<Unit>, val frames: Mailbox<BrowserFrame>, val note: (String) -> Unit,
        val raw: ((ByteArray) -> Unit)? = null, val end: (String?) -> Unit = {}) {
        fun close(reason: String? = null) {
            val error = if (reason.isNullOrBlank()) ConnectionFailure(ConnectionError.CLOSED) else BrowserViewEnded(reason)
            opened.completeExceptionally(error)
            frames.close(error)
            end(reason)
        }
    }

    private inner class Attempt(var ticket: Bootstrap, val resuming: Boolean) : TeamPeer.Callback {
        /** The current Signal socket. A live link outlasts it: a lost one is renewed beside the link. */
        private var signal: SignalSocket? = null
        private var signalReady = false
        private var signalJob: Job? = null
        private var signalFailures = 0
        private var signalPause = 0L
        private var ticketSpent = false
        /** The connection the next first hello continues, after a move to another Signal server. */
        private var continues: String? = null
        private var hostWaiting = false
        private var hostWait: Job? = null
        private var hostTicketWait = HOST_TICKET_WAIT
        private var turnRefresh: Job? = null
        private var recovery: Job? = null
        private var restartOnReady = false
        private var restarts = 0
        /** Between a new offer and its applied answer, the host's candidates belong to the answer still on its way. */
        private var awaitingAnswer = false
        private var offered = false
        private var linked = true
        private var probing = false
        private var received = 0L
        private var stall: Job? = null
        private var stalled = false
        private var peer: ConnectionPeer? = null
        private lateinit var id: String
        private val localIce = mutableListOf<IceCandidate>()
        private val remoteIce = mutableListOf<IceCandidate>()
        private var localFingerprint: String? = null
        private var remoteFingerprint: String? = null
        private val opened = mutableSetOf<Channel>()
        private var decoders = Channel.entries.associateWith { WebRtcPayload() }
        private var relay: TeamRelay? = null
        private var relayAvailable = false
        private var relayRequested = false
        private var relayed = false
        private var iceFailed = false
        private var grace: Job? = null

        fun sendEvent(text: String) = sendText(Channel.EVENTS, text)
        private fun sendText(channel: Channel, text: String) {
            if (relayed) checkNotNull(relay).send(channel, text) else peer!!.sendText(channel, text)
        }

        var download: TeamDownload? = null

        fun fileReply(transfer: String, received: Int?) {
            sendText(Channel.FILES, TeamFraming.encode(buildJsonObject {
                put("version", 2)
                put("transferId", transfer)
                put("type", if (received == null) "file-cancel" else "file-ack")
                if (received == null) put("reason", "Download stopped") else put("receivedThrough", received)
            }))
        }

        private fun receiveFile(frame: JsonObject) {
            val id = frame.value("transferId")
            val target = download
            if (target == null || (target.transfer != id && frame["requestId"] != JsonPrimitive(target.request))) {
                if (frame.value("type") == "file-open") fileReply(id, null) else callback.onFile(frame)
                return
            }
            try {
                when (frame.value("type")) {
                    "file-open" -> { target.open(frame); fileReply(id, 0) }
                    "file-complete" -> target.finish()
                    "file-cancel" -> throw IOException("Download stopped")
                }
            } catch (e: Exception) {
                target.complete.completeExceptionally(e)
                pending[target.request]?.completeExceptionally(e)
                if (frame.value("type") != "file-cancel") fileReply(id, null)
            }
        }

        private fun receiveChunk(chunk: TeamFileChunk) {
            val target = download?.takeIf { it.transfer == chunk.transferId } ?: return callback.onChunk(chunk)
            try {
                fileReply(chunk.transferId, target.append(chunk))
            } catch (e: Exception) {
                target.complete.completeExceptionally(e)
                pending[target.request]?.completeExceptionally(e)
                fileReply(chunk.transferId, null)
            }
        }

        private val uploads = mutableMapOf<String, Mailbox<Long>>()

        suspend fun upload(name: String, mime: String, size: Int, input: java.io.InputStream, digest: String, progress: (Float) -> Unit): String {
            val transfer = TeamAuth.randomNonce(16)
            val replies = Mailbox<Long>(Mailbox.CONFLATED)
            uploads[transfer] = replies
            fun control(type: String, fields: JsonObjectBuilder.() -> Unit = {}) =
                sendText(Channel.FILES, TeamFraming.encode(buildJsonObject {
                    put("version", 2)
                    put("type", type)
                    put("transferId", transfer)
                    fields()
                }))
            suspend fun awaitOffset(minimum: Int) = withTimeout(60_000) {
                while (true) {
                    val received = replies.receive()
                    if (received < 0 || received > size) throw IOException("The host rejected the attachment")
                    if (received >= minimum) break
                }
            }
            var complete = false
            try {
                control("file-open") {
                    put("name", name)
                    put("mimeType", mime)
                    put("size", size)
                    put("sha256", digest)
                }
                awaitOffset(0)
                var offset = 0
                for (boundary in uploadBoundaries(size)) {
                    // One window at a time, off the connection's own thread.
                    val start = offset
                    val window = withContext(io) { ByteArray(boundary - start).also { java.io.DataInputStream(input).readFully(it) } }
                    while (offset < boundary) {
                        currentCoroutineContext().ensureActive()
                        val end = minOf(offset + UPLOAD_CHUNK_BYTES, boundary)
                        val chunk = TeamFraming.encodeChunk(TeamFileChunk(transfer, offset.toLong(), window.copyOfRange(offset - start, end - start)))
                        val limit = if (relayed) SignalCodec.MAX_TEAM_RELAY_FRAME_BYTES - 17 else TeamFraming.MAX_BINARY_FRAME_BYTES
                        webRtcFragments(chunk, limit, kotlin.random.Random.nextInt(), binary = true).forEach { frame ->
                            if (relayed) checkNotNull(relay).sendBinary(Channel.FILES, frame)
                            else checkNotNull(peer).sendBinary(Channel.FILES, frame)
                        }
                        offset = end
                    }
                    awaitOffset(boundary)
                    progress(boundary.toFloat() / size)
                }
                control("file-complete")
                complete = true
                return transfer
            } finally {
                uploads.remove(transfer)
                replies.cancel()
                if (!complete && active === this && !closed.get()) {
                    runCatching { control("file-cancel") { put("reason", "Upload interrupted") } }
                }
            }
        }

        val browserStreams = mutableMapOf<String, BrowserStream>()

        fun desktop(id: String, type: String, field: String? = null, value: String? = null) =
            sendText(Channel.DESKTOP, buildJsonObject {
                put("streamId", id)
                put("type", type)
                field?.let { put(it, value) }
            }.toString())

        fun desktopBytes(bytes: ByteArray) {
            // A frame of this size goes whole over either link. The setup messages are far smaller.
            if (relayed) checkNotNull(relay).sendBinary(Channel.DESKTOP, bytes) else peer!!.sendBinary(Channel.DESKTOP, bytes)
        }

        private fun browserBinary(bytes: ByteArray) {
            browserStreams.forEach { (key, stream) ->
                val raw = stream.raw
                if (raw != null) screenBytes(bytes, key)?.let(raw)
                else if (stream.opened.isCompleted) browserFrame(bytes, key)?.let { stream.frames.trySend(it) }
            }
        }

        private fun requestRelay() {
            if (!relayAvailable || relayRequested || nonce != null && !stalled || authenticated) return
            relayRequested = true
            stage(ConnectionStage.RELAY)
            signal(TeamRelayRequest(id))
        }

        private fun peerFailed() {
            if (relayed) return
            if (nonce != null && !authenticated && relay != null) return fallBack()
            if (!relayAvailable || nonce != null) return retry(ticket, ConnectionError.PEER)
            iceFailed = true
            requestRelay()
        }

        private fun relayLost() {
            relay = null
            relayAvailable = false
            if (relayed || iceFailed || stalled) retry(ticket, ConnectionError.PEER)
        }

        /** The direct link opened and then went quiet during the identity check. */
        private fun fallBack() {
            if (authenticated || relayed) return
            stalled = true
            relay?.promote() ?: run {
                if (relayAvailable && !relayRequested) requestRelay()
                else if (relay == null && !relayRequested) retry(ticket, ConnectionError.AUTH_TIMEOUT)
            }
        }

        private fun startRelay(grant: String) {
            if (!relayRequested || relay != null || nonce != null && !stalled || authenticated) return
            relay = TeamRelay(scope, id, select = { binding ->
                if (authenticated || active !== this || closed.get()) TeamRelay.Choice.DROP
                // The direct link is being checked. Keep the relay ready in case that stalls.
                else if (nonce != null && !stalled) TeamRelay.Choice.HOLD
                else {
                    relayed = true
                    nonce = null
                    hostNonce = null
                    stall?.cancel()
                    events.clear()
                    eventBytes = 0
                    decoders = Channel.entries.associateWith { WebRtcPayload() }
                    grace?.cancel()
                    peer?.dispose()
                    peer = null
                    localFingerprint = binding.localFingerprint
                    remoteFingerprint = binding.remoteFingerprint
                    authenticate()
                    TeamRelay.Choice.USE
                }
            }, receive = { channel, data, binary ->
                if (active === this && !closed.get()) receive(channel, data, binary)
            }, lost = ::relayLost)
            relay!!.start(sockets, ticket.signalUrl, grant)
        }
        private var nonce: String? = null
        private var hostNonce: String? = null
        private val events = ArrayDeque<Pair<JsonObject, Int>>()
        private var eventBytes = 0
        val pending = mutableMapOf<String, CompletableDeferred<JsonElement>>()
        var authenticated = false
            private set

        // Signal consumes initial tickets once. resumeFrom accompanies a fresh ticket only.
        fun start() = openSignal(if (resuming) Hello(checkNotNull(resume), waitForHost = true)
            else Hello(ticket.ticket, resume, waitForHost = true))

        private fun openSignal(hello: Hello) {
            signal?.socket?.cancel()
            signalReady = false
            val next = SignalSocket()
            signal = next
            next.socket = sockets.newWebSocket(Request.Builder().url(ticket.signalUrl).build(), next)
            // OkHttp queues messages until the upgrade completes.
            signal(hello)
        }

        fun dispose(reason: ConnectionError) {
            signal?.socket?.cancel()
            signal = null
            for (job in listOf(signalJob, hostWait, turnRefresh, recovery, grace, stall)) job?.cancel()
            relay?.close()
            peer?.dispose()
            browserStreams.values.forEach { it.close() }
            browserStreams.clear()
            uploads.values.forEach { it.close(ConnectionFailure(reason)) }
            uploads.clear()
            pending.values.forEach { it.completeExceptionally(ConnectionFailure(reason)) }
            pending.clear()
            download?.complete?.completeExceptionally(ConnectionFailure(reason))
            events.clear()
        }

        private fun post(action: () -> Unit) {
            scope.launch {
                if (closed.get() || active !== this@Attempt) return@launch
                try {
                    action()
                } catch (_: Exception) {
                    finish(ConnectionError.PROTOCOL)
                }
            }
        }

        private fun signal(message: Client): Boolean {
            val current = signal
            if (current != null && current.socket.send(SignalCodec.encode(message))) return true
            if (current == null) return false
            signalLost(current)
            return false
        }

        /** Callbacks of a replaced socket never reach the session. */
        private inner class SignalSocket : WebSocketListener() {
            lateinit var socket: WebSocket
            var refusal: String? = null

            private fun on(action: () -> Unit) = post {
                if (signal === this) try { action() } catch (e: Exception) {
                    // Signal only helps a live link. What it says wrong must not end one.
                    if (!authenticated) throw e
                    signalLost(this)
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = on { signalLost(this) }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = on {
                if (code == 1008 && refusal == null) refusal = "rate_limited"
                signalLost(this)
            }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = onClosing(webSocket, code, reason)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = on { throw ProtocolError.InvalidSignal() }
            override fun onMessage(webSocket: WebSocket, text: String) = on { receive(SignalCodec.decode(text)) }
        }

        private fun signalLost(source: SignalSocket) {
            if (signal !== source) return
            source.socket.cancel()
            signal = null
            signalReady = false
            if (!authenticated && !hostWaiting)
                return if (source.refusal == "rate_limited") finish(ConnectionError.RATE_LIMITED) else retry(ticket, ConnectionError.NETWORK)
            if (source.refusal == "rate_limited") {
                // One to five minutes, growing while Signal keeps refusing.
                val most = (signalPause * 3).coerceIn(2 * RATE_LIMIT_PAUSE, 5 * RATE_LIMIT_PAUSE)
                signalPause = RATE_LIMIT_PAUSE + (random() * (most - RATE_LIMIT_PAUSE)).toLong()
                renewSignal(signalPause)
            } else renewSignal(((500L shl minOf(signalFailures++, 6)) * (0.5 + random() / 2)).toLong().coerceAtMost(30_000))
        }

        /** Opens Signal again beside the link, or in the host's queue. [move] asks the directory where the host is now. */
        private fun renewSignal(after: Long, move: Boolean = false) {
            signalJob?.cancel()
            signalJob = scope.launch {
                delay(after)
                val spent = ticketSpent || resume == null || signalFailures >= 3
                if (!move && !spent) return@launch openSignal(Hello(checkNotNull(resume), waitForHost = true))
                val held = ticket
                val fresh = try {
                    withContext(io) { directory.createBootstrap(hostId, pem, held.sessionId) }
                } catch (e: TransportError.Http) {
                    val error = e.ticketError()
                    // The directory's word that this person or phone is out ends the session. Its own trouble doesn't.
                    if (error != ConnectionError.BOOTSTRAP && error != ConnectionError.RATE_LIMITED) return@launch finish(error)
                    if (error == ConnectionError.RATE_LIMITED) signalPause = maxOf(signalPause, RATE_LIMIT_PAUSE)
                    null
                } catch (_: TransportError) { null }
                if (closed.get() || active !== this@Attempt) return@launch
                if (fresh != null && fresh.sessionId != held.sessionId) {
                    scope.launch(io) { runCatching { directory.endSession(fresh.sessionId) } }
                    return@launch if (hostWaiting) retry(null, ConnectionError.SESSION_ENDED) else renewSignal(5 * RATE_LIMIT_PAUSE, move)
                }
                if (fresh == null) {
                    if (signal != null) return@launch // The old Signal still serves until it closes.
                    return@launch renewSignal(maxOf(signalPause, (2_000L shl minOf(signalFailures++, 5)).coerceAtMost(60_000)), move)
                }
                val moved = fresh.signalUrl != ticket.signalUrl
                ticket = fresh
                ticketSpent = false
                signalFailures = 0
                if (signal != null && !moved && !move) return@launch
                val from = resume ?: continues
                resume = null
                continues = from
                openSignal(Hello(fresh.ticket, from, waitForHost = true))
            }
        }

        private fun receive(message: Server) {
            if (message is ChannelRelay && (relayed || message.channel != "team" || !matches(message.connectionId))) return
            when (message) {
                is HostWaiting -> {
                    settled(message.resumeToken)
                    waitForHost()
                }
                is TeamRelayGrant -> if (matches(message.connectionId)) startRelay(message.grant)
                is TeamRelayUnavailable -> if (matches(message.connectionId) && !relayed) relayLost()
                is Ready -> ready(message)
                is Answer -> {
                    // A late answer to an offer that a newer one replaced.
                    if (authenticated && !awaitingAnswer) return
                    check(localFingerprint != null && awaitingAnswer && offered)
                    offered = false
                    peer!!.applyAnswer(message.sdp)
                }
                is IceCandidate -> if (remoteFingerprint == null || awaitingAnswer) {
                    check(remoteIce.size < 256)
                    remoteIce += message
                } else peer!!.addIceCandidate(message)
                is IceRestart -> if (authenticated) restartIce()
                is Disconnect -> if (matches(message.connectionId)) retry(ticket, ConnectionError.PEER)
                is GoAway -> if (authenticated) renewSignal((random() * message.withinMs).toLong(), move = true)
                    else retry(ticket, ConnectionError.GO_AWAY, message.withinMs)
                is SessionsEnded -> if (ticket.sessionId in message.sessionIds) finish(ConnectionError.SESSION_ENDED)
                is SignalError -> if (message.connectionId == null || matches(message.connectionId)) refused(message.code)
                else -> Unit
            }
        }

        private fun settled(token: String) {
            resume = token
            continues = null
            signalFailures = 0
            signalPause = 0
        }

        private fun refused(code: String) {
            signal?.refusal = code
            when (code) {
                // Signal also revokes individual remote sessions while the account stays valid.
                "session_revoked" -> return finish(ConnectionError.SESSION_ENDED)
                "permission_denied" -> return finish(ConnectionError.PERMISSION_DENIED)
            }
            if (!authenticated && !hostWaiting) return finish(when (code) {
                in SignalCodec.ERROR_CODES -> ConnectionError.valueOf(code.uppercase())
                else -> ConnectionError.HOST_BUSY // A newer Signal's word for trouble we can't name. Try again later.
            })
            if (code == "authentication_required" || resume == null) {
                ticketSpent = true
                resume = null
            }
            // Only Signal lost the host. Ask the host itself before believing that it is gone.
            if (code == "host_unavailable" && authenticated) probe()
            signal?.let(::signalLost)
        }

        /** The host is away. Stay in Signal's queue instead of asking for a new ticket again and again. */
        private fun waitForHost() {
            stage(ConnectionStage.HOST)
            val first = !hostWaiting
            hostWaiting = true
            if (first) {
                hostTicketWait = HOST_TICKET_WAIT
                callback.onHostWaiting(true)
            }
            hostWait?.cancel()
            hostWait = scope.launch {
                var renewed = 0L
                while (true) {
                    val step = minOf(hostTicketWait, HOST_SIGNAL_WAIT)
                    delay(around(step))
                    renewed += step
                    if (renewed >= hostTicketWait) {
                        // The host may have come back on another Signal server.
                        renewed = 0
                        hostTicketWait = (hostTicketWait * 2).coerceAtMost(HOST_TICKET_WAIT_MOST)
                        renewSignal(0, move = true)
                    } else renewSignal(0)
                }
            }
        }

        private fun around(ms: Long) = (ms * (0.7 + random() * 0.6)).toLong()

        private fun ready(message: Ready) {
            if (hostWaiting) {
                hostWaiting = false
                hostWait?.cancel()
                callback.onHostWaiting(false)
            }
            settled(message.resumeToken)
            signalReady = true
            if (!::id.isInitialized) {
                stage(ConnectionStage.ICE)
                id = requireNotNull(message.connectionId)
                relayAvailable = "team-relay-v1" in message.capabilities
                if (relayAvailable) scope.launch {
                    delay(1_200)
                    post { requestRelay() }
                }
                awaitingAnswer = true
                peer = createPeer(message, this)
                return refreshTurn()
            }
            val renewed = message.connectionId != null && message.connectionId != id
            if (relayed || !authenticated) {
                if (renewed) retry(ticket, ConnectionError.PEER)
                return
            }
            message.connectionId?.let { id = it }
            peer?.refreshServers(message)
            refreshTurn()
            // A relayed link must move to the new TURN credentials before the old ones end.
            if (restartOnReady || !linked || message.connectionId == null) restartIce()
        }

        /** TURN credentials last an hour. A relayed link would end with them. */
        private fun refreshTurn() {
            turnRefresh?.cancel()
            turnRefresh = scope.launch {
                delay(TURN_REFRESH)
                while (true) {
                    if (authenticated && !relayed && signalReady) post { signal(TurnRefresh(id)) }
                    delay(60_000)
                }
            }
        }

        private fun restartIce() {
            if (relayed || !authenticated) return
            val link = peer ?: return
            if (!signalReady) {
                restartOnReady = true
                return
            }
            // The host accepts ten repairs of one link.
            if (restarts >= 10) return finish(ConnectionError.PEER)
            restarts++
            restartOnReady = false
            awaitingAnswer = true
            offered = false
            localIce.clear()
            remoteIce.clear()
            link.restartIce()
        }

        /** Repairs an interrupted link in place. [grace] replaces the session only when that hasn't worked in time. */
        private fun recover(after: Long) {
            if (grace?.isActive != true) grace = scope.launch {
                delay(LINK_GRACE)
                post { if (!linked) if (authenticated) finish(ConnectionError.PEER) else peerFailed() }
            }
            if (!authenticated || relayed || recovery?.isActive == true) return
            recovery = scope.launch {
                delay(after)
                post {
                    if (signalReady) restartIce() else {
                        restartOnReady = true
                        renewSignal(0)
                    }
                }
                delay(8_000)
                post {
                    restartOnReady = true
                    renewSignal(0)
                }
            }
        }

        fun resumed(awayMs: Long) {
            when {
                // Signal and the host have both given this connection up by now.
                awayMs >= LOST_AFTER -> return finish(ConnectionError.PEER)
                relayed -> Unit
                !linked -> recover(0)
                awayMs >= 30_000 || signal == null -> renewSignal(0)
            }
            probe()
        }

        fun networkChanged() {
            if (!relayed) {
                restartOnReady = true
                renewSignal(0)
            }
            probe()
        }

        /** Asks the host for a small answer. Anything from it proves the link; silence replaces the session. */
        private fun probe() {
            if (probing || !authenticated) return
            probing = true
            val before = received
            scope.launch {
                val silent = try {
                    requestOn(this@Attempt, "http.request", buildJsonObject {
                        put("client", "phone")
                        put("method", "GET")
                        put("path", "/v1/compatibility")
                        put("body", JsonNull)
                        put("capabilities", JsonArray(capabilities.map(::JsonPrimitive)))
                    }, PROBE_WAIT)
                    false
                } catch (e: CancellationException) { throw e }
                catch (e: ConnectionFailure) { e.error == ConnectionError.TIMEOUT && received == before }
                catch (_: Exception) { false }
                probing = false
                if (silent) post { if (!relayed && !linked) Unit else finish(ConnectionError.PEER) }
            }
        }

        private fun matches(connectionId: String?) = ::id.isInitialized && connectionId == id

        private fun rtc(action: () -> Unit) = post { if (!relayed) action() }

        override fun onLocalOffer(sdp: String, fingerprint: String) = rtc {
            if (localFingerprint == null) localFingerprint = fingerprint
            else {
                check(authenticated && fingerprint == localFingerprint)
                if (!signalReady) {
                    restartOnReady = true
                    return@rtc
                }
            }
            offered = true
            if (!signal(Offer(id, "team", sdp))) return@rtc
            for (candidate in localIce) if (!signal(candidate)) return@rtc
            localIce.clear()
        }

        override fun onIceCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) = rtc {
            val ice = IceCandidate(id, "team", candidate, sdpMid, sdpMLineIndex)
            if (localFingerprint == null || awaitingAnswer && !offered && remoteFingerprint != null) localIce += ice else signal(ice)
        }

        override fun onAnswerApplied(fingerprint: String) = rtc {
            check(awaitingAnswer)
            awaitingAnswer = false
            if (remoteFingerprint != null) {
                // A repair keeps the identity that was proved. Another certificate is another host.
                if (fingerprint != remoteFingerprint) return@rtc finish(ConnectionError.PEER)
                remoteIce.forEach(peer!!::addIceCandidate)
                remoteIce.clear()
                return@rtc
            }
            remoteFingerprint = fingerprint
            remoteIce.forEach(peer!!::addIceCandidate)
            remoteIce.clear()
            authenticate()
        }

        override fun onConnectionState(state: TeamPeer.State) = rtc {
            when (state) {
                TeamPeer.State.CLOSED -> peerFailed()
                TeamPeer.State.FAILED -> if (authenticated) {
                    linked = false
                    recover(0)
                } else peerFailed()
                TeamPeer.State.DISCONNECTED -> {
                    linked = false
                    recover(2_000)
                }
                TeamPeer.State.CONNECTED, TeamPeer.State.COMPLETED -> {
                    linked = true
                    grace?.cancel()
                    recovery?.cancel()
                }
                else -> Unit
            }
        }
        override fun onIceState(state: TeamPeer.State) = onConnectionState(state)
        override fun onClose(channel: Channel) = rtc {
            opened.remove(channel)
            peerFailed()
        }
        override fun onError(error: PeerError) = rtc {
            // A repair that failed leaves the link as it was. Its grace period decides.
            if (authenticated && error in setOf(PeerError.ICE, PeerError.OFFER, PeerError.ANSWER)) {
                awaitingAnswer = false
                if (!linked) recover(0)
            } else peerFailed()
        }
        override fun onBufferedAmount(channel: Channel, bytes: Long) = Unit
        override fun onOpen(channel: Channel) = rtc {
            if (opened.add(channel)) authenticate()
        }

        fun send(type: String, fields: JsonObjectBuilder.() -> Unit) {
            sendText(Channel.RPC, TeamFraming.encode(buildJsonObject {
                put("version", TeamFraming.VERSION)
                put("type", type)
                fields()
            }))
        }

        private fun transcript(host: String?) = TeamAuth.transcript(hostId, ticket.sessionId, ticket.ticket,
            pem, nonce!!, host, localFingerprint!!, remoteFingerprint!!)

        private fun authenticate() {
            if (remoteFingerprint == null || nonce != null) return
            // v0.92 publishes the host binding only after all four channels open.
            if (!relayed && opened.size != Channel.entries.size) {
                if (!relayRequested && timeoutReason != ConnectionError.CHANNELS_TIMEOUT) stage(ConnectionStage.CHANNELS)
                return
            }
            if (ticket.expiresAt - now() <= 60_000) {
                val fresh = requestTicket(ticket) ?: return
                if (closed.get()) return
                if (fresh.sessionId != ticket.sessionId || fresh.expiresAt <= now())
                    return finish(ConnectionError.AUTHENTICATION_REQUIRED)
                ticket = fresh
            }
            stage(ConnectionStage.AUTH)
            nonce = TeamAuth.randomNonce(32)
            send("auth-init") {
                put("ticket", ticket.ticket)
                put("clientPublicKey", pem)
                put("clientNonce", nonce)
                put("signature", TeamAuth.sign(identity.private, transcript(null)))
            }
            if (!relayed) stall = scope.launch {
                delay(AUTH_STALL)
                post { if (relayAvailable) fallBack() }
            }
        }

        override fun onBinary(channel: Channel, bytes: ByteArray) = rtc {
            receive(channel, bytes, true)
        }

        override fun onText(channel: Channel, text: String) = rtc {
            received++
            textFrame(channel, text)
        }

        private fun receive(channel: Channel, bytes: ByteArray, binary: Boolean) {
            received++
            if (!authenticated && (channel == Channel.DESKTOP || channel == Channel.FILES)) return
            if (channel == Channel.DESKTOP && browserStreams.isEmpty()) return
            if (!binary) return textFrame(channel, bytes.decodeToString(throwOnInvalidSequence = true))
            if (channel == Channel.DESKTOP && bytes.size >= 4 && java.nio.ByteBuffer.wrap(bytes).int == 0x4f424431)
                return browserBinary(bytes)
            if (channel == Channel.FILES && bytes.firstOrNull()?.toInt() == TeamFraming.VERSION)
                return receiveChunk(TeamFraming.decodeChunk(bytes))
            val frame = decoders.getValue(channel).accept(bytes) ?: return
            if (frame.binary) {
                when (channel) {
                    Channel.DESKTOP -> browserBinary(frame.bytes)
                    Channel.FILES -> receiveChunk(TeamFraming.decodeChunk(frame.bytes))
                    else -> error("Unexpected Team binary frame")
                }
            } else textFrame(channel, frame.bytes.decodeToString(throwOnInvalidSequence = true))
        }

        private fun textFrame(channel: Channel, text: String) {
            if (!authenticated && (channel == Channel.DESKTOP || channel == Channel.FILES)) return
            if (channel == Channel.DESKTOP) {
                if (browserStreams.isEmpty()) return
                val signal = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: return
                val stream = (signal["streamId"] as? JsonPrimitive)?.content?.let(browserStreams::get) ?: return
                when ((signal["type"] as? JsonPrimitive)?.content) {
                    "opened" -> stream.opened.complete(Unit)
                    "text" -> (signal["data"] as? JsonPrimitive)?.contentOrNull?.let(stream.note)
                    "close" -> stream.close((signal["reason"] as? JsonPrimitive)?.contentOrNull)
                    "error" -> stream.close((signal["message"] as? JsonPrimitive)?.contentOrNull)
                }
                return
            }
            val frame = TeamFraming.decode(text)
            val type = frame.value("type")
            when (channel) {
                Channel.RPC -> rpc(type, frame)
                Channel.EVENTS -> {
                    check(type == "event" || type.startsWith("event-"))
                    if (authenticated) callback.onEvent(frame, text.length) else {
                        // The host may send its backlog before it confirms us. A dropped event would be a gap later.
                        if (events.size >= EARLY_EVENTS || eventBytes + text.length > EVENT_BACKLOG)
                            return retry(ticket, ConnectionError.PROTOCOL)
                        events.addLast(frame to text.length)
                        eventBytes += text.length
                    }
                }
                Channel.DESKTOP -> Unit
                Channel.FILES -> {
                    check(type.startsWith("file-"))
                    val upload = uploads[frame.value("transferId")]
                    if (upload != null) {
                        when (type) {
                            "file-ack" -> upload.trySend(frame.getValue("receivedThrough").jsonPrimitive.long)
                            "file-cancel" -> upload.close(IOException("The host rejected the attachment"))
                        }
                    } else receiveFile(frame)
                }
            }
        }

        private fun rpc(type: String, frame: JsonObject) {
            if (type == "response" && authenticated) {
                val reply = pending.remove(frame.value("requestId")) ?: return
                val result = frame["result"]
                if (result != null) reply.complete(result)
                else with(frame.getValue("error").jsonObject) {
                    reply.completeExceptionally(ConnectionFailure(ConnectionError.RPC, value("code"),
                        getValue("retryable").jsonPrimitive.boolean, get("status")?.jsonPrimitive?.long))
                }
                return
            }
            if (authenticated || nonce == null || frame["clientNonce"] != JsonPrimitive(nonce))
                return finish(ConnectionError.AUTH)
            val host = frame.value("hostNonce")
            when {
                type == "auth-ready" && hostNonce == null && TeamAuth.verify(hostKey, transcript(host), frame.value("signature")) -> {
                    hostNonce = host
                    stage(ConnectionStage.CONFIRM)
                    send("auth-complete") {
                        put("clientNonce", nonce)
                        put("hostNonce", host)
                        putJsonObject("compatibilityRequest") {
                            put("client", "phone")
                            put("capabilities", JsonArray(capabilities.map(::JsonPrimitive)))
                        }
                    }
                }
                type == "auth-confirmed" && hostNonce == host -> {
                    authenticated = true
                    stall?.cancel()
                    if (!relayed) {
                        relay?.close()
                        relay = null
                    }
                    callback.onAuthenticated(frame["compatibility"] as? JsonObject)
                    while (events.isNotEmpty() && !closed.get()) events.removeFirst().let { (event, size) -> callback.onEvent(event, size) }
                }
                else -> finish(ConnectionError.AUTH)
            }
        }
    }
}

private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content

private fun peerFactory(context: Context): (Ready, TeamPeer.Callback) -> ConnectionPeer =
    { ready, callback -> TeamPeer(callback).apply { createOffer(context, ready) } }


private fun TransportError.Http.ticketError() = when {
    status == 401 -> ConnectionError.SESSION_REVOKED
    code in setOf("membership_not_found", "host_not_found") -> ConnectionError.ACCESS_REMOVED
    status == 403 -> ConnectionError.PERMISSION_DENIED
    status == 429 -> ConnectionError.RATE_LIMITED
    else -> ConnectionError.BOOTSTRAP
}

private const val RATE_LIMIT_PAUSE = 60_000L
private const val HOST_SIGNAL_WAIT = 60_000L
private const val HOST_TICKET_WAIT = 10_000L
private const val HOST_TICKET_WAIT_MOST = 5 * 60_000L
private const val TURN_REFRESH = 45 * 60_000L
private const val LINK_GRACE = 15_000L
private const val AUTH_STALL = 5_000L
private const val PROBE_WAIT = 10_000L
/** Signal's idle close, its 30 second grace and a margin. */
internal const val LOST_AFTER = 160_000L
private const val EARLY_EVENTS = 1_024
/** The host sends at most 8 million waiting characters in one go. */
internal const val EVENT_BACKLOG = 16 * 1024 * 1024

/** The host's own limit for one file (packages/contracts/src/input-limits.ts). */
internal const val OPENBOT_ATTACHMENT_BYTES = 100 * 1024 * 1024
private const val TRANSFER_SILENCE = 60_000L
private const val UPLOAD_CHUNK_BYTES = 30 * 1024

// v0.92 acknowledges each MiB and the final byte. Keep batches below the Team channel's buffer limit.
internal fun uploadBoundaries(size: Int): Sequence<Int> {
    val window = ((1024 * 1024 + UPLOAD_CHUNK_BYTES - 1) / UPLOAD_CHUNK_BYTES) * UPLOAD_CHUNK_BYTES
    return (window until size step window).asSequence() + sequenceOf(size)
}
