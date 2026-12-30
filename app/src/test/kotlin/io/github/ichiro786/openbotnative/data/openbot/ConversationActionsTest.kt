package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ConversationActionsTest {
    private val calls = mutableListOf<JsonObject>()
    private fun session(vararg results: String): IntegrationSession {
        val bodies = results.iterator()
        return IntegrationSession(OpenBotRpc { _, payload, _ ->
            calls += payload.jsonObject
            Json.parseToJsonElement("""{"status":200,"body":${bodies.next()}}""")
        })
    }

    @Test fun searchEncodesQueryAndMapsAgentResults() = runTest {
        val hits = session("""{"results":[{"agentId":"a","message":{"id":"m","text":"Reply"}}]}""")
            .searchMessages("one & two", mapOf("a" to "Bot")).rows
        assertEquals("/v1/messages/search-threads", calls.single().text("path"))
        assertEquals("one & two", calls.single().record("body").text("query"))
        assertEquals("AGENT:a", hits.single().threadId)
        assertEquals("Bot", hits.single().title)
    }

    @Test fun pinPreservesUnrelatedChannelsAndChecksSavedSnapshot() = runTest {
        val channel = """{"kind":"channel","id":"c"}"""
        val first = """{"items":[$channel]}"""
        val next = """{"items":[$channel,{"kind":"agent","id":"a"}]}"""
        session(first, next).setPinned("agent", "a", true)
        assertEquals("/v1/sidebar-pins/set", calls.last().text("path"))
        assertEquals(Json.parseToJsonElement(next), calls.last()["body"])
        assertTrue(runCatching { session(first, first).setPinned("agent", "a", true) }.isFailure)
    }

    @Test fun pinsAreScopedAndDeleteTargetsOneMessage() = runTest {
        val pins = """{"agentId":"a","pins":[{"messageId":"m","taskId":null,"text":"Pinned"}]}"""
        val peer = session(pins, pins, "{}", "{}", "{}")
        assertEquals("m", peer.messagePins("a").single().id)
        peer.setMessagePin("a", "m", true)
        assertEquals(JsonNull, calls.last().record("body")["taskId"])
        peer.deleteMessage("a", null, "m")
        assertEquals("/v1/messages/delete", calls.last().text("path"))
        peer.deleteMessage("a", null, "m", "t")
        assertEquals("/v1/messages/delete-task", calls.last().text("path"))
        assertEquals("t", calls.last().record("body").text("taskId"))
        peer.deleteMessage(null, "c", "m")
        assertEquals("/v1/channels/messages/delete", calls.last().text("path"))
        assertTrue(runCatching { session(pins).messagePins("b") }.isFailure)
    }

    @Test fun channelReadUsesHostSequenceAndVerifiesChannel() = runTest {
        val peer = session("""{"channel":{"id":"c"},"throughSequence":17}""", """{"id":"c"}""")
        peer.markChannelRead("c")
        assertEquals("/v1/channels/read", calls.first().text("path"))
        assertEquals(17L, calls.last().record("body").count("throughSequence"))
        assertEquals("read", calls.last().record("body").text("type"))
        assertTrue(runCatching { session("""{"channel":{"id":"wrong"},"throughSequence":19}""").markChannelRead("c") }.isFailure)
        assertEquals(3, calls.size)
    }

    @Test fun tasksStayBoundToAgentAndRetriesKeepClientMessageId() = runTest {
        val task = """{"agentId":"a","id":"t","title":"Research","state":"idle"}"""
        val peer = session(task, """{"agentId":"a","tasks":[$task]}""",
            """{"agentId":"a","messages":[{"id":"m1","author":"user","text":"Hello","createdAt":"2026-12-21T09:00:00Z"}]}""",
            """{"messageId":"m","deliveries":[]}""", "{}", "{}", "{}")
        assertEquals("t", peer.sendTask("a", null, "Research", "first"))
        assertEquals("Research", peer.tasks("a").single().title)
        assertEquals("Hello", peer.readThread("a", "t").messages.single().text)
        peer.sendTask("a", "t", "Continue", "second")
        assertEquals("second", calls.last().record("body").text("clientMessageId"))
        for (action in listOf("stop","close","reopen")) peer.changeTask("a","t",action)
        assertEquals(listOf("start","list","read","send","stop","close","reopen"),
            calls.map { it.string("path").substringAfterLast('/') })
        assertTrue(runCatching { session(task).sendTask("b", null, "Research", "first") }.isFailure)
        assertTrue(runCatching { peer.changeTask("a", "t", "delete") }.isFailure)
        assertEquals(8, calls.size)
    }

    @Test fun hidingRequiresAdminAndAnAuthoritativeSnapshot() = runTest {
        val role = """{"role":"admin","disabled":false}"""
        val hidden = """{"agents":[{"agentId":"a","hiddenAt":"2026-01-01"}]}"""
        val peer = session(role, hidden, role, """{"agents":[]}""")
        peer.hideAgent("a", true)
        assertEquals("/v1/hidden-agents/set", calls.last().text("path"))
        peer.hideAgent("a", false)
        assertEquals(JsonPrimitive(false), calls.last().record("body")["hidden"])
        assertTrue(runCatching { session(role, hidden).hideAgent("a", false) }.isFailure)
        assertTrue(runCatching { session("""{"role":"member","disabled":false}""").hideAgent("a", true) }.isFailure)
        assertEquals(7, calls.size)
    }

    @Test fun unreadFromUsesExactAgentAndMessage() = runTest {
        session("""{"unreadCount":2,"firstUnreadMessageId":"m","throughMessageId":"previous"}""").unreadFrom("a", "m")
        assertEquals("/v1/conversations/unread-from", calls.single().text("path"))
        assertEquals("a", calls.single().record("body").text("agentId"))
        assertEquals("m", calls.single().record("body").text("fromMessageId"))
    }

    @Test fun automaticReceiptsNeverFetchNewerMessages() = runTest {
        val peer = session("""{"unreadCount":1}""", """{"id":"c"}""")
        peer.mark("a", false, "shown")
        peer.markChannelRead("c", 13L)
        assertEquals("shown", calls.first().record("body").text("throughMessageId"))
        assertEquals(13L, calls.last().record("body").count("throughSequence"))
        assertEquals(2, calls.size)
    }

    @Test fun sidebarUsesHostFolderIdsAndPreservesMembership() = runTest {
        val first = """{"revision":1,"sections":[{"id":"f","name":"Work"}],"order":["f"],"agentAssignments":{},"agentOrder":[]}"""
        val saved = first.replace("{}", """{"a":"f"}""").replace(":1,",":2,")
        val peer = session(first, saved)
        val result = peer.moveAgents(listOf("a"), "Work")
        assertEquals("Work", result.assignments["a"])
        assertEquals("f", calls.last().record("body").text("sectionId"))
        assertEquals("assign", calls.last().record("body").text("type"))
        assertTrue(runCatching { session(first, first).moveAgents(listOf("a"), "Work") }.isFailure)
    }

    @Test fun markReadUsesMostRecentHostBoundary() = runTest {
        val peer = session("""{"messages":[{"id":"last"}]}""", """{"unreadCount":0}""", """{"unreadCount":1}""")
        peer.mark("a", false)
        assertEquals("last", calls.last().record("body").text("throughMessageId"))
        peer.mark("a", true)
        assertEquals("/v1/agents/a/conversation/unread", calls.last().text("path"))
    }

    @Test fun removingReactionSendsNullAndUnsafeIdsCannotReachHost() = runTest {
        val peer = session("{}")
        peer.react("a", "m", null)
        assertEquals(JsonNull, calls.single().record("body")["emoji"])
        assertTrue(runCatching { peer.react("../a", "m", "heart") }.isFailure)
        assertEquals(1, calls.size)
    }
}
