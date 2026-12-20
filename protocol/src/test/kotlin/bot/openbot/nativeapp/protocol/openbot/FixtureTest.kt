package bot.openbot.nativeapp.protocol.openbot

import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class FixtureTest {
    private val pairing = Pairing("https://fixture.invalid", "test-ticket")

    @Test fun authAndScope() = runBlocking {
        val client = FixtureClient()
        assertFalse(pairing.toString().contains(pairing.ticket))
        assertTrue(runCatching { client.agents() }.isFailure)
        assertTrue(runCatching { client.pair(Pairing(pairing.api, "wrong")) }.isFailure)
        assertEquals("fixture", client.pair(pairing).serverId)
        assertTrue(runCatching { client.messages("missing") }.isFailure)
    }

    @Test(timeout = 5000) fun conversationAndReplay() = runBlocking {
        val client = FixtureClient()
        client.pair(pairing)
        val session = client.sessions(client.agents().single().id).single()
        val file = client.upload(session.id, "note.txt", "text/plain", byteArrayOf(42))
        assertArrayEquals(byteArrayOf(42), client.download(file.id))
        val sent = client.send(session.id, "hello", listOf(file.id))
        assertTrue(runCatching { client.discard(file.id) }.isFailure)
        val draft = client.upload(session.id, "draft", "text/plain", byteArrayOf(1))
        client.discard(draft.id)
        assertTrue(runCatching { client.download(draft.id) }.isFailure)
        val events = client.events(after = 0).take(3).toList()
        assertEquals(listOf(1L, 2L, 3L), events.map { it.sequence })
        assertEquals(sent, events.first().message)
        assertFalse(events[1].message.complete)
        assertEquals(client.messages(session.id).last(), events.last().message)
        assertEquals(events.drop(2), client.events(after = 2).take(1).toList())
        assertTrue(runCatching { client.send(session.id, "bad", listOf("missing")) }.isFailure)
    }

    @Test fun decisionIsSingleUse() = runBlocking {
        val client = FixtureClient()
        client.pair(pairing)
        val request = client.pending().single()
        client.respond(request.id, Decision.Deny)
        assertTrue(client.pending().isEmpty())
        assertTrue(runCatching { client.respond(request.id, Decision.AllowOnce) }.isFailure)
    }
}
