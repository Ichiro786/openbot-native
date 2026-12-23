package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.ASN1Sequence
import org.bouncycastle.jce.ECNamedCurveTable
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.interfaces.ECPublicKey
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase4ParityTest {

    private fun withServer(block: suspend (MockWebServer, WorkspaceClient) -> Unit) = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("").toString().removeSuffix("/")
            val client = WorkspaceClient(DirectTransport(base, "test-token", "test"))
            block(server, client)
        } finally {
            server.shutdown()
        }
    }

    @Test
    fun rfbBinaryInputEncodingAndWebsockifyUrl() {
        val ptr = RfbProtocol.encodePointerEvent(RfbProtocol.BUTTON_LEFT, 640, 360)
        assertEquals(6, ptr.size)
        assertEquals(5.toByte(), ptr[0])
        assertEquals(1.toByte(), ptr[1])
        assertEquals(640, ((ptr[2].toInt() and 0xFF) shl 8) or (ptr[3].toInt() and 0xFF))
        assertEquals(360, ((ptr[4].toInt() and 0xFF) shl 8) or (ptr[5].toInt() and 0xFF))

        val key = RfbProtocol.encodeKeyEvent(true, RfbProtocol.KEY_RETURN)
        assertEquals(8, key.size)
        assertEquals(4.toByte(), key[0])
        assertEquals(1.toByte(), key[1])
        assertEquals(0xFF.toByte(), key[6])
        assertEquals(0x0D.toByte(), key[7])

        assertEquals(RfbProtocol.KEY_RETURN, RfbProtocol.charToKeysym('\n'))
        assertEquals('A'.code, RfbProtocol.charToKeysym('A'))
        assertEquals(0x010020AC, RfbProtocol.charToKeysym('€'))

        assertEquals(
            "wss://cloud.openbot.run/api/desktop-viewer/vps/vm1/websockify?rfb=server",
            RfbProtocol.websockifyUrl("https://cloud.openbot.run/", "vps/vm1", serverHandshake = true),
        )
    }

    @Test
    fun sealedFieldsAndRemoteOnePasswordConnect() = withServer { server, client ->
        val aad = String(SealedFields.aad("k-1", "onepassword.connect", emptyList()))
        assertEquals("""["openmausbot-sealed-value-v1","k-1","onepassword.connect",[]]""", aad)

        assertFailsWith<IllegalArgumentException> {
            client.connectOnePassword("not-a-service-account-token")
        }

        val key = signedTestSealKey("k-42")
        val sealKeyJson = buildJsonObject {
            put("sealKey", buildJsonObject {
                put("keyId", key.keyId)
                put("x", key.x)
                put("y", key.y)
                put("identity", key.identity)
                put("signature", key.signature)
            })
        }
        server.enqueue(MockResponse().setBody(sealKeyJson.toString()))
        server.enqueue(MockResponse().setBody("""{"onePassword":{"connected":true,"vaults":[{"id":"v1"}]}}"""))
        val status = client.connectOnePassword("ops_test_token_123")
        assertTrue(status.connected)
        assertEquals(1, status.vaultCount)
        assertEquals("/api/seal-key", server.takeRequest().path)
        val postReq = server.takeRequest()
        assertEquals("POST", postReq.method)
        assertEquals("/api/logins/1password", postReq.path)
        val body = WireJson.parseToJsonElement(postReq.body.readUtf8()).jsonObject
        assertNotNull(body.obj("sealed")?.str("ciphertext"))
        assertNull(body["token"])

        server.enqueue(MockResponse().setBody(sealKeyJson.toString()))
        server.enqueue(MockResponse().setBody("""{"instanceId":"groq-2"}"""))
        assertEquals("groq-2", client.addProviderKey("groq", "private-key", mapOf("region" to "us-east-1")))
        assertEquals("/api/seal-key", server.takeRequest().path)
        val request = server.takeRequest()
        assertEquals("/api/model-providers/connect", request.path)
        val json = request.body.readUtf8()
        assertFalse(json.contains("private-key"))
        val payload = WireJson.parseToJsonElement(json).jsonObject
        assertEquals("groq", payload.str("provider"))
        assertEquals("us-east-1", payload.obj("fields")?.str("region"))
        assertFailsWith<IllegalArgumentException> { client.addProviderKey("x", "private-key", mapOf("key" to "private-key")) }
        assertFailsWith<IllegalArgumentException> { client.addProviderKey("x", "private-key", mapOf("model" to "private-key")) }
        assertNotNull(payload.obj("sealed")?.str("ciphertext"))
        assertNull(payload["key"])
        assertEquals(65, Codec.unbase64(payload.obj("sealed")!!.str("encapsulatedKey")!!).size)
    }

    @Test
    fun catalogIncludesSupportedPublicFields() = withServer { server, client ->
        server.enqueue(MockResponse().setBody("""{"providers":[
            {"id":"groq","label":"Groq","offered":true},
            {"id":"local","label":"Local","offered":true,"keyless":true},
            {"id":"custom","label":"Custom","offered":true,"fields":[{"id":"baseUrl"}]},
            {"id":"vertex","label":"Vertex","offered":true,"fields":[{"id":"project"},{"id":"location"}]},
            {"id":"unknown","label":"Unknown","offered":true,"fields":[{"id":"secret"}]},
            {"id":"hidden","label":"Unavailable","offered":false}
        ]}"""))
        val providers = client.keyProviders()
        assertEquals(listOf("groq", "custom", "vertex"), providers.map { it.id })
        assertEquals(listOf("project", "location"), providers.last().fields.map { it.id })
        assertEquals("/api/model-providers", server.takeRequest().path)
        assertFailsWith<IllegalArgumentException> { client.addProviderKey("groq", " ") }
    }

    @Test
    fun liveCallStateMachineTransitions() {
        val call = LiveCallInfo("c-1", "b1", "Nova", "t1")
        var s: LiveCallState = LiveCallState.Idle
        s = LiveCallReducer.reduce(s, LiveCallEvent.StartRequested)
        assertIs<LiveCallState.Connecting>(s)

        s = LiveCallReducer.reduce(s, LiveCallEvent.CallObserved(call))
        assertIs<LiveCallState.Active>(s)
        assertFalse(s.muted)
        assertTrue(s.speaker)

        s = LiveCallReducer.reduce(s, LiveCallEvent.ToggleMute)
        assertTrue((s as LiveCallState.Active).muted)

        s = LiveCallReducer.reduce(s, LiveCallEvent.ToggleSpeaker)
        assertFalse((s as LiveCallState.Active).speaker)

        s = LiveCallReducer.reduce(s, LiveCallEvent.ConnectionLost)
        assertIs<LiveCallState.Reconnecting>(s)

        s = LiveCallReducer.reduce(s, LiveCallEvent.CallObserved(null))
        assertIs<LiveCallState.Ended>(s)

        s = LiveCallReducer.reduce(s, LiveCallEvent.ErrorOccurred("Missing OpenAI key", needsKey = true))
        assertIs<LiveCallState.Failed>(s)
        assertTrue(s.needsKey)
    }

    @Test
    fun chatFindUnreadDividerMarkdownAndFolderState() {
        fun msg(id: String, role: String, text: String) = Message(
            id = id, role = role, kind = "text", at = 1L, text = text,
            parentId = null, sendId = null, from = null, tool = null, card = null,
            attachments = emptyList(), raw = buildJsonObject {},
        )
        val msgs = listOf(
            msg("m1", "user", "Check deploy logs"),
            msg("m2", "assistant", "Deploy succeeded with 0 errors"),
            msg("m3", "assistant", "All checks passed"),
        )
        assertEquals(listOf("m2", "m1"), ChatSearch.findMatches(msgs, "deploy"))
        assertEquals("m2", ChatSearch.unreadDividerId(msgs, "m1"))
        assertNull(ChatSearch.unreadDividerId(msgs, "m3"))

        val md = ChatSearch.toMarkdown(msgs, "Nova")
        assertTrue(md.contains("### You\nCheck deploy logs"))
        assertTrue(md.contains("### Nova\nDeploy succeeded with 0 errors"))

        val bots = listOf(
            Bot.from(buildJsonObject { put("id", "b1"); put("name", "A"); put("threadId", "t1"); put("section", "Work"); put("unread", true) })!!,
            Bot.from(buildJsonObject { put("id", "b2"); put("name", "B"); put("threadId", "t2"); put("section", "Work"); put("unread", false) })!!,
        )
        assertEquals(1, FolderState.unreadCount(bots, "Work"))
        assertEquals(listOf("B", "A", "C"), FolderState.reorder(listOf("A", "B", "C"), 0, 1))
    }
}

private fun pad32(n: BigInteger): ByteArray {
    val raw = n.toByteArray()
    return when {
        raw.size == 32 -> raw
        raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
        else -> ByteArray(32 - raw.size) + raw
    }
}

internal fun signedTestSealKey(keyId: String = "k-1"): CardSealKey {
    val provider = BouncyCastleProvider()
    val kpg = KeyPairGenerator.getInstance("EC", provider)
    kpg.initialize(ECNamedCurveTable.getParameterSpec("secp256r1"))
    val idPair = kpg.generateKeyPair()
    val ephPair = kpg.generateKeyPair()
    val idPub = idPair.public as ECPublicKey
    val ephPub = ephPair.public as ECPublicKey
    val identity = "${Codec.base64url(pad32(idPub.w.affineX))}.${Codec.base64url(pad32(idPub.w.affineY))}"
    val unsigned = CardSealKey(keyId, Codec.base64url(pad32(ephPub.w.affineX)), Codec.base64url(pad32(ephPub.w.affineY)), identity, null)
    val signer = Signature.getInstance("SHA256withECDSA", provider)
    signer.initSign(idPair.private)
    signer.update(CardSeal.sealKeySigningInput(unsigned, identity))
    val der = signer.sign()
    val seq = ASN1Sequence.getInstance(der)
    val r = pad32((seq.getObjectAt(0) as ASN1Integer).positiveValue)
    val s = pad32((seq.getObjectAt(1) as ASN1Integer).positiveValue)
    return unsigned.copy(signature = Codec.base64url(r + s))
}
