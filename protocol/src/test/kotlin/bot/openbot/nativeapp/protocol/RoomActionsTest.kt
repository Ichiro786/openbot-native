package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import kotlin.test.*

class RoomActionsTest {
    private val calls = mutableListOf<Pair<String, String>>()
    private val client = WorkspaceClient(object : Transport {
        override val kind = "test"
        override val label = kind
        override fun close() {}
        override suspend fun call(method: String, path: String, headers: Map<String, String>, body: ByteArray?, stream: Boolean, timeoutMs: Long): Reply {
            calls += "$method $path" to body!!.decodeToString()
            val response = when {
                path.endsWith("/messages") -> """{"queued":true,"queueId":"q"}"""
                path.endsWith("/steer") -> """{"steered":true}"""
                method == "PATCH" -> """{"queued":true,"group":{"id":"r","threadId":"t","name":"Room"}}"""
                else -> "{}"
            }
            return Reply(200, emptyMap(), response.byteInputStream())
        }
    })

    private fun card(body: String) = Message.from(WireJson.parseToJsonElement("""{"id":"m","card":$body}""").jsonObject)!!

    @Test fun skillApprovalBindsReviewToProposal() = runTest {
        val proposal = card("""{"requestId":"req","skillRequest":{"sha256":"digest"}}""")
        client.answerCard(null, "t", proposal, CardReply.Choose("Enable"))
        assertEquals("POST /api/threads/t/respond", calls.single().first)
        val body = WireJson.parseToJsonElement(calls.single().second).jsonObject
        assertEquals("digest", body.str("reviewedSha256"))
        assertEquals("allow", body.str("behavior"))
        client.answerCard("b", "t", proposal, CardReply.Choose("Deny"))
        assertFalse(calls.last().second.contains("reviewedSha256"))
    }

    @Test fun legacyRoomCardsNeverFallThroughToDirectMessages() = runTest {
        assertFailsWith<IllegalArgumentException> { client.answerCard(null, "t", card("{}"), CardReply.Answer("yes")) }
        assertTrue(calls.isEmpty())
    }

    @Test fun roomSteerUsesTheReturnedQueueId() = runTest {
        val sent = client.send(null, "r", "t", "also this", followUp = "steer")
        assertFalse(calls.single().second.contains("followUp"))
        assertTrue(client.steerRoomQueued("r", "t", sent.str("queueId")!!).bool("steered") == true)
        assertEquals("POST /api/groups/r/queue/q/steer", calls.last().first)
    }

    @Test fun deferredModeIsReported() = runTest {
        var deferred = false
        client.patchRoom("r", responder = Responder.Auto) { deferred = true }
        assertTrue(deferred)
        assertTrue(calls.single().second.contains("defaultResponder"))
    }
}
