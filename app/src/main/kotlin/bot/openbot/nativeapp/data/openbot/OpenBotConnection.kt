package bot.openbot.nativeapp.data.openbot

import android.content.Context
import io.github.ichiro786.openbotnative.data.openbot.capabilities
import io.github.ichiro786.openbotnative.protocol.openbot.SyncCodec
import io.github.ichiro786.openbotnative.protocol.openbot.SyncFrame
import bot.openbot.nativeapp.data.openbot.TeamPeer.Channel
import bot.openbot.nativeapp.protocol.openbot.*
import bot.openbot.nativeapp.protocol.openbot.SignalMessage.*
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel as Mailbox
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
    fun dispose()
}

enum class ConnectionError {
    BOOTSTRAP, NETWORK, GO_AWAY, SESSION_ENDED, PEER, PROTOCOL, AUTH, NOT_AUTHENTICATED, CLOSED, TIMEOUT, RPC,
    AUTHENTICATION_REQUIRED, INVALID_MESSAGE, HOST_UNAVAILABLE, HOST_BUSY, PERMISSION_DENIED, RATE_LIMITED,
    SESSION_REVOKED, PROTOCOL_ERROR, SIGNAL_TIMEOUT, ICE_TIMEOUT, AUTH_TIMEOUT, CHANNELS_TIMEOUT,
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
) : Closeable {
    constructor(
        context: Context, session: AccountSession, hostId: String, hostPublicKeyPem: String,
        identity: KeyPair, callback: Callback, client: OkHttpClient = OkHttpClient(),
    ) : this(session, hostId, hostPublicKeyPem, identity, callback, client,
        client.newBuilder().followRedirects(false).build(),
        peerFactory(context.applicationContext), Dispatchers.IO.limitedParallelism(1), System::currentTimeMillis)

    interface Callback {
        fun onStage(stage: ConnectionStage) {}
        fun onAuthenticated(compatibility: JsonObject?)
        fun onEvent(frame: JsonObject)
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
            finish(when (e.status) {
                401 -> ConnectionError.SESSION_REVOKED
                403 -> ConnectionError.PERMISSION_DENIED
                429 -> ConnectionError.RATE_LIMITED
                else -> ConnectionError.BOOTSTRAP
            })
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
            val id = TeamAuth.randomNonce(16)
            val reply = CompletableDeferred<JsonElement>()
            attempt.pending[id] = reply
            try {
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

    internal suspend fun download(path: String, limit: Int): ByteArray = downloading.withLock {
        withContext(dispatcher) {
            val attempt = active?.takeIf { it.authenticated && !closed.get() }
                ?: throw ConnectionFailure(ConnectionError.NOT_AUTHENTICATED)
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
                        put("method", "GET")
                        put("client", "phone")
                        put("path", path)
                        put("body", JsonNull)
                        put("capabilities", JsonArray(capabilities.map(::JsonPrimitive)))
                    }
                }
                withTimeoutOrNull(90_000) {
                    val result = reply.await().jsonObject
                    require(result["status"] == JsonPrimitive(200))
                    val file = result.getValue("file").jsonObject
                    val bytes = receiver.complete.await()
                    require(file["transferId"] == JsonPrimitive(receiver.transfer) && file["size"] == JsonPrimitive(bytes.size))
                    bytes
                } ?: throw ConnectionFailure(ConnectionError.TIMEOUT)
            } finally {
                attempt.pending.remove(id)
                attempt.download = null
                if (!receiver.complete.isCompleted) receiver.transfer?.let { runCatching { attempt.fileReply(it, null) } }
            }
        }
    }

    private val uploading = Mutex()

    internal suspend fun upload(name: String, mime: String, bytes: ByteArray, progress: (Float) -> Unit): String =
        uploading.withLock {
            require(bytes.size in 1..OPENBOT_ATTACHMENT_BYTES)
            require(name.isNotBlank() && name.length <= 255 && mime.length in 1..255)
            val digest = withContext(Dispatchers.Default) {
                MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            }
            withContext(dispatcher) {
                val attempt = active?.takeIf { it.authenticated && !closed.get() }
                    ?: throw ConnectionFailure(ConnectionError.NOT_AUTHENTICATED)
                attempt.upload(name, mime, bytes, digest, progress)
            }
        }

    internal suspend fun browserStream(path: String, acks: Boolean, ready: (suspend (JsonObject) -> Unit) -> Unit,
        frame: suspend (BrowserFrame) -> Unit) {
        val stream = TeamAuth.randomNonce(16)
        val opened = CompletableDeferred<Unit>()
        val frames = Mailbox<BrowserFrame>(Mailbox.CONFLATED)
        val attempt = withContext(dispatcher) {
            val current = active?.takeIf { it.authenticated && !closed.get() }
                ?: throw ConnectionFailure(ConnectionError.NOT_AUTHENTICATED)
            current.browserStreams[stream] = BrowserStream(opened, frames)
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

    private class BrowserStream(val opened: CompletableDeferred<Unit>, val frames: Mailbox<BrowserFrame>) {
        fun close(reason: String? = null) {
            val error = if (reason.isNullOrBlank()) ConnectionFailure(ConnectionError.CLOSED) else BrowserViewEnded(reason)
            opened.completeExceptionally(error)
            frames.close(error)
        }
    }

    private inner class Attempt(var ticket: Bootstrap, val resuming: Boolean) : WebSocketListener(), TeamPeer.Callback {
        private lateinit var socket: WebSocket
        private var peer: ConnectionPeer? = null
        private lateinit var id: String
        private val localIce = mutableListOf<IceCandidate>()
        private val remoteIce = mutableListOf<IceCandidate>()
        private var localFingerprint: String? = null
        private var remoteFingerprint: String? = null
        private var answering = false
        private val opened = mutableSetOf<Channel>()
        private var decoders = Channel.entries.associateWith { WebRtcPayload() }
        private var relay: TeamRelay? = null
        private var relayAvailable = false
        private var relayRequested = false
        private var relayed = false
        private var iceFailed = false
        private var disconnected: Job? = null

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

        suspend fun upload(name: String, mime: String, bytes: ByteArray, digest: String, progress: (Float) -> Unit): String {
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
                    if (received < 0 || received > bytes.size) throw IOException("The host rejected the attachment")
                    if (received >= minimum) break
                }
            }
            var complete = false
            try {
                control("file-open") {
                    put("name", name)
                    put("mimeType", mime)
                    put("size", bytes.size)
                    put("sha256", digest)
                }
                awaitOffset(0)
                var offset = 0
                for (boundary in uploadBoundaries(bytes.size)) {
                    while (offset < boundary) {
                        currentCoroutineContext().ensureActive()
                        val end = minOf(offset + UPLOAD_CHUNK_BYTES, boundary)
                        val chunk = TeamFraming.encodeChunk(TeamFileChunk(transfer, offset.toLong(), bytes.copyOfRange(offset, end)))
                        val limit = if (relayed) SignalCodec.MAX_TEAM_RELAY_FRAME_BYTES - 17 else TeamFraming.MAX_BINARY_FRAME_BYTES
                        webRtcFragments(chunk, limit, kotlin.random.Random.nextInt(), binary = true).forEach { frame ->
                            if (relayed) checkNotNull(relay).sendBinary(Channel.FILES, frame)
                            else checkNotNull(peer).sendBinary(Channel.FILES, frame)
                        }
                        offset = end
                    }
                    awaitOffset(boundary)
                    progress(boundary.toFloat() / bytes.size)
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

        private fun browserBinary(bytes: ByteArray) {
            browserStreams.forEach { (key, stream) ->
                if (stream.opened.isCompleted) browserFrame(bytes, key)?.let { stream.frames.trySend(it) }
            }
        }

        private fun requestRelay() {
            if (!relayAvailable || relayRequested || nonce != null) return
            relayRequested = true
            stage(ConnectionStage.RELAY)
            signal(TeamRelayRequest(id))
        }

        private fun peerFailed() {
            if (relayed) return
            if (!relayAvailable || nonce != null) return retry(ticket, ConnectionError.PEER)
            iceFailed = true
            requestRelay()
        }

        private fun relayLost() {
            relay = null
            relayAvailable = false
            if (relayed || iceFailed) retry(ticket, ConnectionError.PEER)
        }

        private fun startRelay(grant: String) {
            if (!relayRequested || relay != null || nonce != null) return
            relay = TeamRelay(scope, id, select = { binding ->
                if (nonce != null || active !== this || closed.get()) false else {
                    relayed = true
                    events.clear()
                    eventBytes = 0
                    decoders = Channel.entries.associateWith { WebRtcPayload() }
                    disconnected?.cancel()
                    peer?.dispose()
                    peer = null
                    localFingerprint = binding.localFingerprint
                    remoteFingerprint = binding.remoteFingerprint
                    authenticate()
                    true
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

        fun start() {
            socket = sockets.newWebSocket(Request.Builder().url(ticket.signalUrl).build(), this)
            // OkHttp queues messages until the upgrade completes.
            // Signal consumes initial tickets once. resumeFrom accompanies a fresh ticket only.
            signal(if (resuming) Hello(checkNotNull(resume)) else Hello(ticket.ticket, resume))
        }

        fun dispose(reason: ConnectionError) {
            if (::socket.isInitialized) socket.cancel()
            disconnected?.cancel()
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
            if (socket.send(SignalCodec.encode(message))) return true
            retry(ticket, ConnectionError.NETWORK)
            return false
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) =
            post { retry(ticket, ConnectionError.NETWORK) }
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) =
            post { retry(ticket, ConnectionError.NETWORK) }
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) =
            post { retry(ticket, ConnectionError.NETWORK) }
        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = post { finish(ConnectionError.PROTOCOL) }
        override fun onMessage(webSocket: WebSocket, text: String) = post {
            val message = SignalCodec.decode(text)
            if (message is ChannelRelay && (relayed || message.channel != "team" || !matches(message.connectionId))) return@post
            when (message) {
                is HostWaiting -> {
                    stage(ConnectionStage.HOST)
                    resume = message.resumeToken
                }
                is TeamRelayGrant -> if (matches(message.connectionId)) startRelay(message.grant)
                is TeamRelayUnavailable -> if (matches(message.connectionId) && !relayed) relayLost()
                is Ready -> {
                    if (::id.isInitialized && (message.connectionId == null || matches(message.connectionId))) {
                        resume = message.resumeToken
                        return@post
                    }
                    check(!::id.isInitialized)
                    stage(ConnectionStage.ICE)
                    id = requireNotNull(message.connectionId)
                    resume = message.resumeToken
                    relayAvailable = "team-relay-v1" in message.capabilities
                    if (relayAvailable) scope.launch {
                        delay(1_200)
                        post { requestRelay() }
                    }
                    peer = createPeer(message, this)
                }
                is Answer -> {
                    check(localFingerprint != null && !answering)
                    answering = true
                    peer!!.applyAnswer(message.sdp)
                }
                is IceCandidate -> if (remoteFingerprint == null) {
                    check(remoteIce.size < 256)
                    remoteIce += message
                } else peer!!.addIceCandidate(message)
                is Disconnect -> if (matches(message.connectionId)) retry(ticket, ConnectionError.PEER)
                is GoAway -> retry(ticket, ConnectionError.GO_AWAY, message.withinMs)
                is SessionsEnded -> if (ticket.sessionId in message.sessionIds) finish(ConnectionError.SESSION_ENDED)
                is SignalError -> if (message.connectionId == null || matches(message.connectionId)) {
                    // Signal also revokes individual remote sessions while the account stays valid.
                    finish(if (message.code == "session_revoked") ConnectionError.SESSION_ENDED
                        else ConnectionError.valueOf(message.code.uppercase()))
                }
                else -> Unit
            }
        }

        private fun matches(connectionId: String?) = ::id.isInitialized && connectionId == id

        private fun rtc(action: () -> Unit) = post { if (!relayed) action() }

        override fun onLocalOffer(sdp: String, fingerprint: String) = rtc {
            check(localFingerprint == null)
            localFingerprint = fingerprint
            if (!signal(Offer(id, "team", sdp))) return@rtc
            for (candidate in localIce) if (!signal(candidate)) return@rtc
            localIce.clear()
        }

        override fun onIceCandidate(candidate: String, sdpMid: String?, sdpMLineIndex: Int) = rtc {
            val ice = IceCandidate(id, "team", candidate, sdpMid, sdpMLineIndex)
            if (localFingerprint == null) localIce += ice else signal(ice)
        }

        override fun onAnswerApplied(fingerprint: String) = rtc {
            check(answering && remoteFingerprint == null)
            remoteFingerprint = fingerprint
            remoteIce.forEach(peer!!::addIceCandidate)
            remoteIce.clear()
            authenticate()
        }

        override fun onConnectionState(state: TeamPeer.State) = rtc {
            when (state) {
                TeamPeer.State.FAILED, TeamPeer.State.CLOSED -> peerFailed()
                TeamPeer.State.DISCONNECTED -> if (disconnected?.isActive != true) disconnected = scope.launch {
                    delay(8_000)
                    rtc { peerFailed() }
                }
                TeamPeer.State.CONNECTED, TeamPeer.State.COMPLETED -> disconnected?.cancel()
                else -> Unit
            }
        }
        override fun onIceState(state: TeamPeer.State) = onConnectionState(state)
        override fun onClose(channel: Channel) = rtc {
            opened.remove(channel)
            peerFailed()
        }
        override fun onError(error: PeerError) = rtc { peerFailed() }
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
            if (!relayed) {
                relay?.close()
                relay = null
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
        }

        override fun onBinary(channel: Channel, bytes: ByteArray) = rtc {
            receive(channel, bytes, true)
        }

        override fun onText(channel: Channel, text: String) = rtc { textFrame(channel, text) }

        private fun receive(channel: Channel, bytes: ByteArray, binary: Boolean) {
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
                    if (authenticated) callback.onEvent(frame) else {
                        val size = text.encodeToByteArray().size
                        while (events.size >= 256 || eventBytes + size > TeamFraming.BUFFERED_HIGH_BYTES)
                            eventBytes -= events.removeFirst().second
                        events.addLast(frame to size)
                        eventBytes += size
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
                    callback.onAuthenticated(frame["compatibility"] as? JsonObject)
                    while (events.isNotEmpty() && !closed.get()) callback.onEvent(events.removeFirst().first)
                }
                else -> finish(ConnectionError.AUTH)
            }
        }
    }
}

private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content

private fun peerFactory(context: Context): (Ready, TeamPeer.Callback) -> ConnectionPeer =
    { ready, callback -> TeamPeer(callback).apply { createOffer(context, ready) } }


internal const val OPENBOT_ATTACHMENT_BYTES = 10 * 1024 * 1024
private const val UPLOAD_CHUNK_BYTES = 30 * 1024

// v0.92 acknowledges each MiB and the final byte. Keep batches below the Team channel's buffer limit.
internal fun uploadBoundaries(size: Int): Sequence<Int> {
    val window = ((1024 * 1024 + UPLOAD_CHUNK_BYTES - 1) / UPLOAD_CHUNK_BYTES) * UPLOAD_CHUNK_BYTES
    return (window until size step window).asSequence() + sequenceOf(size)
}
