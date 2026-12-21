package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.protocol.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class OpenBotCacheTest {
    private val cached = Snapshot.from(Json.parseToJsonElement("""{"bots":[{"id":"a","name":"Atlas","threadId":"AGENT:a",
        "mascotBody":"lilac","messages":[{"id":"1","text":"Hello","role":"user"},{"id":"2","card":{"requestId":"stale"}}]}]}""").jsonObject)

    @Test fun protectedSnapshotSurvivesPartialSyncButNotDeletionOrDeniedAccess() {
        val home = cached.cachedHome()
        assertTrue(home.loaded)
        assertEquals(Link.Connecting, home.link)
        assertEquals("lilac", home.bots.single().body)
        assertEquals("Hello", home.bots.single().messages!!.single().text)
        assertEquals(home.bots, home.revalidated(WorkspaceState(link = Link.Syncing)).bots)
        assertTrue(home.revalidated(WorkspaceState(link = Link.Online("OpenBot"), loaded = true)).bots.isEmpty())
        assertTrue(home.revalidated(WorkspaceState(link = Link.Removed)).bots.isEmpty())
    }

    @Test fun denialWhileSyncingEvictsCachedHistoryBeforeBarrier() {
        val home = cached.cachedHome()
        val partial = home.revalidated(WorkspaceState(link = Link.Syncing), setOf("AGENT:a"))
        assertNull(partial.bots.single().messages)
        assertFalse(partial.cacheSnapshot().toJson().toString().contains("Hello"))
    }

    @Test fun keepPreviousMessagesUntilLogResetsEvenWhenHomeIsReady() {
        val home = cached.cachedHome()
        val bot = home.bots.single().copy(name = "New", messages = null)
        val fresh = WorkspaceState(link = Link.Online("OpenBot"), loaded = true, bots = listOf(bot))
        assertEquals("Hello", home.revalidated(fresh).bots.single().messages!!.single().text)
        assertEquals("New", home.revalidated(fresh).bots.single().name)
        assertTrue(home.revalidated(fresh.copy(bots = listOf(bot.copy(messages = emptyList())))).bots.single().messages!!.isEmpty())
    }

    @Test fun reconnectBackoffIsBoundedAndJittered() {
        val delays = List(100) { reconnectDelay(1000) }
        assertTrue(delays.all { it in 800L..1200L })
        assertTrue(delays.distinct().size > 1)
        assertTrue(reconnectDelay(30000) <= 30000L)
    }

    @Test fun restoredOutboxReplaysOnlyMatchingThreadsAndSkipsRefusals() {
        val item = Outgoing("a", null, "AGENT:a", "message", null, "one", 1)
        val queue = Outbox.decode(Outbox(listOf(item, item, item.copy(sendId="refused", failed=true),
            item.copy(sendId="wrong", threadId="AGENT:b"))).encode())
        assertEquals(listOf(item), queue.items.filter { it.deliverable(cached.cachedHome()) })
        assertFalse(item.deliverable(WorkspaceState()))
    }
}
