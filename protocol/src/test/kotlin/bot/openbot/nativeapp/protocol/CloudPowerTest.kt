package bot.openbot.nativeapp.protocol

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import java.io.IOException
import java.net.InetSocketAddress
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CloudPowerTest {
    private fun edge(status: Int, vararg headers: Pair<String, String>, body: String = "") = Power.of(status, mapOf(*headers), body)

    @Test fun readsTheEdgesAnswers() {
        assertEquals(Power.Asleep, edge(503, "x-OpenBot-cloud-power" to "asleep", "retry-after" to "5", body = "This OpenBot is asleep."))
        assertEquals(Power.Waking(5_000), edge(503, "x-OpenBot-cloud-power" to "waking", "retry-after" to "5"))
        assertEquals(Power.Waking(5_000), edge(503, "x-omb-cloud-power" to "waking"))
        assertEquals(Power.Limited(300_000), edge(429, "retry-after" to "300", "content-type" to "text/plain; charset=utf-8", body = "This OpenBot was woken too often this hour. Try again later."))
        assertEquals(Power.Gone, edge(410, "x-OpenBot-cloud-power" to "gone"))
        assertEquals(Power.Waking(5_000, providerPaused = true), edge(502, body = "<html>Sandbox offline</html>"))
        assertNull(edge(503, "content-type" to "application/json", body = "{\"error\":\"busy\"}"))
        assertNull(edge(429, "content-type" to "application/json", body = "{\"error\":\"slow down\"}"))
        assertNull(edge(500, body = "boom"))
    }

    @Test fun powerFrames() {
        assertEquals(Frame.PowerOff(false), Frame.parse(WireJson.parseToJsonElement("{\"kind\":\"power\",\"state\":\"sleeping\"}").jsonObject))
        assertEquals(Frame.PowerOff(true), Frame.parse(WireJson.parseToJsonElement("{\"kind\":\"power\",\"state\":\"sleeping\",\"by\":\"owner\"}").jsonObject))
        assertIs<Frame.Other>(Frame.parse(WireJson.parseToJsonElement("{\"kind\":\"power\",\"state\":\"awake\"}").jsonObject))
    }

    @Test fun snapshotsKeepOnThePhone() {
        val messages = (1..80).joinToString(",") { "{\"id\":\"m$it\",\"role\":\"user\",\"text\":\"hi $it\",\"at\":$it}" }
        val source = "{\"bots\":[{\"id\":\"b\",\"name\":\"Nova\",\"threadId\":\"t\",\"messages\":[$messages]}],\"groups\":[{\"id\":\"g\",\"name\":\"Crew\",\"threadId\":\"gt\",\"memberIds\":[\"b\"]}],\"sections\":[\"Work\"],\"cursor\":\"c\"}"
        val snapshot = Snapshot.from(WireJson.parseToJsonElement(source).jsonObject)
        val back = Snapshot.from(snapshot.toJson(messages = 60))
        assertEquals("Nova", back.bots.single().name)
        assertEquals(60, back.bots.single().messages!!.size)
        assertEquals("m80", back.bots.single().messages!!.last().id)
        assertEquals(listOf("b"), back.rooms.single().memberIds)
        assertNull(back.rooms.single().messages)
        assertEquals(listOf("Work"), back.sections)
    }

    private fun connected() = Connected(WorkspaceClient(DirectTransport("http://unused", null, "https")), Snapshot(emptyList(), emptyList(), emptyList(), null), "test")

    @Test fun oneWakeThenReadsWhileTheMachineStarts() = runBlocking<Unit> {
        var wakes = 0
        var opens = 0
        val stages = mutableListOf<WakeStage>()
        val pauses = mutableListOf<Long>()
        val outcome = CloudWake.untilReady(
            open = {
                opens++
                if (opens < 3) throw HttpError(503, null, Power.Waking(5_000))
                connected()
            },
            wake = { wakes++; throw HttpError(503, null, Power.Waking(5_000)) },
            stage = { stages += it },
            pause = { pauses += it },
        )
        assertIs<WakeOutcome.Ready>(outcome)
        assertEquals(1, wakes, "a wake the edge is still holding is never asked again")
        assertEquals(listOf(WakeStage.Waking, WakeStage.Starting, WakeStage.Starting, WakeStage.Starting), stages)
        assertEquals(CloudWake.RETRY_MS.take(3), pauses)
    }

    @Test fun wakesAgainOnlyWhenTheHomeIsStillAsleep() = runBlocking<Unit> {
        var wakes = 0
        var opens = 0
        val outcome = CloudWake.untilReady(
            open = { opens++; if (opens == 1) throw HttpError(503, null, Power.Asleep) else connected() },
            wake = { wakes++ },
            stage = {},
            pause = {},
        )
        assertIs<WakeOutcome.Ready>(outcome)
        assertEquals(2, wakes)
    }

    @Test fun refusalsEndTheWake() = runBlocking<Unit> {
        assertEquals(WakeOutcome.Limited(300_000), CloudWake.untilReady({ connected() }, { throw HttpError(429, null, Power.Limited(300_000)) }, {}, {}))
        assertEquals(WakeOutcome.Gone, CloudWake.untilReady({ throw HttpError(410, null, Power.Gone) }, {}, {}, {}))
        var tries = 0
        val failed = CloudWake.untilReady({ tries++; throw IOException("down") }, {}, {}, {})
        assertIs<WakeOutcome.Failed>(failed)
        assertEquals(CloudWake.RETRY_MS.size + 1, tries, "bounded: it gives up instead of polling")
        assertIs<WakeOutcome.Failed>(CloudWake.untilReady({ throw HttpError(401, null) }, {}, {}, {}))
    }

    /**
     * A stand-in for the Cloud edge in front of a sleeping home: reads answer "asleep"
     * and wake nothing; a credentialed POST that isn't a background hint starts the machine and is held until it answers.
     */
    /** A home behind OpenBot's edge: reads find it asleep, a credentialed POST wakes it after a hold. */
    private class FakeEdge : AutoCloseable {
        val awake = AtomicBoolean(false)
        val wakes = AtomicInteger(0)
        val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url get() = "http://127.0.0.1:${server.address.port}"

        init {
            server.createContext("/") { exchange ->
                val method = exchange.requestMethod
                val path = exchange.requestURI.path
                val credentialed = exchange.requestHeaders.getFirst("Authorization") == "Bearer test-token"
                val background = exchange.requestHeaders.getFirst("x-OpenBot-background") == "1"
                seen += "$method $path"
                fun answer(status: Int, body: String, vararg headers: Pair<String, String>) {
                    headers.forEach { (k, v) -> exchange.responseHeaders.add(k, v) }
                    val bytes = body.toByteArray()
                    exchange.sendResponseHeaders(status, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                when {
                    !credentialed -> answer(401, "{\"error\":\"unauthorized\"}", "content-type" to "application/json")
                    !awake.get() && method != "GET" && !background -> {
                        wakes.incrementAndGet()
                        Thread.sleep(1_200)
                        awake.set(true)
                        answer(200, "{\"ok\":true}", "content-type" to "application/json")
                    }
                    !awake.get() -> answer(503, "This OpenBot is asleep. It wakes when someone uses it.", "x-OpenBot-cloud-power" to "asleep", "retry-after" to "5", "content-type" to "text/plain")
                    path == "/api/bots" -> answer(200, "{\"bots\":[{\"id\":\"b\",\"name\":\"Nova\",\"threadId\":\"t\"}],\"groups\":[],\"sections\":[],\"cursor\":\"1\"}", "content-type" to "application/json")
                    else -> answer(200, "{\"ok\":true}", "content-type" to "application/json")
                }
            }
            server.start()
        }

        override fun close() = server.stop(0)
    }

    @Test fun wakesASleepingHomeThroughItsEdge() = runBlocking<Unit> {
        FakeEdge().use { edge ->
            val client = WorkspaceClient(DirectTransport(edge.url, "test-token", "https"))
            val asleep = runCatching { client.snapshot() }.exceptionOrNull()
            assertEquals(Power.Asleep, asleep?.power, "a read finds it asleep")
            assertEquals(0, edge.wakes.get(), "and does not wake it")
            val stages = mutableListOf<WakeStage>()
            val outcome = CloudWake.untilReady({ Connected(client, client.snapshot(), "https") }, { client.wake() }, { stages += it }, {})
            val ready = assertIs<WakeOutcome.Ready>(outcome)
            assertEquals("Nova", ready.connected.snapshot.bots.single().name)
            assertEquals(1, edge.wakes.get())
            assertEquals(listOf(WakeStage.Waking, WakeStage.Starting), stages)
            assertTrue("POST /api/cloud/wake" in edge.seen)
            client.transport.close()
        }
    }

    private fun deadAddress(): String = java.net.ServerSocket(0, 0, java.net.InetAddress.getLoopbackAddress()).use { "http://127.0.0.1:${it.localPort}" }

    @Test fun theWakeGoesToTheEdgeWhateverRouteWorkedLast() = runBlocking<Unit> {
        FakeEdge().use { edge ->
            val lan = deadAddress()
            val tunnel = deadAddress()
            val place = Place(
                id = "p", environmentId = "e", label = "Cloud", kind = "cloud", transport = "https", origin = edge.url,
                via = listOf(Route.Local(lan, "lan", 0), Route.Https(tunnel)), addedAt = 0, lastRoute = tunnel,
            )
            val connector = Connector(place, "test-token", null)
            assertEquals(listOf(tunnel, lan), connector.candidates().take(2).map { Pairing.routeKey(it) }, "the routes that answered before are tried first")
            val asleep = runCatching { connector.connect() }.exceptionOrNull()
            assertEquals(Power.Asleep, asleep?.power, "the edge's word wins over the dead routes")
            assertEquals(edge.url, (connector.edge as Route.Https).url)
            val outcome = CloudWake.untilReady({ connector.connect() }, { connector.wake() }, {}, {})
            assertEquals("Nova", assertIs<WakeOutcome.Ready>(outcome).connected.snapshot.bots.single().name)
            assertEquals(1, edge.wakes.get(), "one wake, at the edge")
        }
    }

    @Test fun aWakeIsNeverSentToALanAddressOrTheRelay() {
        val place = Place(
            id = "p", environmentId = "e", label = "Cloud", kind = "cloud", transport = "https", origin = "https://d0.example",
            via = listOf(Route.Local("http://192.168.1.4:8799", "lan", 0), Route.Https("https://tunnel.example")), addedAt = 0,
            lastRoute = "http://192.168.1.4:8799",
        )
        assertEquals(listOf("https://d0.example", "https://tunnel.example"), Connector(place, "t", null).wakeRoutes().map { Pairing.routeKey(it) })
    }

    @Test fun aWakeThatNeverArrivedIsSentAgain() = runBlocking<Unit> {
        var wakes = 0
        var opens = 0
        val outcome = CloudWake.untilReady(
            open = { opens++; if (wakes < 2) throw java.net.SocketTimeoutException("still paused") else connected() },
            wake = { wakes++; if (wakes == 1) throw java.net.ConnectException("refused") },
            stage = {}, pause = {},
        )
        assertIs<WakeOutcome.Ready>(outcome)
        assertEquals(2, wakes)
    }

    @Test fun refusalsCarryTheEdgesWord() {
        val reply = Reply(503, mapOf("X-OpenBot-Cloud-Power" to "asleep", "Content-Type" to "text/plain"), "asleep".byteInputStream())
        val error = reply.refusal()
        assertEquals(503, error.status)
        assertEquals(Power.Asleep, error.power)
        val json = Reply(400, mapOf("content-type" to "application/json"), "{\"error\":\"bad\"}".byteInputStream()).refusal()
        assertEquals("bad", (json.answer as JsonObject).str("error"))
        assertNull(json.power)
    }
}
