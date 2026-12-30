package bot.openbot.nativeapp.data.openbot

import bot.openbot.nativeapp.data.openbot.TeamPeer.Channel.*
import bot.openbot.nativeapp.protocol.openbot.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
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
    private val hostPem = TeamAuth.encodePublicKeyPem(host.public) + "\n"
    private val clientPem = TeamAuth.encodePublicKeyPem(client.public).trim()
    private val session = decodeStoredSession("""{"apiUrl":"https://example.org","sessionToken":"secret",
        "user":{"id":"u","email":"e","name":null,"avatarUrl":null,"analyticsEnabled":false,"chatColor":"blue"},
        "host":{"hostId":"h","fingerprint":"${remoteHostFingerprint(hostPem)}"}}""")
    private var refreshStatus = 200
    private val requests = mutableListOf<String>()
    private val http = OkHttpClient.Builder().addInterceptor {
        val request = it.request()
        assertEquals("Bearer secret", request.header("Authorization"))
        val bodySent = okio.Buffer().also { request.body!!.writeTo(it) }.readUtf8()
        assertEquals(clientPem, Json.parseToJsonElement(bodySent).jsonObject.value("clientPublicKey"))
        requests += request.url.encodedPath
        val ticket = """{"ticket":"t${requests.size}","expiresAt":${requests.size * 180000},"signalUrl":"wss://example.org/signal"}"""
        val body = if (requests.size == 1)
            """{"sessionId":"s","hostId":"h","expiresAt":3600000,"sessionTicket":$ticket}""" else ticket
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (requests.size == 1) 200 else refreshStatus).message("OK")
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
    private var repairs = 0
    private var refreshed = 0
    private var now = 0L
    private fun JsonObject.value(key: String) = getValue(key).jsonPrimitive.content

    private val record = StoredSession(session, HostKey("h", "Server", hostPem), client)

    private fun TestScope.create(listener: OpenBotConnection.Callback, saved: StoredSession = record) =
        OpenBotConnection(saved.account, saved.host.id, saved.host.pem, saved.identity, listener, http, object : WebSocket.Factory {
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
                override fun restartIce() { repairs++ }
                override fun refreshServers(ready: SignalMessage.Ready) { refreshed++ }
            }
        }, StandardTestDispatcher(testScheduler), { now })

    private fun TestScope.start(relay: Boolean = false) {
        connection = create(object : OpenBotConnection.Callback {
            override fun onAuthenticated(compatibility: JsonObject?) { delivered += "auth" }
            override fun onEvent(frame: JsonObject) { delivered += frame.value("sequence") }
            override fun onFile(frame: JsonObject) { delivered += frame.value("transferId") }
            override fun onChunk(chunk: TeamFileChunk) { delivered += "chunk" }
            override fun onError(error: ConnectionError) { errors += error }
        })
        connection.connect()
        runCurrent()
        val socket = sockets.single()
        assertEquals("https://example.org/signal", socket.req.url.toString())
        assertEquals(Json.parseToJsonElement("""{"type":"hello","version":1,"peer":"client","token":"t1","teamRelay":true,"goAway":true,"waitForHost":true}"""), socket.sent.single())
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
        assertTrue("RPC alone cannot establish the host binding", rpc.isEmpty())
        peer.onOpen(EVENTS)
        peer.onOpen(FILES)
        runCurrent()
        assertTrue("Host still requires the desktop signaling channel", rpc.isEmpty())
        peer.onOpen(DESKTOP)
        runCurrent()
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

    private val hostNonce = TeamAuth.randomNonce(32)
    private fun ready(nonce: String, signed: String = transcript(nonce, hostNonce)) {
        val signature = TeamAuth.sign(host.private, signed)
        peer.onText(RPC, """{"version":2,"type":"auth-ready","clientNonce":"$nonce","hostNonce":"$hostNonce","signature":"$signature"}""")
    }

    private fun confirm(nonce: String, hn: String = hostNonce) =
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
        assertEquals("phone", rpc.last().getValue("compatibilityRequest").jsonObject.value("client"))
        confirm(nonce)
        peer.onText(FILES, file)
        peer.onBinary(FILES, chunk)
        runCurrent()
        assertEquals(listOf("auth") + (1..257).map { it.toString() } + listOf("file", "chunk"), delivered)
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

    @Test fun authenticatedAckUsesEventsChannel() = runTest {
        val nonce = initAuth()
        ready(nonce)
        confirm(nonce)
        runCurrent()
        connection.sendEvent(io.github.ichiro786.openbotnative.protocol.openbot.Ack(4))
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
        confirm(nonce, TeamAuth.randomNonce(32))
        runCurrent()
        assertEquals(listOf(ConnectionError.AUTH), errors)
        assertTrue(delivered.isEmpty())
    }

    @Test fun resumeRefreshAndIgnoreStaleCallbacks() = runTest {
        start()
        now = 180000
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

    @Test fun earlyBacklogIsKeptWhole() = runTest {
        val nonce = initAuth()
        val payload = "x".repeat(1024 * 1024)
        repeat(4) { peer.onText(EVENTS, """{"version":2,"type":"event","sequence":${it + 1},"payload":"$payload"}""") }
        ready(nonce)
        confirm(nonce)
        runCurrent()
        assertEquals(listOf("auth", "1", "2", "3", "4"), delivered)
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
        ready(TeamAuth.randomNonce(32))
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

    private fun TestScope.connectNearExpiry() {
        start()
        now = 120000
        peer.onLocalOffer("offer", "CF")
        sockets.single().receive(""""type":"answer","connectionId":"c","channel":"team","sdp":"answer"""")
        peer.onAnswerApplied("HF")
        TeamPeer.Channel.entries.forEach(peer::onOpen)
        runCurrent()
    }

    @Test fun rejectedRenewalReportsTheAccountFailureBeforeAuth() = runTest {
        refreshStatus = 401
        connectNearExpiry()
        assertEquals(listOf(ConnectionError.SESSION_REVOKED), errors)
        assertTrue(rpc.isEmpty())
        assertTrue(sockets.single().closed)
    }

    @Test fun authRefreshesWithinTheOfficialOneMinuteMargin() = runTest {
        connectNearExpiry()
        assertEquals("t2", rpc.single().value("ticket"))
        assertEquals("/v2/remote/sessions/s/ticket", requests.last())
        connection.close()
    }

    @Test fun incompleteChannelsReportTheBindingFailureWithoutSendingAuth() = runTest {
        val live = LiveConnection(record)
        val failure = async {
            runCatching { live.run({ create(it) }, {}) { fail("Must not sync") } }.exceptionOrNull()
        }
        runCurrent()
        val signal = sockets.single()
        signal.receive(""""type":"ready","connectionId":"c","resumeToken":"resume","iceServers":[{"urls":"stun:example.org"}]""")
        runCurrent()
        peer.onLocalOffer("offer", "CF")
        signal.receive(""""type":"answer","connectionId":"c","channel":"team","sdp":"answer"""")
        peer.onAnswerApplied("HF")
        peer.onOpen(RPC)
        peer.onOpen(EVENTS)
        peer.onOpen(FILES)
        peer.onOpen(RPC)
        assertEquals(ConnectionError.CHANNELS_TIMEOUT, (failure.await() as ConnectionFailure).error)
        assertTrue(rpc.isEmpty())
        assertTrue(signal.closed)
    }

    @Test fun channelCloseBeforeBindingKeepsRelayEligible() = runTest {
        start(relay = true)
        peer.onLocalOffer("offer", "CF")
        sockets.single().receive(""""type":"answer","connectionId":"c","channel":"team","sdp":"answer"""")
        peer.onAnswerApplied("HF")
        peer.onOpen(RPC)
        peer.onClose(RPC)
        peer.onOpen(EVENTS)
        peer.onOpen(FILES)
        peer.onOpen(DESKTOP)
        runCurrent()
        assertEquals("team-relay-request", sockets.single().sent.last().value("type"))
        assertTrue(rpc.isEmpty())
        connection.close()
    }

    @Test fun offersRelayWhenIceStallsAndIgnoresStaleGrants() = runTest {
        start(relay = true)
        peer.onLocalOffer("offer", "CF")
        sockets.single().receive(""""type":"answer","connectionId":"c","channel":"team","sdp":"answer"""")
        peer.onAnswerApplied("HF")
        peer.onOpen(RPC)
        advanceTimeBy(1201)
        val socket = sockets.single()
        assertEquals("team-relay-request", socket.sent.last().value("type"))
        socket.receive(""""type":"team-relay-grant","connectionId":"old","grant":"r_${"a".repeat(43)}"""")
        runCurrent()
        assertEquals(1, sockets.size)
        connection.close()
    }

    @Test fun restoredRtcHostSyncsBotsWithInlineCompatibility() = runTest { syncHost(relay = false) }

    @Test fun stalledRtcSyncsBotsOverRelayWithCompatibilityRpc() = runTest { syncHost(relay = true) }

    // f157072 fixture generated with decodeSignalServerMessage, encodeTeamCapabilitiesV10,
    // isClientAgentSummary, decodeSyncServerMessage and encodeTeamProtocolV2Frame.
    private suspend fun TestScope.syncHost(relay: Boolean) {
        val fixture = Json.parseToJsonElement(javaClass.getResource("/openbot-v092.json")!!.readText()).jsonObject
        val legacy = Json.parseToJsonElement(record.encode()).jsonObject.toMutableMap()
        legacy["public"] = JsonPrimitive(clientPem + "\n")
        val restored = restoreSession(record.id, JsonObject(legacy).toString())
        val hub = IntegrationHub()
        val live = LiveConnection(restored, StandardTestDispatcher(testScheduler), hub)
        assertNull(hub.session.value)
        val published = mutableListOf<ServerState>()
        val stages = mutableListOf<String>()
        val job = launch { live.run({ create(it, restored) }, stages::add) { published += it } }
        runCurrent()
        val signal = sockets.single()
        assertEquals("t1", signal.sent.single().value("token"))
        signal.listener.onMessage(signal, fixture.getValue("ready").toString())
        runCurrent()
        peer.onIceCandidate("candidate:1 1 UDP 1 192.0.2.1 1234 typ host", "0", 0)
        peer.onLocalOffer("v=0\r\na=fingerprint:sha-256 CF\r\n", "CF")
        signal.receive(""""type":"ice-candidate","connectionId":"c","channel":"team","candidate":"candidate:2 1 UDP 1 192.0.2.2 1234 typ host","sdpMid":"0","sdpMLineIndex":0""")
        signal.receive(""""type":"answer","connectionId":"c","channel":"team","sdp":"answer"""")
        runCurrent()
        assertTrue(delivered.isEmpty())
        peer.onAnswerApplied("HF")
        peer.onOpen(RPC)
        runCurrent()
        assertEquals(listOf("ice"), delivered)
        assertTrue(rpc.isEmpty())

        val server = if (relay) {
            advanceTimeBy(1201)
            assertEquals("team-relay-request", signal.sent.last().value("type"))
            signal.receive(""""type":"team-relay-grant","connectionId":"c","grant":"r_${"a".repeat(43)}"""")
            runCurrent()
            val socket = sockets[1]
            assertEquals("/v1/team-relay", socket.req.url.encodedPath)
            socket.listener.onMessage(socket, "ready")
            runCurrent()
            RelaySession().apply {
                bind("c", socket.records.single().toByteArray(), client = false)
                socket.listener.onMessage(socket, publicKey.toByteString())
            }
        } else null
        peer.onOpen(FILES)
        peer.onOpen(EVENTS)
        peer.onOpen(DESKTOP)
        var index = 1
        fun read(channel: TeamPeer.Channel): JsonObject {
            runCurrent()
            if (server == null) return (if (channel == RPC) rpc else controls).removeAt(0)
            val data = server.decrypt(sockets[1].records[index++].toByteArray())
            assertEquals("record $index header ${data.first().toInt() and 255} body ${data.decodeToString(1).take(120)}", if (channel == RPC) 128 else 129, data.first().toInt() and 255)
            return Json.parseToJsonElement(data.decodeToString(1)).jsonObject
        }
        fun send(channel: TeamPeer.Channel, text: String) {
            if (server == null) peer.onText(channel, text) else {
                val record = server.encrypt(byteArrayOf((if (channel == RPC) 128 else 129).toByte()) + text.encodeToByteArray())
                sockets[1].listener.onMessage(sockets[1], record.toByteString())
            }
        }

        val init = read(RPC)
        assertEquals("auth-init", init.value("type"))
        assertEquals(clientPem, init.value("clientPublicKey"))
        assertEquals("t1", init.value("ticket"))
        val nonce = init.value("clientNonce")
        val hn = TeamAuth.randomNonce(32)
        fun proof(hostNonce: String) = buildJsonArray {
            add("openbot-team-v2-auth"); add("h"); add("s"); add("t1"); add(clientPem)
            add(nonce); add(hostNonce); add(server?.remoteFingerprint ?: "CF"); add(server?.localFingerprint ?: "HF")
        }.toString()
        assertTrue(TeamAuth.verify(TeamAuth.base64Url(TeamAuth.rawPublicKey(client.public)), proof(""), init.value("signature")))
        val nonces = """"clientNonce":"$nonce","hostNonce":"$hn""""
        send(RPC, """{"version":2,"type":"auth-ready",$nonces,"signature":"${TeamAuth.sign(host.private, proof(hn))}"}""")
        val complete = read(RPC)
        assertEquals("auth-complete", complete.value("type"))
        assertEquals(hn, complete.value("hostNonce"))
        val negotiation = complete.getValue("compatibilityRequest").jsonObject
        assertEquals("phone", negotiation.value("client"))
        assertTrue(JsonPrimitive("sync-v1") in negotiation.getValue("capabilities").jsonArray)
        val response = fixture.getValue("compatibility")
        val inline = if (relay) "" else ""","compatibility":$response"""
        send(RPC, """{"version":2,"type":"auth-confirmed",$nonces$inline}""")
        if (relay) {
            val request = read(RPC)
            assertEquals("http.request", request.value("operation"))
            val payload = request.getValue("payload").jsonObject
            assertEquals("GET", payload.value("method"))
            assertEquals("/v1/compatibility", payload.value("path"))
            assertEquals(JsonNull, payload["body"])
            send(RPC, """{"version":2,"type":"response","requestId":"${request.value("requestId")}","result":$response}""")
        }
        val initial = List(7) { read(EVENTS).getValue("control").jsonObject }
        assertEquals(listOf("agents.v1", "channels.v1", "sidebar-pins.v1"), initial.take(3).map { it.value("collection") })
        assertNotNull(hub.session.value)
        assertEquals("conversation-reads.v1", initial[3].value("collection"))
        assertEquals("hidden-agents.v1", initial[4].value("collection"))
        assertEquals("runtime-snapshot-request", initial[5].value("type"))
        assertEquals("sync-barrier", initial.last().value("type"))
        assertTrue(published.single().awaitingHome)
        val barrier = initial.last().value("id")
        fixture.getValue("events").jsonArray.forEachIndexed { i, frame ->
            send(EVENTS, frame.toString().replace("BARRIER", barrier))
            val ack = read(EVENTS)
            assertEquals("event-ack", ack.value("type"))
            assertEquals(i + 1, ack.getValue("throughSequence").jsonPrimitive.int)
        }
        assertEquals(barrier, published.last().lastBarrier)
        assertFalse(published.last().awaitingHome)
        assertEquals("Atlas", published.last().home().bots.single().value("name"))
        assertNotNull(live.rpc)
        assertTrue(stages.any { it.contains(if (relay) "relay" else "WebRTC") })
        assertFalse(stages.any { it.contains("secret") || it.contains("example.org") || it.contains(nonce) })
        if (relay) assertEquals(1, disposed)
        job.cancelAndJoin()
        assertEquals(1, disposed)
        server?.close()
        assertNull(hub.session.value)
        assertNull(live.rpc)
    }

    // A session that is up. Everything below happens to it.
    private fun TestScope.live() {
        val nonce = initAuth()
        ready(nonce)
        confirm(nonce)
        runCurrent()
        assertEquals("auth", delivered.last())
        delivered.clear()
        rpc.clear()
    }

    private fun Socket.ready(connection: String? = "c", token: String = "resume2") = receive(
        """"type":"ready","connectionId":${connection?.let { "\"$it\"" }},"resumeToken":"$token","iceServers":[],"capabilities":[]""")

    private fun TestScope.stillWorks() {
        assertTrue(errors.toString(), errors.isEmpty())
        assertEquals(0, disposed)
        val answer = async { connection.request("ping", JsonNull) }
        runCurrent()
        val id = rpc.last().value("requestId")
        peer.onText(RPC, """{"version":2,"type":"response","requestId":"$id","result":"pong"}""")
        runCurrent()
        assertEquals(JsonPrimitive("pong"), answer.getCompleted())
    }

    @Test fun aClosedSignalLeavesTheLinkAndIsRenewedBesideIt() = runTest {
        live()
        val waiting = async { connection.request("slow", JsonNull) }
        runCurrent()
        val slow = rpc.last().value("requestId")
        val first = sockets.single()
        first.listener.onClosing(first, 1001, "")
        first.listener.onClosed(first, 1001, "")
        runCurrent()
        stillWorks()
        advanceTimeBy(1_000)
        assertEquals(2, sockets.size)
        assertEquals("resume", sockets.last().sent.single().value("token"))
        sockets.last().ready()
        runCurrent()
        assertEquals("A healthy link needs no repair", 0, repairs)
        peer.onText(RPC, """{"version":2,"type":"response","requestId":"$slow","result":true}""")
        assertEquals(JsonPrimitive(true), waiting.await())
        repeat(3) {
            val socket = sockets.last()
            socket.listener.onFailure(socket, Exception(), null)
            advanceTimeBy(5_000)
            sockets.last().ready(token = "again$it")
            runCurrent()
        }
        assertEquals("again1", sockets.last().sent.single().value("token"))
        stillWorks()
        connection.close()
    }

    @Test fun aPlannedSignalRestartMovesOnlySignal() = runTest {
        live()
        sockets.single().receive(""""type":"go-away","withinMs":4000""")
        advanceTimeBy(5_000)
        val hello = sockets.last().sent.single()
        assertEquals("t2", hello.value("token"))
        assertEquals("resume", hello.value("resumeFrom"))
        sockets.last().ready()
        runCurrent()
        stillWorks()
        connection.close()
    }

    @Test fun signalLosingTheHostAsksTheHostItself() = runTest {
        live()
        sockets.single().receive(""""type":"error","code":"host_unavailable","message":"x"""")
        runCurrent()
        val check = rpc.last()
        assertEquals("/v1/compatibility", check.getValue("payload").jsonObject.value("path"))
        peer.onText(RPC, """{"version":2,"type":"response","requestId":"${check.value("requestId")}","result":{"status":200,"body":{}}}""")
        advanceTimeBy(11_000)
        stillWorks()
        connection.close()
    }

    @Test fun aSilentHostEndsTheSessionAfterTheCheck() = runTest {
        live()
        connection.resumed(1_000)
        advanceTimeBy(9_000)
        assertTrue(errors.isEmpty())
        advanceTimeBy(2_000)
        assertEquals(listOf(ConnectionError.PEER), errors)
    }

    @Test fun aLongTimeAwayReplacesTheSessionAtOnce() = runTest {
        live()
        connection.resumed(LOST_AFTER)
        runCurrent()
        assertEquals(listOf(ConnectionError.PEER), errors)
    }

    @Test fun anInterruptedLinkIsRepairedInPlace() = runTest {
        live()
        peer.onConnectionState(TeamPeer.State.DISCONNECTED)
        peer.onIceState(TeamPeer.State.FAILED)
        advanceTimeBy(2_100)
        assertEquals(1, repairs)
        val signal = sockets.single()
        signal.sent.clear()
        peer.onIceCandidate("early", null, 0)
        peer.onLocalOffer("repair", "CF")
        runCurrent()
        assertEquals(listOf("offer", "ice-candidate"), signal.sent.map { it.value("type") })
        signal.receive(""""type":"ice-candidate","connectionId":"c","channel":"team","candidate":"ice","sdpMid":null,"sdpMLineIndex":0""")
        runCurrent()
        assertTrue("Candidates wait for the new answer", delivered.isEmpty())
        signal.receive(""""type":"answer","connectionId":"c","channel":"team","sdp":"answer"""")
        peer.onAnswerApplied("HF")
        peer.onConnectionState(TeamPeer.State.CONNECTED)
        runCurrent()
        assertEquals(listOf("ice"), delivered)
        advanceTimeBy(20_000)
        stillWorks()
        connection.close()
    }

    @Test fun aRepairFromAnotherCertificateIsRefused() = runTest {
        live()
        peer.onConnectionState(TeamPeer.State.FAILED)
        advanceTimeBy(1)
        peer.onLocalOffer("repair", "CF")
        sockets.single().receive(""""type":"answer","connectionId":"c","channel":"team","sdp":"answer"""")
        peer.onAnswerApplied("OTHER")
        runCurrent()
        assertEquals(listOf(ConnectionError.PEER), errors)
    }

    @Test fun aLinkThatStaysDownEndsAfterItsGrace() = runTest {
        live()
        peer.onConnectionState(TeamPeer.State.DISCONNECTED)
        advanceTimeBy(14_000)
        assertTrue(errors.isEmpty())
        advanceTimeBy(1_500)
        assertEquals(listOf(ConnectionError.PEER), errors)
    }

    @Test fun anotherNetworkRepairsTheLinkThroughANewSignal() = runTest {
        live()
        connection.networkChanged()
        runCurrent()
        assertEquals(2, sockets.size)
        sockets.last().ready()
        runCurrent()
        assertEquals(1, repairs)
        assertEquals(1, refreshed)
        peer.onLocalOffer("repair", "CF")
        runCurrent()
        assertEquals("offer", sockets.last().sent.last().value("type"))
        connection.close()
    }

    @Test fun turnCredentialsAreRenewedBeforeTheyEnd() = runTest {
        live()
        advanceTimeBy(45 * 60_000L + 1)
        assertEquals("turn-refresh", sockets.single().sent.last().value("type"))
        sockets.single().ready(connection = null)
        runCurrent()
        assertEquals(1, refreshed)
        connection.close()
    }

    @Test fun aBusySignalIsLeftAloneForMinutes() = runTest {
        live()
        sockets.single().receive(""""type":"error","code":"rate_limited","message":"x"""")
        advanceTimeBy(59_000)
        assertEquals(1, sockets.size)
        advanceTimeBy(5 * 60_000)
        assertEquals(2, sockets.size)
        assertTrue(errors.isEmpty())
        connection.close()
    }

    @Test fun waitsInSignalsQueueForAnOfflineHost() = runTest {
        var parked = false
        connection = create(object : OpenBotConnection.Callback {
            override fun onAuthenticated(compatibility: JsonObject?) = Unit
            override fun onEvent(frame: JsonObject) = Unit
            override fun onFile(frame: JsonObject) = Unit
            override fun onChunk(chunk: TeamFileChunk) = Unit
            override fun onError(error: ConnectionError) { errors += error }
            override fun onHostWaiting(waiting: Boolean) { parked = waiting }
        })
        connection.connect()
        runCurrent()
        val wait = """"type":"host-waiting","resumeToken":"queue","capabilities":[]"""
        sockets.single().receive(wait)
        runCurrent()
        assertTrue(parked)
        advanceTimeBy(10 * 60_000)
        repeat(20) {
            sockets.last().receive(wait)
            advanceTimeBy(60_000)
        }
        assertTrue(errors.isEmpty())
        assertTrue("Tickets are asked for ever less often: ${requests.size}", requests.size in 2..12)
        sockets.last().receive(""""type":"ready","connectionId":"c","resumeToken":"r","iceServers":[],"capabilities":[]""")
        runCurrent()
        assertFalse(parked)
        peer.onLocalOffer("offer", "CF")
        runCurrent()
        assertEquals("offer", sockets.last().sent.last().value("type"))
        connection.close()
    }

    @Test fun anUnknownSignalErrorIsTemporary() = runTest {
        start()
        sockets.single().receive(""""type":"error","code":"relay_draining","message":"x"""")
        runCurrent()
        assertEquals(listOf(ConnectionError.HOST_BUSY), errors)
    }

    @Test fun aStalledIdentityCheckFallsBackToTheRelay() = runTest {
        start(relay = true)
        peer.onLocalOffer("offer", "CF")
        sockets.single().receive(""""type":"answer","connectionId":"c","channel":"team","sdp":"answer"""")
        peer.onAnswerApplied("HF")
        TeamPeer.Channel.entries.forEach(peer::onOpen)
        runCurrent()
        assertEquals("auth-init", rpc.single().value("type"))
        advanceTimeBy(1_300)
        assertEquals("The direct link is being checked", "ice-candidate offer".contains(sockets.single().sent.last().value("type")), true)
        advanceTimeBy(4_000)
        assertEquals("team-relay-request", sockets.single().sent.last().value("type"))
        assertTrue(errors.isEmpty())
        connection.close()
    }

    @Test fun aBurstOfUpdatesKeepsTheSession() = runTest {
        val fixture = Json.parseToJsonElement(javaClass.getResource("/openbot-v092.json")!!.readText()).jsonObject
        lateinit var callback: OpenBotConnection.Callback
        val live = LiveConnection(record, StandardTestDispatcher(testScheduler))
        var drawn = 0
        val job = launch { live.run({ callback = it; create(it) }, {}) { drawn++ } }
        runCurrent()
        callback.onAuthenticated(fixture.getValue("compatibility").jsonObject)
        runCurrent()
        repeat(3_000) { index ->
            callback.onEvent(Json.parseToJsonElement(
                """{"version":2,"type":"event","sequence":${index + 1},"payload":{"type":"sync-changes","collection":"hidden-agents.v1","upserts":[],"deletes":[],"synced":true}}""").jsonObject, 120)
        }
        advanceTimeBy(1_000)
        assertTrue("The session ended", job.isActive)
        assertEquals(3_000, live.sync.state.ack.throughSequence)
        assertTrue("Drew $drawn times", drawn < 100)
        job.cancelAndJoin()
    }
}
