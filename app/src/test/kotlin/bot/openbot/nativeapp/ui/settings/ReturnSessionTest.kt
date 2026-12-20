package bot.openbot.nativeapp.ui.settings

import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.protocol.*
import kotlinx.coroutines.*
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ReturnSessionTest {
    private class Endpoint(val status: Int = 200) : Transport {
        val client = WorkspaceClient(this)
        val calls = mutableListOf<String>()
        override val kind = "test"
        override val label = "test"
        override fun close() {}
        override suspend fun call(method: String, path: String, headers: Map<String, String>, body: ByteArray?, stream: Boolean, timeoutMs: Long): Reply {
            calls += method
            val response = if (status == 404) """{"error":"Session ended"}""" else """{"phase":"succeeded"}"""
            return Reply(status, emptyMap(), response.byteInputStream())
        }
    }

    private val session = ReturnSession()
    private val a = Endpoint()
    private val b = Endpoint()
    private val pending = McpSignInState("id", "waiting", "https://example.org/?redirect_uri=http://localhost:8123/cb&state=test",
        null, true, "2000-01-01T00:00:00Z")
    private val response = "http://localhost:8123/cb?state=test&code=example"

    @Before fun start() {
        Dispatchers.setMain(Dispatchers.Unconfined)
        session.bind("one", a.client)
        session.start(a.client, "example", pending)
    }

    @After fun reset() = Dispatchers.resetMain()

    @Test fun reconnectPreservesFlowAndCompletesOnNewClientDespiteClockSkew() = runBlocking {
        session.bind("one", null)
        session.finish(response)
        assertSame(pending, session.flow)
        session.bind("one", b.client)
        session.finish(response)
        session.viewModelScope.coroutineContext.job.children.toList().joinAll()
        assertTrue(a.calls.isEmpty())
        assertEquals(listOf("POST"), b.calls)
        assertEquals("succeeded", session.flow?.phase)
    }

    @Test fun switchingWhileOfflineCancelsOnlyOnceOnOriginalClient() = runBlocking {
        session.bind("one", null)
        session.bind("two", b.client)
        session.bind("two", b.client)
        session.viewModelScope.coroutineContext.job.children.toList().joinAll()
        assertEquals(listOf("DELETE"), a.calls)
        assertTrue(b.calls.isEmpty())
        assertNull(session.flow)
    }

    @Test fun lateFailureCannotEndReconnectedFlow() = runBlocking {
        val stale = Endpoint(404)
        session.bind("one", stale.client)
        session.bind("one", b.client)
        session.poll(stale.client, pending, "id")
        assertSame(pending, session.flow)
        session.poll(b.client, pending, "id")
        assertEquals("succeeded", session.flow?.phase)
    }

    @Test fun missingFlowStopsPollingAndShowsServerReason() = runBlocking {
        val gone = Endpoint(404)
        session.bind("one", gone.client)
        session.poll(gone.client, pending, "id")
        assertEquals("failed", session.flow?.phase)
        assertEquals("Session ended", session.flow?.message)
    }
}
