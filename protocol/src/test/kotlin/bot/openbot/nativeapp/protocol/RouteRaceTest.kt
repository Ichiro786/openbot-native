package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Test
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RouteRaceTest {
    @Test fun aStalledFirstRouteDoesNotDelayTheWinner() = runBlocking {
        val stalled = MockWebServer()
        val ready = MockWebServer()
        try {
            stalled.enqueue(MockResponse().setHeadersDelay(5, TimeUnit.SECONDS).setBody("{}"))
            ready.enqueue(MockResponse().setBody("{}"))
            val slow = stalled.url("").toString().trimEnd('/')
            val fast = ready.url("").toString().trimEnd('/')
            val place = Place("id", "env", "Test", "server", "companion",
                via = listOf(Route.Local(slow, "lan", 0), Route.Local(fast, "lan", 1)), addedAt = 0)
            val result = withTimeout(4_000) { Connector(place, "test", null).connect() }
            try {
                assertEquals(fast, result.route)
                ready.enqueue(MockResponse().setBody("""{"owned":true}"""))
                assertTrue(result.client.desktopLease("agent", "test-lease-000000", "check"))
                ready.takeRequest()
                val heartbeat = ready.takeRequest()
                assertEquals("/api/bots/agent/computer/control", heartbeat.path)
                assertTrue(heartbeat.body.readUtf8().contains("test-lease-000000"))
            } finally { result.client.transport.close() }
        } finally {
            stalled.shutdown()
            ready.shutdown()
        }
    }
}
