package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.protocol.openbot.*
import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class LiveTest {
    private val pem = TeamAuth.encodePublicKeyPem(TeamAuth.generateKeyPair().public)
    private val fingerprint = remoteHostFingerprint(pem)
    private fun session(account: String, server: String) = decodeStoredSession(
        """{"apiUrl":"https://example.org","sessionToken":"sensitive","user":{"id":"$account","email":"a","name":null,"avatarUrl":null},"host":{"hostId":"$server","fingerprint":"$fingerprint"}}"""
    )

    @Test fun redeemVerifyRestoreIsolateAndRevoke() {
        val calls = mutableListOf<String>()
        val paired = pairOpenBot({ calls += "redeem"; session("a", "h") }, {
            calls += "directory"
            HostKey("h", "Home", pem)
        })
        assertEquals(listOf("redeem", "directory"), calls)
        val other = pairOpenBot({ session("b", "h") }, { HostKey("h", "Home", pem) })
        val second = pairOpenBot({ session("a", "j") }, { HostKey("j", "Home", pem) })
        val records = listOf(paired, other, second).associate { it.id to it.encode() }
        assertEquals(3, records.size)
        val restored = restoreSession(paired.id, records.getValue(paired.id))
        assertArrayEquals(paired.identity.private.encoded, restored.identity.private.encoded)
        assertFalse(restored.toString().contains("sensitive"))
        assertThrows(Exception::class.java) { restoreSession(other.id, paired.encode()) }
        assertThrows(TransportError.IdentityMismatch::class.java) {
            pairOpenBot({ session("a", "h") }, { HostKey("h", "Home", pem.trimEnd()+" ") })
        }
        val kept = records.revoke(paired.id)
        assertEquals(setOf(other.id, second.id), kept.keys)
    }

    private val agent = Upsert("a","1",json("""{"id":"a","name":"Agent"}"""))
    private fun json(text: String) = Json.parseToJsonElement(text).jsonObject
    @Test fun authenticatedSyncAckGapResetAndReconnect() = runTest {
        val writes = mutableListOf<SyncFrame>()
        val live = LiveSync(ServerKey("a", "h"))
        val rpc = OpenBotRpc { _, payload, _ ->
            assertEquals("/v1/compatibility", payload.jsonObject["path"]?.jsonPrimitive?.content)
            json("""{"status":200,"body":{"protocol":{"minimum":1,"maximum":10},"absent":[],"capabilities":["capability-baseline-v1","sync-v1","sync-log-meta-v1"]}}""")
        }
        live.open(ChatKey(TargetKind.AGENT, "a"))
        live.authenticated(rpc) { writes += it }
        assertTrue(writes.contains(Control(Subscribe(SyncNames.AGENTS, emptyList()))))
        assertTrue(writes.any { it is Control && it.message is LogSubscribe })
        val delta = Changes(SyncNames.AGENTS, listOf(agent), emptyList(), true)
        live.event(Event(1, delta))
        assertEquals(Ack(1), writes.last())
        assertThrows(Gap::class.java) { live.event(Event(3, delta)) }
        assertEquals(Ack(1), writes.last())
        live.authenticated(rpc) { writes += it }
        live.event(Reset(5))
        val barrier = (writes.last() as Control).message as Barrier
        live.event(Event(5, delta))
        live.event(Event(6, LogChanges("agent-messages.v1:a", emptyList(), emptyList(), "cursor", true, null, true)))
        live.event(Event(7, barrier))
        assertFalse(live.state.needsResync)
        assertEquals(Ack(7), writes.last())
    }

    @Test fun leavingBeforeResetDoesNotBlockFence() {
        val key = ServerKey("a", "h")
        val store = SyncStore()
        val sync = store.connect(key)
        sync.apply(Reset(1))
        val chat = ChatKey(TargetKind.AGENT, "a")
        sync.subscribe(LogSubscribe(chat.logName, null, 100))
        sync.recovering(Barrier("fence"))
        sync.unsubscribe(chat)
        sync.apply(Event(1, Barrier("fence")))
        assertFalse(store.state(key).value.needsResync)
    }

    @Test fun linkRoutesToOpenBotAndNeverPrintsTicket() {
        val ticket = "T".repeat(32)
        val url = "openbot://mobile-connect?api=https%3A%2F%2Fexample.org&ticket=$ticket&host=h&fingerprint=$fingerprint"
        val input = bot.openbot.nativeapp.protocol.Links.readScanned(url) as bot.openbot.nativeapp.protocol.Scanned.OpenBot
        assertEquals("h", input.pairing.binding?.hostId)
        assertFalse(input.toString().contains(ticket))
        assertNull(bot.openbot.nativeapp.protocol.Links.readScanned("$url&host=x"))
    }

    @Test fun pinsChannelsAndRootMessagesStaySeparate() {
        val pin = Upsert("snapshot","1",json("""{"items":[{"kind":"bot","id":"a"}]}"""))
        val row = LogRow("m","1",json("""{"id":"m","text":"Hi","author":"user","createdAt":"2026-01-01T00:00:00Z"}"""))
        val channel = agent.copy(value=json("""{"id":"a","name":"Team","members":[{"agentId":"a"}]}"""))
        val state = ServerState(collections = mapOf(SyncNames.AGENTS to mapOf("a" to agent),
            SyncNames.PINS to mapOf("snapshot" to pin), SyncNames.CHANNELS to mapOf("a" to channel)),
            chats = mapOf(ChatKey(TargetKind.AGENT, "a") to LogState(mapOf("m" to row))))
        val home = state.home()
        assertEquals(JsonPrimitive(true), home.bots.single()["pinned"])
        assertEquals("Hi", home.bots.single()["messages"]!!.jsonArray.single().jsonObject["text"]!!.jsonPrimitive.content)
        assertNotEquals(home.bots.single()["threadId"], home.rooms.single()["threadId"])
        assertNull(home.rooms.single()["messages"])
        val chat = ChatKey(TargetKind.AGENT, "a")
        assertNull(state.copy(unavailable = setOf(chat.metaName)).home().bots.single()["messages"])
        val inline = LogState(meta = json("""{"activeTurnId":"live"}"""))
        val old = pin.copy(value = json("""{"activeTurnId":"old"}"""))
        assertEquals("live", state.copy(chats = mapOf(chat to inline),
            collections = mapOf(chat.metaName to mapOf("snapshot" to old))).turn("a"))
    }

    @Test fun missingDedupeCapabilityFailsClosed() = runTest {
        val live = LiveSync(ServerKey("a", "h"))
        val rpc = OpenBotRpc { _, _, _ ->
            json("""{"status":200,"body":{"protocol":{"minimum":1,"maximum":10},"absent":["message-client-id-v1"],"capabilities":["capability-baseline-v1","sync-v1","sync-log-meta-v1"]}}""")
        }
        val failure = runCatching { live.authenticated(rpc) { fail("must not subscribe") } }.exceptionOrNull()
        assertTrue(failure is RpcFailure.Unsupported)
    }

    @Test fun approvalScopeAndTruncationGateAllowOnce() {
        val request = json("""{"botId":"a","requestId":3,"kind":"command","command":"pwd","truncated":false,"permissions":null}""")
        fun options(allow: Boolean, approval: JsonObject): String {
            val state = ServerState(collections = mapOf(SyncNames.AGENTS to mapOf("a" to agent)),
                chats = mapOf(ChatKey(TargetKind.AGENT, "a") to LogState()),
                runtime = buildJsonObject { putJsonArray("pendingApprovals") { add(approval) } })
            return state.home(allow).bots.single().getValue("messages").jsonArray.single().jsonObject
                .getValue("card").jsonObject.getValue("options").toString()
        }
        assertEquals("""["Allow once","Deny"]""", options(true,request))
        assertEquals("""["Deny"]""", options(false,request))
        assertEquals("""["Deny"]""", options(true,JsonObject(request + ("truncated" to JsonPrimitive(true)))))
    }

    @Test fun channelUsesCommandAndNestedMessage() = runTest {
        val chat = ChatKey(TargetKind.CHANNEL, "a")
        val rpc = OpenBotRpc { _, payload, _ ->
            assertEquals("/v1/channels/commands", payload.jsonObject.text("path"))
            assertEquals("send-1", payload.jsonObject["body"]!!.jsonObject.text("operationId"))
            json("""{"status":200,"body":{"id":"a"}}""")
        }
        assertTrue(Sends().send(rpc, chat, "hello", "send-1", null))
        val row = LogRow("m","1",json("""{"id":"m","channelId":"a","message":{"text":"hello","author":"user"}}"""))
        val state = ServerState(collections = mapOf(SyncNames.CHANNELS to mapOf("a" to agent)),
            chats = mapOf(chat to LogState(mapOf("m" to row))))
        assertEquals("hello", state.home().rooms.single().objects("messages").single().text("text"))
    }

    @Test fun retryUsesSameIdAndIgnoresDuplicates() = runTest {
        val ids = mutableListOf<String>()
        val rpc = OpenBotRpc { _, payload, _ ->
            ids += payload.jsonObject["body"]!!.jsonObject["clientMessageId"]!!.jsonPrimitive.content
            if (ids.size == 1) throw RpcFailure.Http(503)
            json("""{"status":200,"body":{"messageId":"m","deliveries":[]}}""")
        }
        val sends = Sends()
        repeat(3) {
            runCatching { sends.send(rpc, ChatKey(TargetKind.AGENT, "a"), "text", "same", null) }
        }
        assertEquals(listOf("same", "same"), ids)
    }
}
