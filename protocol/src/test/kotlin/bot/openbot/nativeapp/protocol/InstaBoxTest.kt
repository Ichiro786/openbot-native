package bot.openbot.nativeapp.protocol

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class InstaBoxTest {
    private val key = "ibk_" + "a2".repeat(26)
    private val id = "m_" + "a".repeat(26)

    /** InstaBox's API as its OpenAPI describes it: one machine, paused until resumed. Answers what the test sets. */
    private class FakeApi(private val key: String, private val id: String) : AutoCloseable {
        val seen: MutableList<String> = Collections.synchronizedList(mutableListOf())
        val idempotency: MutableList<String?> = Collections.synchronizedList(mutableListOf())
        @Volatile var state = "suspended"
        @Volatile var ready = false
        @Volatile var resumeAnswer: Pair<Int, String>? = null
        private val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val url get() = "http://127.0.0.1:${server.address.port}"

        init {
            server.createContext("/") { exchange ->
                val path = exchange.requestURI.path
                seen += "${exchange.requestMethod} $path"
                idempotency += exchange.requestHeaders.getFirst("Idempotency-Key")
                fun answer(status: Int, text: String, headers: Map<String, String> = emptyMap()) {
                    val bytes = text.toByteArray()
                    exchange.responseHeaders.add("content-type", "application/json")
                    headers.forEach { (k, v) -> exchange.responseHeaders.add(k, v) }
                    exchange.sendResponseHeaders(status, bytes.size.toLong())
                    exchange.responseBody.use { it.write(bytes) }
                }
                val machine = """{"id":"$id","name":"OpenBot-home","state":"$state","runtime":{"ready":$ready}}"""
                when {
                    exchange.requestHeaders.getFirst("Authorization") != "Bearer $key" -> answer(401, """{"error":{"code":"unauthorized","message":"bad key $key"}}""")
                    path == "/v1/me" -> answer(200, """{"id":"u_1","orgId":"o_1"}""")
                    path == "/v1/machines" -> answer(200, """{"machines":[$machine,{"id":"bad id","state":"running"}],"nextCursor":null}""")
                    path == "/v1/machines/$id" -> answer(200, machine)
                    path == "/v1/machines/$id/ports" -> answer(200, """{"enabled":true,"ports":[{"port":8080,"url":"https://p8080-abc.instabox.example"},{"port":22,"url":"tcp://x"}]}""")
                    path == "/v1/machines/$id/resume" -> resumeAnswer?.let { (s, t) -> answer(s, t, mapOf("Retry-After" to "7")) }
                        ?: run { state = "resuming"; answer(202, """{"id":"op_1","machineId":"$id","type":"resume","state":"queued"}""") }
                    path == "/v1/machines/$id/start" -> { state = "starting"; answer(202, """{"id":"op_2","machineId":"$id","type":"start","state":"queued"}""") }
                    else -> answer(404, """{"error":{"code":"not_found"}}""")
                }
            }
            server.start()
        }

        override fun close() = server.stop(0)
    }

    @Test fun readsTheWorkspaceAndItsMachines() = runBlocking {
        FakeApi(key, id).use { api ->
            val client = InstaBoxClient(api.url)
            client.check(key)
            val machines = client.machines(key)
            assertEquals(listOf(id), machines.map { it.id })
            assertEquals(MachineState.Asleep, machines.single().state)
            assertTrue(machines.single().paused)
            assertEquals(listOf("https://p8080-abc.instabox.example"), client.addresses(key, id))
        }
    }

    @Test fun aPausedMachineIsResumedAndAStoppedOneStarted() = runBlocking {
        FakeApi(key, id).use { api ->
            val client = InstaBoxClient(api.url)
            assertEquals("resume", client.start(key, client.machine(key, id), "OpenBot-1"))
            api.state = "stopped"
            assertEquals("start", client.start(key, client.machine(key, id), "OpenBot-2"))
            assertEquals(listOf("POST /v1/machines/$id/resume", "POST /v1/machines/$id/start"), api.seen.filter { it.startsWith("POST") })
            assertEquals(listOf("OpenBot-1", "OpenBot-2"), api.idempotency.filterNotNull())
        }
    }

    @Test fun aResumeTurnedDownForItsStateIsSentAgainAsAStart() = runBlocking {
        FakeApi(key, id).use { api ->
            api.resumeAnswer = 400 to """{"error":{"code":"invalid_state"}}"""
            val client = InstaBoxClient(api.url)
            assertEquals("start", client.start(key, client.machine(key, id), "OpenBot-3"))
            assertEquals(listOf("OpenBot-3", "OpenBot-3-start"), api.idempotency.filterNotNull())
        }
    }

    @Test fun aResumeInstaBoxDoesNotKnowIsSentAgainAsAStart() = runBlocking {
        FakeApi(key, id).use { api ->
            api.resumeAnswer = 404 to """{"error":{"code":"not_found"}}"""
            val client = InstaBoxClient(api.url)
            assertEquals("start", client.start(key, client.machine(key, id), "OpenBot-5"))
            assertEquals(listOf("OpenBot-5", "OpenBot-5-start"), api.idempotency.filterNotNull())
        }
    }

    @Test fun refusalsAreTheOwnersOrWorthRetrying() = runBlocking {
        FakeApi(key, id).use { api ->
            val client = InstaBoxClient(api.url)
            val wrong = assertFailsWith<InstaBoxError> { client.check("ibk_" + "b".repeat(52)) }
            assertEquals(InstaBoxProblem.KeyRejected, wrong.problem)
            assertFalse(wrong.message.orEmpty().contains("ibk_"), "an error never carries the key")
            api.resumeAnswer = 429 to """{"error":{"code":"machine_cooldown","retryable":true}}"""
            val busy = assertFailsWith<InstaBoxError> { client.start(key, client.machine(key, id), "OpenBot-4") }
            assertEquals(InstaBoxProblem.Busy, busy.problem)
            assertEquals(7_000L, busy.retryAfterMs)
            api.resumeAnswer = 402 to """{"error":{"code":"credit_exhausted"}}"""
            assertEquals(InstaBoxProblem.FreeHoursUsed, assertFailsWith<InstaBoxError> { client.start(key, client.machine(key, id), "OpenBot-5") }.problem)
        }
    }

    @Test fun mapsInstaBoxsWords() {
        fun problem(status: Int, body: String) = InstaBoxClient.failure(status, WireJson.parseToJsonElement(body) as kotlinx.serialization.json.JsonObject, null).problem
        assertEquals(InstaBoxProblem.KeyExpired, problem(401, """{"error":{"code":"expired_key"}}"""))
        assertEquals(InstaBoxProblem.KeyMissingScope, problem(403, """{"error":{"code":"missing_scope"}}"""))
        assertEquals(InstaBoxProblem.AccountPaused, problem(402, """{"error":{"code":"workspace_paused"}}"""))
        assertEquals(InstaBoxProblem.Busy, problem(429, """{"error":{"code":"concurrency_limit","retryable":true}}"""))
        assertEquals(InstaBoxProblem.PlanRequired, problem(429, """{"error":{"code":"concurrency_limit","retryable":false}}"""))
        assertEquals(InstaBoxProblem.Unavailable, problem(503, """{}"""))
        assertEquals("http500", InstaBoxClient.failure(500, null, null).code)
        assertEquals("http400", InstaBoxClient.failure(400, WireJson.parseToJsonElement("""{"error":{"code":"ibk_secret value"}}""") as kotlinx.serialization.json.JsonObject, null).code)
    }

    @Test fun onlyAnInstaBoxKeyIsTaken() {
        assertEquals(key, InstaBoxClient.key("  $key\n"))
        assertNull(InstaBoxClient.key("sk-ant-123"))
        assertNull(InstaBoxClient.key("ibk_abc def"))
        assertEquals("ibk_…a2a2", InstaBoxClient.hint(key))
        val running = InstaBoxClient.machine(WireJson.parseToJsonElement("""{"id":"$id","state":"running","runtime":{"ready":false}}""") as kotlinx.serialization.json.JsonObject)!!
        assertEquals(MachineState.Starting, running.state)
        assertFalse(running.up)
    }

    private class Clock { var now = 0L }

    private fun machine(word: String, ready: Boolean = false) =
        InstaBoxClient.machine(WireJson.parseToJsonElement("""{"id":"$id","name":"home","state":"$word","runtime":{"ready":$ready}}""") as kotlinx.serialization.json.JsonObject)!!

    @Test fun wakesAPausedMachineThenWaitsForOpenBot() = runBlocking {
        val clock = Clock()
        val states = ArrayDeque(listOf(machine("suspended"), machine("resuming"), machine("running"), machine("running", ready = true)))
        val starts = mutableListOf<String>()
        val stages = mutableListOf<WakeStage>()
        val notes = mutableListOf<String>()
        var opens = 0
        val woke = MachineWake.untilReady(
            read = { if (states.size > 1) states.removeFirst() else states.first() },
            start = { m, wake -> starts += wake; if (m.paused) "resume" else "start" },
            open = { if (++opens < 3) throw IOException("tunnel not back") else "open" },
            stage = { stages += it },
            notes = { notes += it },
            clock = { clock.now },
            pause = { clock.now += it },
        )
        assertEquals(Woke.Ready("open"), woke)
        assertEquals(1, starts.size, "one start for one wake")
        assertEquals(listOf(WakeStage.Waking, WakeStage.Starting), stages)
        assertTrue(notes.any { it == "Asked InstaBox to resume it" })
        assertTrue(notes.any { it.startsWith("Machine ready after") })
        assertTrue(notes.any { it.startsWith("OpenBot answered after") })
    }

    @Test fun aStartThatDidNotHoldIsAskedAgainWithTheSameKeyAndThenGivenUp() = runBlocking {
        val clock = Clock()
        val starts = mutableListOf<String>()
        val woke = MachineWake.untilReady(
            read = { machine("stopped") },
            start = { _, wake -> starts += wake; "start" },
            open = { "never" },
            stage = {},
            notes = {},
            clock = { clock.now },
            pause = { clock.now += it },
        )
        assertIs<Woke.Failed>(woke)
        assertEquals(MachineWake.STARTS, starts.size)
        assertEquals(1, starts.toSet().size, "every start of one wake carries its one idempotency key")
    }

    @Test fun theOwnersProblemEndsTheWakeAtOnceAndBusyWaitsItsTurn() = runBlocking {
        val clock = Clock()
        var reads = 0
        val busy = MachineWake.untilReady(
            read = { if (++reads == 1) throw InstaBoxError(429, "rate_limited", InstaBoxProblem.Busy, 9_000) else machine("running", ready = true) },
            start = { _, _ -> error("not asleep") },
            open = { "open" },
            stage = {},
            notes = {},
            clock = { clock.now },
            pause = { clock.now += it },
        )
        assertEquals(Woke.Ready("open"), busy)
        assertTrue(clock.now >= 9_000)
        val expired = MachineWake.untilReady(
            read = { throw InstaBoxError(401, "expired_key", InstaBoxProblem.KeyExpired) },
            start = { _, _ -> error("unreachable") },
            open = { "open" },
            stage = {},
            notes = {},
            clock = { clock.now },
            pause = { clock.now += it },
        )
        assertEquals(InstaBoxProblem.KeyExpired, ((expired as Woke.Failed).reason as InstaBoxError).problem)
    }

    @Test fun aWorkspaceThatNeverAnswersEndsTheWakeInTime() = runBlocking {
        val clock = Clock()
        val woke = MachineWake.untilReady(
            read = { machine("running", ready = true) },
            start = { _, _ -> error("awake") },
            open = { throw IOException("still down") },
            stage = {},
            notes = {},
            clock = { clock.now },
            pause = { clock.now += it },
        )
        assertIs<Woke.Failed>(woke)
        assertTrue(clock.now in MachineWake.SERVICE_MS..MachineWake.SERVICE_MS + 20_000)
    }

    @Test fun theLogNeverKeepsAKeyOrAnAddress() {
        val log = ConnectionLog(capacity = 3, clock = { 1_000L })
        log.add("key ibk_abcdefghijklmnopqrstuvwxyz234567 at https://p8080-abc.instabox.sh/x?t=1")
        log.add("token omc_" + "x".repeat(43))
        log.add("a")
        log.add("b")
        val lines = log.entries.value.map { it.text }
        assertEquals(3, lines.size)
        assertFalse(lines.any { "ibk_" in it || "https://" in it || "omc_" in it })
        assertEquals(lines, ConnectionLog.decode(log.encode()).map { it.text })
    }
}
