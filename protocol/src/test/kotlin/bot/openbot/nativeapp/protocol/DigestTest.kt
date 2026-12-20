package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class DigestTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text).jsonObject

    @Test fun digestRowParses() {
        val m = Message.from(json("""{"id":"d1","role":"bot","kind":"digest","text":"","digest":{"turnId":"t1","botId":"b","threadId":"th","at":1,"durationMs":130000,"firstReplyMs":2400,"tools":[{"name":"Bash","count":12,"failed":1},{"name":"Edit","count":2}],"files":{"changed":["a.kt"],"added":["b.kt","c.kt"],"deleted":[]},"memory":[],"reply":"Done.","usage":{"input":1200,"output":340,"costUsd":0.0123},"model":"m-1","hookCoverage":"full"}}"""))!!
        assertTrue(m.hidden)
        val d = m.digest!!
        assertEquals(14, d.toolCalls)
        assertEquals(3, d.files)
        assertEquals("2m 10s · 14 tool calls · 3 files", d.summary())
        assertEquals(0.0123, d.costUsd)
    }

    @Test fun onlyDigestRows() {
        assertNull(Message.from(json("""{"id":"x","role":"bot","kind":"text","text":"hi","digest":{"turnId":"t"}}"""))!!.digest)
        assertEquals("t9", Message.from(json("""{"id":"x","role":"bot","kind":"text","text":"hi","turnId":"t9"}"""))!!.turnId)
    }

    @Test fun durations() {
        assertEquals("450ms", TurnDigest.duration(450))
        assertEquals("42s", TurnDigest.duration(42_000))
        assertEquals("1h 2m", TurnDigest.duration(3_720_000))
    }

    @Test fun compactionVisibilityMatchesUpstream() {
        val silent = Message.from(json("""{"id":"c1","role":"bot","kind":"compaction","at":1,"text":"","compaction":{"by":"harness","firstKeptId":"m1"}}"""))!!
        val blankFresh = Message.from(json("""{"id":"c1b","role":"bot","kind":"compaction","at":1,"text":"","compaction":{"by":"harness","fresh":"","firstKeptId":"m1"}}"""))!!
        val person = Message.from(json("""{"id":"c2","role":"bot","kind":"compaction","at":2,"text":"","compaction":{"by":"person"}}"""))!!
        val away = Message.from(json("""{"id":"c3","role":"bot","kind":"compaction","at":3,"text":"","compaction":{"by":"harness","awayHours":7.5}}"""))!!
        val fresh = Message.from(json("""{"id":"c4","role":"bot","kind":"compaction","at":4,"text":"","compaction":{"by":"harness","fresh":"idle","firstKeptId":"m2"}}"""))!!

        assertTrue(silent.hidden)
        assertTrue(blankFresh.hidden)
        assertNull(blankFresh.compaction?.fresh)
        kotlin.test.assertFalse(person.hidden)
        kotlin.test.assertFalse(away.hidden)
        kotlin.test.assertFalse(fresh.hidden)
        assertTrue(away.compaction!!.timeBasedFreshStart)
        assertEquals("m2", fresh.compaction?.firstKeptId)
    }

    @Test fun messageAroundRequestsAroundQueryAndMatchesExactId() = runTest {
        val server = MockWebServer()
        server.start()
        try {
            val base = server.url("").toString().removeSuffix("/")
            val client = WorkspaceClient(DirectTransport(base, "test-token", "test"))
            server.enqueue(MockResponse().setBody("""{"messages":[{"id":"m1","role":"user","kind":"text","at":1,"text":"older target"}]}"""))
            val found = client.messageAround("t/1", "m1")
            val req = server.takeRequest()
            assertEquals("/api/threads/t%2F1/messages?around=m1&limit=1", req.path)
            assertEquals("older target", found?.text)

            server.enqueue(MockResponse().setBody("""{"messages":[{"id":"m2","role":"user","kind":"text","at":2,"text":"neighbor"}]}"""))
            assertNull(client.messageAround("t/1", "m1"))
        } finally {
            server.shutdown()
        }
    }

    @Test fun roomHasMorePreservedWhenPartialFrameOmitsIt() {
        val initial = Room.from(json("""{"id":"r1","name":"Crew","threadId":"t1","memberIds":[],"hasMore":true,"messages":[]}"""))!!
        assertTrue(initial.hasMore)
        val patched = Room.from(json("""{"id":"r1","name":"Crew Renamed","threadId":"t1","memberIds":[]}"""), initial)!!
        assertTrue(patched.hasMore)
        val exhausted = Room.from(json("""{"id":"r1","name":"Crew Renamed","threadId":"t1","memberIds":[],"hasMore":false}"""), initial)!!
        kotlin.test.assertFalse(exhausted.hasMore)
    }

    private fun assertTrue(v: Boolean) = kotlin.test.assertTrue(v)
}
