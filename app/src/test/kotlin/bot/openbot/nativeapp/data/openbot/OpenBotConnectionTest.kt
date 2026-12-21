package bot.openbot.nativeapp.data.openbot

import bot.openbot.nativeapp.data.openbot.TeamPeer.Channel.*
import bot.openbot.nativeapp.protocol.openbot.*
import io.github.ichiro786.openbotnative.data.openbot.OpenBotRpc
import io.github.ichiro786.openbotnative.data.openbot.RpcFailure
import kotlinx.coroutines.async
import kotlinx.coroutines.test.*
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.Assert.*
import org.junit.Test

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class OpenBotConnectionTest {
    private val host = TeamAuth.generateKeyPair()
    private val client = TeamAuth.generateKeyPair()
    private val hostPem = TeamAuth.encodePublicKeyPem(host.public)
    private val clientPem = TeamAuth.encodePublicKeyPem(client.public)
    private val session = decodeStoredSession("""{"apiUrl":"https://example.org","sessionToken":"secret",
        "user":{"id":"u","email":"e","name":null,"avatarUrl":null,"analyticsEnabled":false,"chatColor":"blue"},
        "host":{"hostId":"h","fingerprint":"${remoteHostFingerprint(hostPem)}"}}""")
    private val requests = mutableListOf<String>()
    private val http = OkHttpClient.Builder().addInterceptor {
        val request = it.request()
        requests += request.url.encodedPath
        val ticket = """{"ticket":"t${requests.size}","expiresAt":${requests.size * 1000},"signalUrl":"wss://example.org/signal"}"""
        val body = if (requests.size == 1)
            """{"sessionId":"s","hostId":"h","expiresAt":2000,"sessionTicket":$ticket}""" else ticket
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(body.toResponseBody()).build()
    }.build()

    private class Socket(val req: Request, val listener: WebSocketListener) : WebSocket {
        val sent = mutableListOf<JsonObject>()
        var closed = false
        override fun request() = req
        var reject = false
        val records = mutableListOf<ByteString>()
        override fun send(text: String) = !reject && (text.startsWith("r_") || sent.add(Json.parseToJsonElement(text).jsonObject))
        override fun send(bytes: ByteString) = records.add(bytes)
        override fun queueSize() = 0L
        override fun close(code: Int, reason: String?) = true.also { closed = true }
        override fun cancel() { closed = true }
        fun receive(fields: String) = listener.onMessage(this, """{"version":1,$fields}""")
    }

    private val sockets = mutableListOf<Socket>()
    private val controls = mutableListOf<JsonObject>()
    private val rpc = mutableListOf<JsonObject>()
    private val delivered = mutableListOf<String>()
    private val errors = mutableListOf<ConnectionError>()
    private lateinit var peer: TeamPeer.Callback
    private lateinit var connection: OpenBotConnection
    private var disposed = 0
    private var now = 0L
    private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content

    private fun TestScope.start(relay: Boolean = false) {
        connection = OpenBotConnection(session, "h", hostPem, client, object : OpenBotConnection.Callback {
            override fun onAuthenticated() { delivered += "auth" }
            override fun onEvent(frame: JsonObject) { delivered += frame.value("sequence") }
            override fun onFile(frame: JsonObject) { delivered += frame.value("transferId") }
            override fun onChunk(chunk: TeamFileChunk) { delivered += "chunk" }
            override fun onError(error: ConnectionError) { errors += error }
        }, http, object : WebSocket.Factory {
            override fun newWebSocket(request: Request, listener: WebSocketListener) =
                Socket(request, listener).also { sockets += it }
        }, { ready, callback ->
            assertEquals("c", ready.connectionId)
            peer = callback
            object : ConnectionPeer {
                override fun applyAnswer(sdp: String) { assertEquals("answer", sdp) }
                override fun addIceCandidate(candidate: SignalMessage.IceCandidate) { delivered += "ice" }
                override fun sendText(channel: TeamPeer.Channel, text: String) {
                    if (channel == EVENTS) {
                        controls += TeamFraming.decode(text)
                        return
                    }
                    assertEquals(RPC, channel)
                    rpc += TeamFraming.decode(text)
                }
                override fun dispose() { disposed++ }
            }
        }, StandardTestDispatcher(testScheduler), { now })
        connection.connect()
        runCurrent()
        val socket = sockets.single()
        assertEquals("https://example.org/signal", socket.req.url.toString())
        assertEquals(Json.parseToJsonElement(SignalCodec.encode(SignalMessage.Hello("t1"))), socket.sent.single())
        socket.receive(""""type":"ready","connectionId":"c","resumeToken":"resume","iceServers":[],"capabilities":${if (relay) """["team-relay-v1"]""" else "[]"}""")
        runCurrent()
    }

    private fun TestScope.initAuth(): String {
        start()
        peer.onIceCandidate("local", null, 0)
        peer.onLocalOffer("offer", "CF")
        val socket = sockets.single()
        socket.receive(""""type":"answer","connectionId":"c","channel":"team","sdp":"answer"""")
        socket.receive(""""type":"ice-candidate","connectionId":"c","channel":"team","candidate":"ice","sdpMid":null,"sdpMLineIndex":0""")
        peer.onOpen(RPC)
        runCurrent()
        assertEquals(listOf("hello", "offer", "ice-candidate"), socket.sent.map { it.value("type") })
        assertEquals("team", socket.sent[1].value("channel"))
        assertTrue(delivered.isEmpty() && rpc.isEmpty())
        peer.onAnswerApplied("HF")
        runCurrent()
        assertEquals("ice", delivered.removeAt(0))
        val init = rpc.single()
        assertEquals("auth-init", init.value("type"))
        assertEquals(clientPem, init.value("clientPublicKey"))
        val nonce = init.value("clientNonce")
        assertTrue(TeamAuth.verify(TeamAuth.base64Url(TeamAuth.rawPublicKey(client.public)),
            transcript(nonce, null), init.value("signature")))
        return nonce
    }

    private fun transcript(nonce: String, hn: String?) =
        TeamAuth.transcript("h", "s", "t1", clientPem, nonce, hn, "CF", "HF")

    private fun ready(nonce: String, signed: String = transcript(nonce, "hn")) {
        val signature = TeamAuth.sign(host.private, signed)
        peer.onText(RPC, """{"version":2,"type":"auth-ready","clientNonce":"$nonce","hostNonce":"hn","signature":"$signature"}""")
    }

    private fun confirm(nonce: String, hn: String = "hn") =
        peer.onText(RPC, """{"version":2,"type":"auth-confirmed","clientNonce":"$nonce","hostNonce":"$hn"}""")

    @Test fun authenticatedDeliveryAndRpc() = runTest {
        val nonce = initAuth()
        val file = """{"version":2,"type":"file-complete","transferId":"file"}"""
        val chunk = TeamFraming.encodeChunk(TeamFileChunk("f", 0, byteArrayOf(1)))
        repeat(257) { peer.onText(EVENTS, """{"version":2,"type":"event","sequence":${it + 1},"payload":null}""") }
        peer.onText(FILES, file)
        peer.onBinary(FILES, chunk)
        ready(nonce)
        runCurrent()
        assertTrue(delivered.isEmpty())
        assertEquals("auth-complete", rpc.last().value("type"))
        confirm(nonce)
        peer.onText(FILES, file)
        peer.onBinary(FILES, chunk)
        runCurrent()
        assertEquals(listOf("auth") + (2..257).map { it.toString() } + listOf("file", "chunk"), delivered)
        val a = async { connection.request("one", JsonNull) }
        val b = async { connection.request("two", JsonPrimitive(2)) }
        runCurrent()
        assertEquals(JsonPrimitive(2), rpc.last()["payload"])
        for (request in rpc.takeLast(2).reversed()) {
            peer.onText(RPC, """{"version":2,"type":"response","requestId":"${request.value("requestId")}","result":"${request.value("operation")}"}""")
        }
        assertEquals(JsonPrimitive("one"), a.await())
        assertEquals(JsonPrimitive("two"), b.await())
        assertEquals(ConnectionError.TIMEOUT, (runCatching { connection.request("wait", JsonNull, 10) }
            .exceptionOrNull() as ConnectionFailure).error)
        connection.close()
        connection.close()
        runCurrent()
        assertEquals(1, disposed)
        assertTrue(sockets.single().closed)
    }

    @Test fun authenticatedAckWaitsForEventsChannel() = runTest {
        val nonce = initAuth()
        ready(nonce)
        confirm(nonce)
        runCurrent()
        connection.sendEvent(io.github.ichiro786.openbotnative.protocol.openbot.Ack(4))
        runCurrent()
        assertTrue(controls.isEmpty())
        peer.onOpen(EVENTS)
        runCurrent()
        assertEquals("event-ack",controls.single().value("type"))
        assertEquals("4",controls.single().value("throughSequence"))
        connection.close()
    }

    @Test fun invalidSignatureFailsClosed() = runTest {
        val nonce = initAuth()
        ready(nonce, "tampered")
        confirm(nonce)
        runCurrent()
        assertEquals(listOf(ConnectionError.AUTH), errors)
        assertTrue(delivered.isEmpty())
        assertEquals(1, rpc.size)
    }

    @Test fun wrongConfirmationNonceFailsClosed() = runTest {
        val nonce = initAuth()
        ready(nonce)
        confirm(nonce, "wrong")
        runCurrent()
        assertEquals(listOf(ConnectionError.AUTH), errors)
        assertTrue(delivered.isEmpty())
    }

    @Test fun resumeRefreshAndIgnoreStaleCallbacks() = runTest {
        start()
        now = 1000
        val old = sockets.single()
        old.receive(""""type":"go-away","withinMs":500""")
        runCurrent()
        assertEquals(1, sockets.size)
        advanceUntilIdle()
        assertEquals(listOf("/v2/remote/sessions/", "/v2/remote/sessions/s/ticket"), requests)
        assertEquals("resume", sockets.last().sent.single().value("resumeFrom"))
        assertEquals("t2", sockets.last().sent.single().value("token"))
        old.receive(""""type":"sessions-ended","sessionIds":["s"]""")
        peer.onClose(RPC)
        sockets.last().receive(""""type":"sessions-ended","sessionIds":["other"]""")
        runCurrent()
        assertTrue(errors.isEmpty())
        sockets.last().receive(""""type":"sessions-ended","sessionIds":["s"]""")
        runCurrent()
        assertEquals(listOf(ConnectionError.SESSION_ENDED), errors)
    }

    @Test fun largeEarlyEventsAlsoRespectByteBudget() = runTest {
        val nonce = initAuth()
        val payload = "x".repeat(1024 * 1024)
        repeat(4) { peer.onText(EVENTS, """{"version":2,"type":"event","sequence":${it + 1},"payload":"$payload"}""") }
        ready(nonce)
        confirm(nonce)
        runCurrent()
        assertEquals(listOf("auth", "2", "3", "4"), delivered)
        connection.close()
        runCurrent()
    }

    @Test fun rejectedOfferWithQueuedIceUsesExactlyOneRetry() = runTest {
        start()
        sockets.single().reject = true
        peer.onIceCandidate("local", null, 0)
        peer.onLocalOffer("offer", "CF")
        advanceUntilIdle()
        assertEquals(2, sockets.size)
        assertEquals(1, requests.size)
        val second = sockets.last()
        assertEquals("resume", second.sent.single().value("token"))
        second.listener.onFailure(second, Exception("secret"), null)
        advanceUntilIdle()
        assertEquals(listOf(ConnectionError.NETWORK), errors)
        assertEquals(2, sockets.size)
    }

    @Test fun signalErrorsAreTypedAndRedacted() = runTest {
        start()
        sockets.single().receive(""""type":"error","code":"session_revoked","message":"secret"""")
        runCurrent()
        assertEquals(listOf(ConnectionError.SESSION_ENDED), errors)
        assertFalse(connection.toString().contains("secret"))
    }

    @Test fun wrongClientNonceWithValidSignatureFails() = runTest {
        initAuth()
        ready("wrong")
        runCurrent()
        assertEquals(listOf(ConnectionError.AUTH), errors)
        assertEquals(1, rpc.size)
    }

    @Test fun rpcCapabilityFailureIsRedacted() = runTest {
        val nonce = initAuth()
        ready(nonce)
        confirm(nonce)
        runCurrent()
        val failure = async {
            runCatching { OpenBotRpc(connection).call("http.request", JsonNull) }.exceptionOrNull()
        }
        runCurrent()
        val id = rpc.last().value("requestId")
        peer.onText(RPC, """{"version":2,"type":"response","requestId":"$id",
            "error":{"code":"capabilities_required","message":"private","retryable":false,"status":400}}""")
        assertTrue(failure.await() is RpcFailure.Unsupported)
        assertFalse(failure.await().toString().contains("private"))
        connection.close()
        runCurrent()
    }

    @Test fun failedAndInterruptedRequests() = runTest {
        val nonce = initAuth()
        ready(nonce)
        confirm(nonce)
        runCurrent()
        suspend fun failure(op: String) = (runCatching { connection.request(op, JsonNull) }
            .exceptionOrNull() as ConnectionFailure).error
        assertEquals(ConnectionError.PROTOCOL, failure(""))
        val failed = async { failure("first") }
        runCurrent()
        val id = rpc.last().value("requestId")
        peer.onText(RPC, """{"version":2,"type":"response","requestId":"$id",
            "error":{"code":"failed","message":"secret","retryable":false}}""")
        assertEquals(ConnectionError.RPC, failed.await())
        val interrupted = async { failure("second") }
        runCurrent()
        connection.close()
        assertEquals(ConnectionError.CLOSED, interrupted.await())
    }

    @Test fun webRtcBinaryEnvelopeCarriesEventsAndRpc() = runTest {
        val nonce = initAuth()
        ready(nonce)
        confirm(nonce)
        runCurrent()
        fun fragments(channel: TeamPeer.Channel, text: String) {
            val bytes = text.encodeToByteArray()
            val middle = bytes.size / 2
            for ((start, end) in listOf(0 to middle, middle to bytes.size)) {
                peer.onBinary(channel, java.nio.ByteBuffer.allocate(17 + end - start)
                    .putInt(0x4f425732).putInt(1).putInt(bytes.size).putInt(start).put(1)
                    .put(bytes, start, end - start).array())
            }
        }
        fragments(EVENTS, """{"version":2,"type":"event","sequence":1,"payload":null}""")
        runCurrent()
        assertEquals(listOf("auth", "1"), delivered)
        val answer = async { connection.request("test", JsonNull) }
        runCurrent()
        val id = rpc.last().value("requestId")
        fragments(RPC, """{"version":2,"type":"response","requestId":"$id","result":true}""")
        assertEquals(JsonPrimitive(true), answer.await())
        connection.close()
    }

    @Test fun retryDoesNotReplayConsumedTicket() = runTest {
        start()
        val old = sockets.single()
        old.listener.onFailure(old, Exception(), null)
        advanceTimeBy(251)
        val hello = sockets.last().sent.single()
        assertEquals("resume", hello.value("token"))
        assertFalse("resumeFrom" in hello)
        connection.close()
    }

    @Test fun offersRelayWhenIceStallsAndIgnoresStaleGrants() = runTest {
        start(relay = true)
        advanceTimeBy(2001)
        val socket = sockets.single()
        assertEquals("team-relay-request", socket.sent.last().value("type"))
        socket.receive(""""type":"team-relay-grant","connectionId":"old","grant":"r_${"a".repeat(43)}"""")
        runCurrent()
        assertEquals(1, sockets.size)
        connection.close()
    }

    @Test fun relayAuthenticatesPinnedHostAndDeliversEventsAfterIceStalls() = runTest {
        start(relay = true)
        advanceTimeBy(2001)
        sockets.single().receive(""""type":"team-relay-grant","connectionId":"c","grant":"r_${"a".repeat(43)}"""")
        runCurrent()
        val relay = sockets[1]
        assertEquals(SignalCodec.TEAM_RELAY_PATH, relay.req.url.encodedPath)
        relay.listener.onMessage(relay, "ready")
        runCurrent()
        val server = RelaySession()
        server.bind("c", relay.records.single().toByteArray(), client = false)
        relay.listener.onMessage(relay, server.publicKey.toByteString())
        runCurrent()
        fun send(channel: Int, frame: String) {
            val record = server.encrypt(byteArrayOf((128 + channel).toByte()) + frame.encodeToByteArray())
            relay.listener.onMessage(relay, record.toByteString())
        }
        val init = server.decrypt(relay.records[1].toByteArray())
        assertEquals(128, init.first().toInt() and 255)
        val nonce = TeamFraming.decode(init.decodeToString(1)).value("clientNonce")
        val transcript = TeamAuth.transcript("h", "s", "t1", clientPem, nonce, "hn",
            server.remoteFingerprint, server.localFingerprint)
        val signed = TeamAuth.sign(host.private, transcript)
        send(0, """{"version":2,"type":"auth-ready","clientNonce":"$nonce","hostNonce":"hn","signature":"$signed"}""")
        send(0, """{"version":2,"type":"auth-confirmed","clientNonce":"$nonce","hostNonce":"hn"}""")
        send(1, """{"version":2,"type":"event","sequence":1,"payload":null}""")
        runCurrent()
        assertTrue(errors.isEmpty())
        assertEquals(listOf("auth", "1"), delivered)
        assertEquals(1, disposed)
        server.close()
        connection.close()
    }
}
