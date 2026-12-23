package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.assertFalse
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PushTest {
    @Test fun opensNodePreviewAndRejectsTampering() {
        val key = Codec.base64url(ByteArray(32) { 7 })
        val box = "On2b5CvQ3_126W8eEGfaRojDj8198f4nMjcSyJWcdE2mkGIY2t_W1vfPm2wPjfqrYJEuzLBPWMVdYydFpJ-Oa9pK_yHZig"
        val push = PushPayload.from(mapOf("OpenBot" to "1", "kind" to "message", "threadId" to "t", "sealed" to box))!!
        assertEquals("Friday ✓", push.preview(key))
        assertNull(push.preview(Codec.randomToken()))
        assertNull(push.copy(sealed = box.dropLast(2) + "AA").preview(key))
        assertNull(push.copy(sealed = "!").preview(key))
        assertNull(push.copy(sealed = Codec.base64url(ByteArray(70))).preview(key))
    }

    @Test fun readOnlyClearsTheSameLine() {
        val read = PushPayload.from(mapOf("OpenBot" to "1", "kind" to "read", "threadId" to "t", "id" to "old"))!!
        assertTrue(read.clears("old"))
        assertFalse(read.clears("new"))
        assertFalse(read.clears(null))
        assertFalse(read.copy(id = "").clears(""))
    }

    @Test fun repairsMissingPreviewAndReportsPresence() = runTest {
        MockWebServer().use { server ->
            server.start()
            val client = WorkspaceClient(DirectTransport(server.url("").toString().removeSuffix("/"), "test", "test"))
            val key = Codec.randomToken()
            val publicKey = previewPublicKey(key)
            assertEquals(32, Codec.unbase64(publicKey).size)
            server.enqueue(MockResponse().setBody("""{"previewKey":false,"delivering":true}"""))
            server.enqueue(MockResponse().setBody("""{"delivering":true}"""))
            assertTrue(client.registerPush("test-token", publicKey, checkExisting = true))
            assertEquals("/api/mobile/device", server.takeRequest().path)
            val put = server.takeRequest()
            assertEquals("PUT", put.method)
            assertEquals("/api/mobile/push", put.path)
            val body = WireJson.parseToJsonElement(put.body.readUtf8()).jsonObject
            assertEquals(setOf("service", "token", "draws", "previewKey"), body.keys)
            assertTrue(body.str("previewKey") == publicKey && publicKey != key)
            server.enqueue(MockResponse().setBody("""{"previewKey":true,"delivering":false}"""))
            assertFalse(client.registerPush("test-token", publicKey, checkExisting = true))
            assertEquals("/api/mobile/device", server.takeRequest().path)
            for (away in listOf(false, true)) {
                server.enqueue(MockResponse().setBody("{}"))
                client.mobilePresence(away, "chat")
                val ping = server.takeRequest()
                assertEquals("PUT", ping.method)
                assertEquals("/api/mobile/presence", ping.path)
                val data = WireJson.parseToJsonElement(ping.body.readUtf8()).jsonObject
                assertEquals(away, data.bool("away"))
                assertEquals(if (away) null else "chat", data.str("threadId"))
            }
            server.enqueue(MockResponse().setBody("{}"))
            client.unregisterPush()
            assertEquals("DELETE", server.takeRequest().method)
        }
    }

    @Test fun workspaceRoundTrip() {
        val p = PushPayload.from(mapOf("OpenBot" to "1", "kind" to "message", "threadId" to "t", "environmentId" to "second"))!!
        val uri = NotificationRoute.buildOpenUri(null, null, p.threadId, p.environmentId)
        assertEquals("second", Links.parseOpenLink(uri)?.get("env"))
        assertNull(Links.parseOpenLink(uri + "&env=other"))
    }
    @Test fun dataPushParses() {
        val p = PushPayload.from(mapOf("OpenBot" to "1", "kind" to "message", "botId" to "b1", "threadId" to "t1", "id" to "m1", "botName" to "Scout", "badge" to "3"))!!
        assertEquals("Scout", p.botName); assertEquals(3, p.badge); assertEquals("New message", p.line)
    }

    @Test fun askAndRead() {
        assertEquals("Needs your answer", PushPayload.from(mapOf("OpenBot" to "1", "kind" to "approval", "threadId" to "t", "requestId" to "r"))!!.line)
        assertTrue(PushPayload.from(mapOf("OpenBot" to "1", "kind" to "read", "threadId" to "t"))!!.isRead)
    }

    @Test fun notOurs() {
        assertNull(PushPayload.from(mapOf("kind" to "message", "threadId" to "t")))
        assertNull(PushPayload.from(mapOf("OpenBot" to "1", "kind" to "message")))
    }
}
