package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ThreadsTest {
    private val calls = mutableListOf<JsonObject>()
    private val task = """{"agentId":"a","id":"t","threadId":"th","origin":"agent","title":"Research","state":"queued","hold":"usage-limit","outcome":null,
        "progress":null,"error":null,"queuedMessages":[{"deliveryId":"d"}],"createdAt":"2026-12-21T09:00:00Z","updatedAt":"2026-12-21T09:00:00Z","closedAt":null,
        "model":{"provider":"codex","model":"gpt-5","reasoningEffort":"high"}}"""

    private fun session(vararg replies: String, offered: Set<String> = emptySet(), absent: Set<String> = emptySet()): IntegrationSession {
        val queue = ArrayDeque(replies.toList())
        return IntegrationSession(OpenBotRpc { _, payload, _ ->
            calls += payload.jsonObject
            buildJsonObject { put("status", 200); put("body", Json.parseToJsonElement(queue.removeFirst())) }
        }, offered, absent)
    }

    @Test fun aThreadSaysWhatItWaitsForAndWhichModelItUses() = runTest {
        val thread = session("""{"agentId":"a","tasks":[$task]}""").tasks("a").single()
        assertEquals("Waiting for the plan limit to reset", thread.status)
        assertEquals("th", thread.thread)
        assertEquals("gpt-5", thread.model?.model)
        assertEquals(1, thread.waiting)
        assertTrue(thread.byAgent && thread.busy && !thread.closed)
    }

    @Test fun filesModelsAndRepliesPickTheRouteThatCarriesThem() = runTest {
        val peer = session(task, task, """{"messageId":"m","deliveries":[]}""", """{"messageId":"m","deliveries":[]}""", offered = setOf("thread-models-v1"))
        peer.sendTask("a", null, "Go", "c1", listOf("f1"))
        peer.sendTask("a", null, "Go", "c2", model = ModelChoice("codex", "gpt-5"))
        peer.sendTask("a", "t", "", "c3", listOf("f1"))
        peer.sendTask("a", "t", "Yes", "c4", reply = "m9")
        assertEquals(listOf("/v1/agent-threads/start-with-files", "/v1/thread-models/start", "/v1/agent-threads/send-with-files", "/v1/agent-threads/send-reply"),
            calls.map { it.text("path") })
        assertEquals("m9", calls.last().record("body").text("replyToMessageId"))
        assertThrows(RpcFailure.Unsupported::class.java) { kotlinx.coroutines.runBlocking { session().sendTask("a", null, "Go", "c", model = ModelChoice("codex", "gpt-5")) } }
    }

    @Test fun archivedThreadsPageFromTheLastRow() = runTest {
        val peer = session("""{"tasks":[$task],"hasMore":true}""", """{"tasks":[],"hasMore":false}""", offered = setOf("agent-archived-threads-v1"))
        val page = peer.archivedThreads("a")
        assertEquals(JsonNull, calls.first().record("body")["before"])
        assertNull(peer.archivedThreads("a", page.next).next)
        assertEquals("th", calls.last().record("body").record("before").text("threadId"))
    }

    @Test fun anOlderHostArchivesOneByOne() = runTest {
        assertEquals(setOf("t", "u"), session("{}", "{}").archiveThreads("a", listOf("t", "u")))
        assertEquals(listOf("/v1/agent-tasks/close", "/v1/agent-tasks/close"), calls.map { it.text("path") })
        calls.clear()
        assertEquals(setOf("t"), session("""{"taskIds":["t"]}""", offered = setOf("agent-threads-archive-v1")).archiveThreads("a", listOf("t", "u")))
    }

    @Test fun threadMessagesLookLikeTheChatAndKeepTheirThread() = runTest {
        val read = session("""{"botId":"a","activeTurnId":null,"messages":[
            {"id":"m1","author":"user","text":"Hi","createdAt":"2026-12-21T09:00:00Z","status":"completed"},
            {"id":"m2","author":"assistant","itemType":"final_answer","text":"Hello","createdAt":"2026-12-21T09:00:01Z","status":"completed"}],
            "pageInfo":{"hasOlder":true,"olderCursor":"x"}}""").readThread("a", "t")
        assertEquals(listOf("Hi", "Hello"), read.messages.map { it.text })
        assertEquals("t", read.messages.first().raw.text("taskId"))
        assertEquals("m1", read.older)
    }

    @Test fun channelWorkSaysWhyItWaits() = runTest {
        val waits = session("""{"channel":{"id":"c"},"throughSequence":1,"tasks":[
            {"id":"t1","ownerAgentId":"a","instruction":"Build","state":"queued","revision":2},
            {"id":"t2","ownerAgentId":"b","instruction":"Test","state":"running","revision":1},
            {"id":"t3","ownerAgentId":"b","instruction":"Old","state":"completed","revision":1}],
            "waits":[{"taskId":"t1","agentId":"a","reason":"agent-busy","channelId":"d","channelName":"Design"}]}""").channelWaits("c")
        assertEquals(listOf("The agent is busy in Design", "Working"), waits.map { it.reason })
    }

    @Test fun channelThreadsBelongToTheirChannel() = runTest {
        fun row(id: String, channel: String) = """{"id":"$id","parentChannelId":"$channel","title":"T","archived":false,"createdAt":"","updatedAt":"2026-12-21T09:00:00Z",
            "unreadCount":2,"activeTasks":0,"openTasks":0,"lastMessage":{"authorName":"Nova","text":"Done","at":""},"threads":[]}"""
        val peer = session("""{"threads":[${row("x", "c")}],"next":"x"}""", """{"threads":[${row("y", "other")}]}""", "{}", offered = setOf("channel-threads-v1"))
        assertEquals("Nova: Done", peer.channelThreads("c").single().preview)
        assertEquals("x", calls[1].record("body").text("after"))
        val made = peer.channelThread("create", null, "c", " Plan ")
        assertEquals(made, calls.last().record("body").text("threadId"))
        assertEquals("Plan", calls.last().record("body").text("title"))
    }

    @Test fun queueEditsHoldTheMessageUntilItIsSaved() = runTest {
        val peer = session("null", "null", "null")
        val edit = QueueEdit(peer, "a", "d")
        edit.begin(); edit.save("New", listOf("f")); peer.reorderQueue("a", listOf("d", "e"))
        val (begin, save, order) = calls
        assertEquals(begin.record("body").text("editId"), save.record("body").text("editId"))
        assertEquals(listOf("begin", "save"), listOf(begin, save).map { it.record("body").text("action") })
        assertEquals("/v1/agents/a/queue/reorder", order.text("path"))
    }
}
