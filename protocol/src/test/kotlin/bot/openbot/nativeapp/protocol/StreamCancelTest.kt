package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertTrue

/**
 * A stream the caller leaves must let go of its connection at once, even while the workspace is silent: a live view the
 * phone left (back, background, a reconnect) otherwise stays open on the workspace, where it counts against the two views
 * a browser allows, until the next byte arrives or the read times out a minute later.
 */
class StreamCancelTest {
    /** Answers one request with [head] and the start of an event stream, then says nothing until the phone hangs up. */
    private fun silentServer(head: String, closed: CountDownLatch, chunked: Boolean = false): Pair<ServerSocket, String> {
        val server = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
        thread(isDaemon = true) {
            server.accept().use { socket ->
                val input = socket.getInputStream().bufferedReader()
                while (input.readLine().orEmpty().isNotEmpty()) Unit
                socket.getOutputStream().apply {
                    // the workspace (Node) streams its events chunked: OkHttp can't drain such a body, and closing it
                    // alone left the socket open
                    val body = if (chunked) "%x\r\n%s\r\n".format(head.toByteArray().size, head) else head
                    val framing = if (chunked) "Transfer-Encoding: chunked\r\n" else ""
                    write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-store\r\n$framing\r\n$body".toByteArray())
                    flush()
                }
                // read() returns -1 once the phone closes its end
                runCatching { while (socket.getInputStream().read() >= 0) Unit }
                closed.countDown()
            }
        }
        return server to "http://127.0.0.1:${server.localPort}"
    }

    @Test fun leavingASilentLiveViewClosesItsConnection() = leaveLiveView(chunked = false)

    @Test fun leavingAChunkedLiveViewClosesItsConnection() = leaveLiveView(chunked = true)

    private fun leaveLiveView(chunked: Boolean) = runBlocking {
        val closed = CountDownLatch(1)
        val (server, origin) = silentServer("event: waiting\ndata: {}\n\n", closed, chunked)
        server.use {
            val client = WorkspaceClient(DirectTransport(origin, "t", "direct"))
            val first = CompletableDeferred<LiveEvent>()
            val job = launch(Dispatchers.IO) { client.browserLive("b1", 400, 800, null, null).collect { first.complete(it) } }
            withTimeout(5_000) { first.await() }
            val started = System.nanoTime()
            job.cancel()
            withTimeout(5_000) { job.join() }
            val left = withContext(Dispatchers.IO) { closed.await(5, TimeUnit.SECONDS) }
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue(left, "the workspace still holds the view 5 s after the phone left it")
            assertTrue(ms < 3_000, "leaving took $ms ms")
        }
    }

    @Test fun leavingASilentEventStreamClosesItsConnection() = leaveEvents(chunked = false)

    @Test fun leavingAChunkedEventStreamClosesItsConnection() = leaveEvents(chunked = true)

    private fun leaveEvents(chunked: Boolean) = runBlocking {
        val closed = CountDownLatch(1)
        val (server, origin) = silentServer(": hello\n\n", closed, chunked)
        server.use {
            val client = WorkspaceClient(DirectTransport(origin, "t", "direct"))
            val job = launch(Dispatchers.IO) { client.events(null).collect { } }
            Thread.sleep(500)
            val started = System.nanoTime()
            job.cancel()
            withTimeout(5_000) { job.join() }
            val left = withContext(Dispatchers.IO) { closed.await(5, TimeUnit.SECONDS) }
            val ms = (System.nanoTime() - started) / 1_000_000
            assertTrue(left, "the workspace still holds the event stream 5 s after the phone left it")
            assertTrue(ms < 3_000, "leaving took $ms ms")
        }
    }
}
