package io.github.ichiro786.openbotnative.data.openbot

import io.github.ichiro786.openbotnative.protocol.openbot.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class SyncStoreTest {
    private val scope = ServerKey("a","s")
    private val store = SyncStore()
    private val session = store.connect(scope)
    private val collection = "agents.v1"
    private fun delta(value: String, synced: Boolean = true) =
        Changes(collection,listOf(Upsert("id",value,JsonPrimitive(value))),emptyList(),synced)

    @Test fun snapshotDeltaGapResetAndIsolation() {
        val state = store.state(scope)
        session.replace(collection, listOf(Upsert("old","1",JsonNull)))
        session.replace(collection, emptyList())
        assertTrue(state.value.collections.getValue(collection).isEmpty())
        session.apply(Event(1, delta("private",false)))
        assertTrue(state.value.collections.getValue(collection).isEmpty())
        session.apply(Event(2,Changes(collection,emptyList(),emptyList(),true)))
        session.apply(Event(2,delta("replay")))
        for (other in listOf(ServerKey("a","other"), ServerKey("other","s"))) {
            store.connect(other).apply(Event(1,delta("other")))
            assertEquals("other",store.state(other).value.collections.getValue(collection).getValue("id").version)
        }
        assertEquals("private",state.value.collections.getValue(collection).getValue("id").version)
        assertFalse(state.value.toString().contains("private"))
        session.apply(Event(4,Barrier("missing")))
        assertTrue(state.value.needsResync)
        assertEquals(Ack(2), state.value.ack)
        assertNull(state.value.lastBarrier)
        session.apply(Reset(9))
        assertEquals(Ack(8),state.value.ack)
        assertTrue(state.value.needsResync)
        session.apply(Event(9,delta("new")))
        session.apply(Event(10,Barrier("ok")))
        assertEquals("ok",state.value.lastBarrier)
        session.apply(Event(11,Changes(collection,emptyList(),listOf("id"),true)))
        assertTrue(state.value.collections.getValue(collection).isEmpty())
        val next = store.connect(scope)
        next.apply(Event(1,delta("current")))
        session.apply(Reset(2))
        session.replace(collection,emptyList())
        session.apply(Event(2,delta("stale")))
        assertEquals("current",state.value.collections.getValue(collection).getValue("id").version)
    }

    @Test fun latePagesRespectDeletesAndThreadIdentity() {
        val log = "agent-messages.v1:a"
        val row = LogRow("1","a",JsonNull)
        val chat = ChatKey(TargetKind.AGENT,"a")
        val thread = chat.copy(threadId="t")
        session.replaceChat(thread,listOf(row))
        session.apply(Event(1,LogChanges(log,listOf(row),emptyList(),"c",true,"older",true)))
        session.requestPage(Older(log,"p","older",10))
        session.apply(Event(2,LogChanges(log,emptyList(),listOf("1"),"d",false,null,true)))
        session.apply(Event(3,Page(log,"p",listOf(row,row.copy(key="0")),null,true)))
        val chats = store.state(scope).value.chats
        assertEquals(setOf("0"),chats.getValue(chat).rows.keys)
        assertEquals(setOf("1"),chats.getValue(thread).rows.keys)
        assertFalse(chat.copy(kind=TargetKind.CHANNEL) in chats)
    }

    @Test fun unavailableClearsDataUntilResubscribed() {
        session.apply(Event(1, delta("old")))
        session.apply(Event(2, Unavailable(collection)))
        session.apply(Event(3, delta("late")))
        assertFalse(collection in store.state(scope).value.collections)
        assertTrue(collection in store.state(scope).value.unavailable)
        assertEquals(listOf(Subscribe(collection, emptyList())), session.subscribe(collection))
        session.apply(Event(4, delta("new")))
        assertEquals("new", store.state(scope).value.collections.getValue(collection).getValue("id").version)
    }

    @Test fun recoveryRequiresMatchingFenceAndLogBaseline() {
        val state = store.state(scope)
        val log = LogChanges("agent-messages.v1:a", listOf(LogRow("m", "o", JsonNull)), emptyList(),
            "cursor", false, "older", true)
        session.apply(Reset(3))
        session.recovering(Barrier("recover"))
        session.apply(Event(3, log))
        assertTrue(state.value.chats.isEmpty())
        session.apply(Event(4, Barrier("other")))
        assertTrue(state.value.needsResync)
        session.apply(Event(5, log.copy(reset = true, synced = false)))
        session.apply(Event(6, log))
        session.apply(Event(7, Barrier("recover")))
        assertFalse(state.value.needsResync)
        assertEquals("older", state.value.chats.values.single().olderCursor)
        session.apply(Event(8, Unavailable(state.value.chats.keys.single().metaName)))
        assertTrue(state.value.chats.isEmpty())
        session.apply(Event(9, log.copy(reset = true)))
        assertTrue(state.value.chats.isEmpty())
        session.apply(Event(10, Unavailable(log.log)))
        assertTrue(state.value.chats.isEmpty())
    }

    @Test fun subscribeChunksOnlyCommittedVersions() {
        session.replace(collection, List(1001) { Upsert("k$it", "v", JsonNull) })
        session.apply(Event(1, delta("pending", false)))
        val next = store.connect(scope)
        val chunks = next.subscribe(collection)
        assertEquals(listOf(true, false), chunks.map { it.more })
        assertEquals(1000, chunks.first().have.size)
        assertEquals(listOf(KeyVersion("k1000", "v")), chunks.last().have)
        assertTrue(session.subscribe(collection).isEmpty())
    }
}
