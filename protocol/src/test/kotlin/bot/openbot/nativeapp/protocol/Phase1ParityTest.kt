package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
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
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class Phase1ParityTest {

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
    fun botLifecycleDeleteDuplicateChiefAndBulkDeleteTasks() = withServer { server, client ->
        // 1. Delete bot
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        client.deleteBot("bot-1")
        val delReq = server.takeRequest()
        assertEquals("DELETE", delReq.method)
        assertEquals("/api/bots/bot-1", delReq.path)

        // 2. Duplicate bot (POST /api/bots with restrictions + PATCH /api/bots/:newId with profile)
        val source = Bot.from(buildJsonObject {
            put("id", "bot-1")
            put("name", "Nova")
            put("title", "Researcher")
            put("description", "Finds papers")
            put("color", "purple")
            put("mascotBody", "kit")
            put("soul", "Be concise.")
            put("visibility", "admins")
            put("helperModel", false)
            put("threadId", "t-1")
        })!!
        server.enqueue(MockResponse().setResponseCode(201).setBody("""{"bot":{"id":"bot-2","name":"Nova copy","color":"purple","mascotBody":"kit","threadId":"t-2"}}"""))
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"bot":{"id":"bot-2","name":"Nova copy","title":"Researcher","color":"purple","mascotBody":"kit","threadId":"t-2"}}"""))
        val copy = client.duplicateBot(source)
        assertNotNull(copy)
        assertEquals("bot-2", copy.id)
        val createReq = server.takeRequest()
        assertEquals("POST", createReq.method)
        assertEquals("/api/bots", createReq.path)
        val createBody = WireJson.parseToJsonElement(createReq.body.readUtf8()).jsonObject
        assertEquals("Nova copy", createBody.str("name"))
        assertEquals("admins", createBody.str("visibility"))
        assertEquals(false, createBody.obj("settings")?.bool("helperModel"))
        val patchReq = server.takeRequest()
        assertEquals("PATCH", patchReq.method)
        assertEquals("/api/bots/bot-2", patchReq.path)
        val patchBody = WireJson.parseToJsonElement(patchReq.body.readUtf8()).jsonObject
        assertEquals("Researcher", patchBody.str("title"))
        assertEquals("Be concise.", patchBody.str("soul"))

        // 3. Make / Remove Chief of Staff
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"bot":{"id":"bot-1","name":"Nova","chiefOfStaff":true,"threadId":"t-1"}}"""))
        val chief = client.setChiefOfStaff("bot-1", true)
        assertTrue(chief?.chiefOfStaff == true)
        val chiefReq = server.takeRequest()
        assertEquals("PATCH", chiefReq.method)
        assertEquals("/api/bots/bot-1", chiefReq.path)
        assertEquals(true, WireJson.parseToJsonElement(chiefReq.body.readUtf8()).jsonObject.bool("chiefOfStaff"))

        // 4. Delete all conversations (POST /api/bots/:id/tasks/delete)
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"bot":{"id":"bot-1","name":"Nova","threadId":"t-fresh","tasks":[]},"deleted":["t-1","t-2"],"refused":[]}"""))
        val cleared = client.deleteAllTasks("bot-1", listOf("t-1", "t-2"))
        assertEquals("t-fresh", cleared?.threadId)
        val clearReq = server.takeRequest()
        assertEquals("POST", clearReq.method)
        assertEquals("/api/bots/bot-1/tasks/delete", clearReq.path)
        val clearBody = WireJson.parseToJsonElement(clearReq.body.readUtf8()).jsonObject
        assertEquals(listOf("t-1", "t-2"), clearBody.arr("threadIds")?.map { (it as JsonPrimitive).content })
    }

    @Test
    fun richCardsParseAndCallExactEndpoints() = withServer { server, client ->
        val signInMsg = Message.from(buildJsonObject {
            put("id", "m-signin")
            put("role", "bot")
            put("kind", "signin")
            put("at", 1000L)
            put("signIn", buildJsonObject {
                put("url", "https://example.com/login")
                put("site", "example.com")
                put("reason", "Need to export reports")
                put("place", "browser")
            })
        })!!
        assertEquals("example.com", signInMsg.signIn?.site)
        assertEquals("browser", signInMsg.signIn?.place)
        assertTrue(signInMsg.isRichCard)

        val secretMsg = Message.from(buildJsonObject {
            put("id", "m-secret")
            put("role", "bot")
            put("kind", "secret")
            put("at", 1001L)
            put("secret", buildJsonObject {
                put("target", "custom")
                put("label", "Stripe Key")
                put("description", "Used for billing queries")
                put("placeholder", "sk_live_...")
                put("helpUrl", "")
                put("requestKey", "rk-1")
            })
        })!!
        assertTrue(secretMsg.secret?.isCustom == true)
        assertEquals("Stripe Key", secretMsg.secret?.label)

        val connectorMsg = Message.from(buildJsonObject {
            put("id", "m-conn")
            put("role", "bot")
            put("kind", "connector")
            put("at", 1002L)
            put("connector", buildJsonObject {
                put("source", "composio")
                put("slug", "github")
                put("label", "GitHub")
                put("description", "Read issues and PRs")
                put("status", "required")
                put("resumeKey", "res-1")
            })
        })!!
        assertEquals("github", connectorMsg.connector?.slug)
        assertFalse(connectorMsg.connector?.isMcp == true)

        val widgetMsg = Message.from(buildJsonObject {
            put("id", "m-widget")
            put("role", "bot")
            put("kind", "widget")
            put("at", 1003L)
            put("widget", buildJsonObject {
                put("rev", 2)
                put("root", buildJsonObject {
                    put("type", "Card")
                    put("id", "n1")
                    put("title", "Deploy?")
                    put("confirm", buildJsonObject {
                        put("label", "Ship")
                        put("action", buildJsonObject { put("type", "submit") })
                    })
                })
            })
        })!!
        assertEquals(2, widgetMsg.widget?.rev)
        assertEquals("Deploy?", widgetMsg.widget?.root?.str("title"))

        val failedMsg = Message.from(buildJsonObject {
            put("id", "m-err")
            put("role", "bot")
            put("kind", "error")
            put("at", 1004L)
            put("text", "Provider key rejected")
            put("tool", buildJsonObject {
                put("name", "turn")
                put("ok", false)
                put("terminal", true)
                put("pickModel", true)
                put("errorRef", "ERR-42")
            })
        })!!
        assertEquals("Model unavailable", failedMsg.failedReply?.title)
        assertEquals("ERR-42", failedMsg.failedReply?.errorRef)
        assertTrue(failedMsg.failedReply?.pickModel == true)

        // Sign-in card done
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        client.answerSignInCard("bot-1", "m-signin", "t-1", "done")
        val signReq = server.takeRequest()
        assertEquals("POST", signReq.method)
        assertEquals("/api/bots/bot-1/sign-in-cards/m-signin/done", signReq.path)

        // Connector authorize
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"url":"https://auth.example.com/gh"}"""))
        val authUrl = client.authorizeConnectorCard("bot-1", "m-conn", "t-1")
        assertEquals("https://auth.example.com/gh", authUrl)
        assertEquals("/api/bots/bot-1/connector-cards/m-conn/authorize", server.takeRequest().path)

        // Widget action
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"ok":true}"""))
        client.sendWidgetAction("bot-1", "t-1", "m-widget", "confirm", 2, buildJsonObject { put("env", "prod") }, sendId = "send-9")
        val wReq = server.takeRequest()
        assertEquals("/api/bots/bot-1/messages", wReq.path)
        val wBody = WireJson.parseToJsonElement(wReq.body.readUtf8()).jsonObject
        assertEquals("confirm", wBody.obj("widgetAction")?.str("ref"))
        assertEquals(2, wBody.obj("widgetAction")?.int("rev"))
        assertEquals("prod", wBody.obj("widgetAction")?.obj("values")?.str("env"))
    }

    @Test
    fun cardSealVerifiesSignatureAndSealsWithHpke() {
        val provider = BouncyCastleProvider()
        val kpg = KeyPairGenerator.getInstance("EC", provider).apply {
            initialize(ECNamedCurveTable.getParameterSpec("secp256r1"))
        }
        val identityPair = kpg.generateKeyPair()
        val ephemeralPair = kpg.generateKeyPair()

        fun fixed32(v: BigInteger): ByteArray {
            val raw = v.toByteArray()
            return when {
                raw.size == 32 -> raw
                raw.size > 32 -> raw.copyOfRange(raw.size - 32, raw.size)
                else -> ByteArray(32 - raw.size) + raw
            }
        }
        fun xy(pub: ECPublicKey): Pair<String, String> =
            Codec.base64url(fixed32(pub.w.affineX)) to Codec.base64url(fixed32(pub.w.affineY))

        val (idX, idY) = xy(identityPair.public as ECPublicKey)
        val identity = "$idX.$idY"
        val (ephX, ephY) = xy(ephemeralPair.public as ECPublicKey)
        val unsignedKey = CardSealKey("key-1", ephX, ephY, identity, null)

        val signer = Signature.getInstance("SHA256withECDSA", provider)
        signer.initSign(identityPair.private)
        signer.update(CardSeal.sealKeySigningInput(unsignedKey, identity))
        val der = signer.sign()
        val seq = ASN1Sequence.getInstance(der)
        val r = fixed32((seq.getObjectAt(0) as ASN1Integer).positiveValue)
        val s = fixed32((seq.getObjectAt(1) as ASN1Integer).positiveValue)
        val validKey = unsignedKey.copy(signature = Codec.base64url(r + s))

        val sealed = CardSeal.sealCardSecret("super-secret", validKey, "bot-1", "t-1", "m-1", "rk-1", remember = true)
        assertEquals("key-1", sealed.keyId)
        assertEquals(65, Codec.unbase64(sealed.encapsulatedKey).size)
        assertTrue(sealed.ciphertext.isNotBlank())

        // Tampered keyId must fail verification
        assertFailsWith<SealTrustError> {
            CardSeal.sealCardSecret("super-secret", validKey.copy(keyId = "tampered"), "bot-1", "t-1", "m-1", "rk-1", remember = true)
        }
    }

    @Test
    fun audioAttachmentBytesAllowlistsExtensions() = withServer { server, client ->
        server.enqueue(MockResponse().setResponseCode(200).setBody("AUDIOBYTES"))
        val bytes = client.audioAttachmentBytes("/api/attachments/note-123.m4a")
        assertNotNull(bytes)
        assertEquals("AUDIOBYTES", bytes.decodeToString())
        assertEquals("/api/attachments/note-123.m4a", server.takeRequest().path)

        // Disallowed extension & traversal rejected before network call
        assertNull(client.audioAttachmentBytes("../etc/passwd"))
        assertNull(client.audioAttachmentBytes("script.exe"))
        assertEquals(1, server.requestCount)
    }

    @Test
    fun notificationRouteHandlesRoomAndBotTargetsAndRoundTrips() {
        val roomUri = NotificationRoute.buildOpenUri(botId = "bot-1", roomId = "room-9", threadId = "t-room")
        assertEquals("openbot-native://open?group=room-9&thread=t-room", roomUri)
        val parsedRoom = Links.parseOpenLink(roomUri)
        assertEquals("room-9", parsedRoom?.get("group"))
        assertEquals("t-room", parsedRoom?.get("thread"))
        assertNull(parsedRoom?.get("bot"))
        assertEquals("group:room-9", NotificationRoute.stackKey("bot-1", "room-9"))

        val botUri = NotificationRoute.buildOpenUri(botId = "bot-1", roomId = null, threadId = "t-bot")
        assertEquals("openbot-native://open?bot=bot-1&thread=t-bot", botUri)
        val parsedBot = Links.parseOpenLink(botUri)
        assertEquals("bot-1", parsedBot?.get("bot"))
        assertEquals("t-bot", parsedBot?.get("thread"))
        assertNull(parsedBot?.get("group"))
        assertEquals("bot:bot-1", NotificationRoute.stackKey("bot-1", null))
    }
}
