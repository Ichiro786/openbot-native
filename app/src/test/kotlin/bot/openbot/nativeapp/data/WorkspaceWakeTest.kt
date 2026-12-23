package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.protocol.InstaBoxClient
import bot.openbot.nativeapp.protocol.InstaBoxLink
import bot.openbot.nativeapp.protocol.Outbox
import bot.openbot.nativeapp.protocol.Outgoing
import bot.openbot.nativeapp.protocol.Place
import bot.openbot.nativeapp.protocol.Snapshot
import bot.openbot.nativeapp.protocol.WireJson
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.jsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * A Cloud home behind its edge: asleep, reads are answered "asleep" and wake nothing;
 * a credentialed POST starts the machine and is held until it answers. Awake, it serves the snapshot, an event stream that
 * says hello, and messages it keeps once per sendId.
 */
private class FakeCloud {
    val awake = AtomicBoolean(false)
    val wakes = AtomicInteger(0)
    val requests = AtomicInteger(0)
    val helloSent = AtomicBoolean(false)
    val pushDeleted = AtomicBoolean(false)
    val releaseSend = CountDownLatch(1)
    /** Event frames sent right after hello, in this order. */
    val frames = Collections.synchronizedList(mutableListOf<String>())
    val taken = Collections.synchronizedMap(linkedMapOf<String, String>())
    val posts = Collections.synchronizedList(mutableListOf<String>())
    val loseFirstAnswer = Collections.synchronizedSet(mutableSetOf<String>())
    /** The provider paused the machine itself: its own page answers everything, a POST too, and nothing here wakes it. */
    val providerPaused = AtomicBoolean(false)
    private val closing = CountDownLatch(1)
    private val pool = Executors.newCachedThreadPool()
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val origin get() = "http://127.0.0.1:${server.localPort}"

    init {
        pool.execute {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                pool.execute { socket.use { runCatching { serve(it) } } }
            }
        }
    }

    private class Request(val method: String, val path: String, val headers: Map<String, String>, val body: String)

    private fun read(input: InputStream): Request? {
        fun line(): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0) return if (out.size() == 0) null else out.toString(Charsets.UTF_8.name())
                if (b == '\n'.code) return out.toString(Charsets.UTF_8.name()).removeSuffix("\r")
                out.write(b)
            }
        }
        val start = line() ?: return null
        val (method, target) = start.split(" ").let { it[0] to it[1] }
        val headers = generateSequence { line()?.takeIf { it.isNotEmpty() } }
            .associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val length = headers["content-length"]?.toIntOrNull() ?: 0
        val body = ByteArray(length).also { var at = 0; while (at < length) { val n = input.read(it, at, length - at); if (n < 0) break; at += n } }
        return Request(method, target.substringBefore('?'), headers, String(body))
    }

    private fun OutputStream.answer(status: Int, body: String, vararg headers: Pair<String, String>) {
        val bytes = body.toByteArray()
        val head = buildString {
            append("HTTP/1.1 $status X\r\n")
            headers.forEach { (k, v) -> append("$k: $v\r\n") }
            append("Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n")
        }
        write(head.toByteArray())
        write(bytes)
        flush()
    }

    private fun serve(socket: Socket) {
        val x = read(socket.getInputStream()) ?: return
        val out = socket.getOutputStream()
        requests.incrementAndGet()
        val json = "Content-Type" to "application/json"
        when {
            providerPaused.get() -> out.answer(503, "Sandbox offline: it is paused, and only a sandbox that paused itself for being idle wakes on a visit.", "Content-Type" to "text/plain")
            x.headers["authorization"] != "Bearer test-token" -> out.answer(401, "{\"error\":\"unauthorized\"}", json)
            !awake.get() && x.method == "POST" && x.headers["x-OpenBot-background"] != "1" -> {
                wakes.incrementAndGet()
                Thread.sleep(1_200)
                awake.set(true)
                out.answer(200, "{\"ok\":true}", json)
            }
            !awake.get() -> out.answer(503, "This OpenBot is asleep. It wakes when someone uses it.", "X-OpenBot-Cloud-Power" to "asleep", "Retry-After" to "5", "Content-Type" to "text/plain")
            x.path == "/api/bots" -> out.answer(200, "{\"bots\":[{\"id\":\"b\",\"name\":\"Nova\",\"threadId\":\"t\",\"messages\":[]}],\"groups\":[],\"sections\":[],\"cursor\":\"1\",\"computerControl\":{\"b\":{\"held\":true}}}", json)
            x.path == "/api/mobile/push" && x.method == "DELETE" -> {
                pushDeleted.set(true)
                out.answer(200, "{}", json)
            }
            x.path == "/api/mobile/routes" -> out.answer(200, "{\"https\":[],\"companion\":[]}", json)
            x.path == "/api/events" -> {
                out.write("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nConnection: close\r\n\r\n".toByteArray())
                helloSent.set(true)
                out.write("data: {\"kind\":\"hello\",\"cursor\":\"1\",\"resumed\":true}\n\n".toByteArray())
                frames.toList().forEach { out.write("data: $it\n\n".toByteArray()) }
                out.flush()
                closing.await()
            }
            x.path == "/api/bots/b/messages" && x.method == "POST" -> {
                val body = WireJson.parseToJsonElement(x.body).jsonObject
                val sendId = body["sendId"].toString().trim('"')
                posts += sendId
                if (sendId == "held") releaseSend.await()
                if (sendId == "refused") return out.answer(400, "{}", json)
                taken.putIfAbsent(sendId, body["text"].toString().trim('"'))
                if (loseFirstAnswer.remove(sendId)) out.answer(500, "lost", "Content-Type" to "text/plain")
                else out.answer(200, "{\"ok\":true}", json)
            }
            else -> out.answer(200, "{}", json)
        }
    }

    fun close() {
        closing.countDown()
        server.close()
        pool.shutdownNow()
    }
}

/**
 * InstaBox's API for one machine that runs [cloud]: suspended until a resume or start, which brings the workspace back
 * after [bootMs]; [refuse] answers every call with that error code instead.
 */
private class FakeInstaBox(private val cloud: FakeCloud, private val bootMs: Long = 800) {
    val calls = Collections.synchronizedList(mutableListOf<String>())
    val keys = Collections.synchronizedSet(mutableSetOf<String>())
    val idempotency = Collections.synchronizedList(mutableListOf<String>())
    @Volatile var refuse: Pair<Int, String>? = null
    @Volatile private var word = "suspended"
    @Volatile private var readyAt = Long.MAX_VALUE
    private val pool = Executors.newCachedThreadPool()
    private val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val origin get() = "http://127.0.0.1:${server.localPort}"

    init {
        pool.execute {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                pool.execute { socket.use { runCatching { serve(it) } } }
            }
        }
    }

    private fun serve(socket: Socket) {
        val input = socket.getInputStream()
        val head = generateSequence {
            val out = ByteArrayOutputStream()
            while (true) { val b = input.read(); if (b < 0 || b == '\n'.code) break; out.write(b) }
            out.toString(Charsets.UTF_8.name()).removeSuffix("\r").takeIf { it.isNotEmpty() }
        }.toList()
        val (method, path) = head.first().split(" ").let { it[0] to it[1] }
        val headers = head.drop(1).associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        headers["content-length"]?.toIntOrNull()?.let { input.readNBytes(it) }
        calls += "$method $path"
        headers["authorization"]?.let { keys += it }
        headers["idempotency-key"]?.let { idempotency += it }
        if (word == "resuming" && System.currentTimeMillis() >= readyAt) {
            word = "running"
            cloud.providerPaused.set(false)
            cloud.awake.set(true)
        }
        val failed = refuse
        val (status, body) = when {
            failed != null -> failed.first to "{\"error\":{\"code\":\"${failed.second}\",\"message\":\"no\",\"retryable\":false}}"
            method == "POST" && (path.endsWith("/resume") || path.endsWith("/start")) -> {
                if (word == "suspended") { word = "resuming"; readyAt = System.currentTimeMillis() + bootMs }
                202 to "{\"operation\":{\"id\":\"op_1\"}}"
            }
            method == "GET" && path == "/v1/machines/$MACHINE" -> 200 to "{\"id\":\"$MACHINE\",\"name\":\"OpenBot\",\"state\":\"$word\",\"runtime\":{\"ready\":${word == "running"}}}"
            else -> 404 to "{\"error\":{\"code\":\"not_found\"}}"
        }
        val bytes = body.toByteArray()
        socket.getOutputStream().apply {
            write("HTTP/1.1 $status X\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
            write(bytes)
            flush()
        }
    }

    fun close() {
        server.close()
        pool.shutdownNow()
    }

    companion object {
        const val MACHINE = "m_abcdef123456"
        const val KEY = "ibk_test0123456789abcdef"
    }
}

private class MemoryStore(var kept: Snapshot? = null, @Volatile var waiting: List<Outgoing> = emptyList()) : PlaceStore {
    override suspend fun snapshot() = kept
    override suspend fun saveSnapshot(snapshot: Snapshot) { kept = snapshot }
    override suspend fun outbox() = Outbox(waiting)
    override suspend fun saveOutbox(outbox: Outbox) { waiting = outbox.items }
    override suspend fun clear() { kept = null; waiting = emptyList() }
    var log: String? = null
    override suspend fun connectionLog() = log
    override suspend fun saveConnectionLog(text: String) { log = text }
}

class WorkspaceWakeTest {
    private val cloud = FakeCloud()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val instabox = FakeInstaBox(cloud)

    @After fun close() {
        scope.cancel()
        cloud.close()
        instabox.close()
    }

    private fun place() = SavedPlace(
        Place(id = "p", environmentId = "e", label = "Cloud", kind = "vps", transport = "https", origin = cloud.origin, addedAt = 0),
        "test-token",
    )

    private fun workspace(store: PlaceStore, foreground: Boolean, wakeOnOpen: AtomicBoolean = AtomicBoolean(true), account: CloudAccount? = null, saved: SavedPlace = place()) =
        Workspace(scope, saved, store, wakeOnOpen = { wakeOnOpen.get() }, foreground = { foreground }, account = account, instabox = InstaBoxClient(instabox.origin)) {}

    private fun linked() = place().copy(instabox = InstaBoxLink(FakeInstaBox.KEY, FakeInstaBox.MACHINE, "OpenBot"))

    /** The account service's wake: it resumes the machine the provider paused, as the control plane does. */
    private class FakeAccount(private val cloud: FakeCloud, private val asleep: Boolean = false) : CloudAccount {
        val asked = Collections.synchronizedList(mutableListOf<Boolean>())
        override fun owns() = true
        override fun sleeping() = asleep
        override suspend fun wake(paused: Boolean): Boolean {
            asked += paused
            cloud.providerPaused.set(false)
            cloud.awake.set(true)
            return true
        }
    }

    /** Fails if the workspace ever says it is live before the event stream has answered. */
    private fun watchOnline(ws: Workspace) = scope.launch(Dispatchers.Unconfined) {
        ws.state.collect { if (it.link is Link.Online) assertTrue("live only after hello", cloud.helloSent.get()) }
    }

    private suspend fun Workspace.until(what: String, test: (WorkspaceState) -> Boolean) =
        try { withTimeout(15_000) { state.first(test) } } catch (e: Exception) { throw AssertionError("never $what; last ${state.value.link}", e) }

    @Test fun unregistersInactivePlaceWithoutOpeningWorkspace() = runBlocking<Unit> {
        cloud.awake.set(true)
        Push.unregister(place(), null)
        assertTrue(cloud.pushDeleted.get())
        assertEquals(1, cloud.requests.get())
        assertFalse(cloud.helloSent.get())
    }

    @Test fun persistsBehindHungSendAndRestoresARefusal() = runBlocking<Unit> {
        val store = MemoryStore()
        cloud.awake.set(true)
        val ws = workspace(store, foreground = true)
        ws.start()
        assertTrue(ws.until("online") { it.link is Link.Online }.control["b"]?.held == true)
        ws.send("b", null, "t", "first", sendId = "held")
        withTimeout(5_000) { while ("held" !in cloud.posts) delay(20) }
        ws.send("b", null, "t", "second", sendId = "refused", followUp = "queue")
        withTimeout(5_000) { while (store.waiting.size != 2) delay(20) }
        assertEquals(listOf("held", "refused"), store.waiting.map { it.sendId })
        cloud.releaseSend.countDown()
        ws.until("refused") { "refused" in it.failedSends }
        ws.stop()
        val restored = workspace(store, foreground = true)
        restored.start()
        val state = restored.until("reconnected") { it.link is Link.Online }
        assertTrue("refused" in state.failedSends)
        assertEquals("queue", store.waiting.single().followUp)
        assertEquals(listOf("held", "refused"), cloud.posts.toList())
        restored.stop()
    }

    @Test fun aSleepingCloudSleepsUntilAMessageWakesItAndTheMessageGoesOnce() = runBlocking<Unit> {
        val store = MemoryStore()
        val ws = workspace(store, foreground = false)
        watchOnline(ws)
        ws.start()
        ws.until("asleep") { it.link == Link.Asleep }
        assertEquals("one read found it asleep", 1, cloud.requests.get())
        val seen = cloud.requests.get()
        delay(1_500)
        assertEquals("nothing polls a sleeping Cloud", seen, cloud.requests.get())
        assertEquals(0, cloud.wakes.get())

        ws.send("b", null, "t", "hello", sendId = "s1")
        assertTrue("the message shows at once", ws.state.value.bots.isEmpty() || ws.state.value.bots.first().messages.orEmpty().any { it.sendId == "s1" })
        ws.until("woken") { it.link is Link.Waking }
        ws.until("online") { it.link is Link.Online }
        withTimeout(15_000) { while ("s1" !in cloud.taken || store.waiting.isNotEmpty()) delay(100) }
        delay(300)
        assertEquals(1, cloud.wakes.get())
        assertEquals(listOf("s1"), cloud.posts.toList())
        assertTrue("the queue is written down empty", store.waiting.isEmpty())
        ws.stop()
    }

    @Test fun keptChatsShowBeforeTheCloudWakesAndAQueuedMessageGoesOnceAcrossALostAnswer() = runBlocking<Unit> {
        val kept = Snapshot.from(WireJson.parseToJsonElement("{\"bots\":[{\"id\":\"b\",\"name\":\"Nova\",\"threadId\":\"t\",\"messages\":[{\"id\":\"m1\",\"role\":\"assistant\",\"text\":\"hi\",\"at\":1}]}],\"groups\":[],\"sections\":[]}").jsonObject)
        val store = MemoryStore(kept, listOf(Outgoing("b", null, "t", "from last time", null, "s2", 2)))
        cloud.loseFirstAnswer += "s2"
        val ws = workspace(store, foreground = false)
        watchOnline(ws)
        ws.start()
        val shown = ws.until("restored") { it.loaded }
        assertFalse(shown.link is Link.Online)
        assertEquals(listOf("m1", "${Workspace.LOCAL}s2"), shown.bots.single().messages!!.map { it.id })
        ws.until("online") { it.link is Link.Online }
        assertEquals("a queued message wakes the Cloud", 1, cloud.wakes.get())
        withTimeout(15_000) { while (store.waiting.isNotEmpty()) delay(100) }
        assertEquals("tried again after the lost answer", listOf("s2", "s2"), cloud.posts.toList())
        assertEquals(mapOf("s2" to "from last time"), cloud.taken.toMap())
        ws.stop()
    }

    /** `bot` and `group` frames parse off the main thread and still land in the order they came, unchanged messages kept. */
    @Test fun liveBotFramesApplyInOrderAndKeepUnchangedMessages() = runBlocking<Unit> {
        cloud.awake.set(true)
        val message = "{\"id\":\"m1\",\"role\":\"assistant\",\"text\":\"hi\",\"at\":1}"
        cloud.frames += "{\"kind\":\"bot\",\"bot\":{\"id\":\"b\",\"name\":\"First\",\"threadId\":\"t\",\"messages\":[$message]}}"
        for (i in 1..20) cloud.frames += "{\"kind\":\"bot\",\"bot\":{\"id\":\"b\",\"name\":\"Name $i\",\"threadId\":\"t\",\"messages\":[$message]}}"
        cloud.frames += "{\"kind\":\"bot\",\"bot\":{\"id\":\"c\",\"name\":\"Second bot\",\"threadId\":\"u\"}}"
        val ws = workspace(MemoryStore(), foreground = true)
        ws.start()
        val first = ws.until("a frame of the bot") { s -> s.bots.any { it.id == "b" && it.messages?.size == 1 } }.bots.first { it.id == "b" }.messages!!
        val last = ws.until("every frame") { s -> s.bots.any { it.id == "c" } }
        assertEquals("the last of the bot's frames wins", "Name 20", last.bots.first { it.id == "b" }.name)
        assertTrue("an unchanged transcript keeps its list", last.bots.first { it.id == "b" }.messages === first)
        ws.stop()
    }

    @Test fun openingTheAppWakesOnlyWhenThePersonAllowsIt() = runBlocking<Unit> {
        val allowed = AtomicBoolean(false)
        val ws = workspace(MemoryStore(), foreground = true, wakeOnOpen = allowed)
        ws.start()
        ws.until("asleep") { it.link == Link.Asleep }
        ws.nudge(networkChanged = false)
        delay(1_000)
        assertEquals(0, cloud.wakes.get())
        allowed.set(true)
        ws.nudge(networkChanged = false)
        ws.until("online") { it.link is Link.Online }
        assertEquals(1, cloud.wakes.get())
        ws.stop()
    }

    @Test fun aMachineTheProviderPausedWakesThroughTheAccount() = runBlocking<Unit> {
        cloud.providerPaused.set(true)
        val account = FakeAccount(cloud)
        val ws = workspace(MemoryStore(), foreground = true, account = account)
        watchOnline(ws)
        ws.start()
        ws.until("online") { it.link is Link.Online }
        assertEquals("the account was told the provider's page answered", listOf(true), account.asked.toList())
        assertEquals("the edge never woke it", 0, cloud.wakes.get())
        ws.stop()
    }

    @Test fun aCloudTheAccountSaysSleepsShowsAsleepWhenNoRouteAnswers() = runBlocking<Unit> {
        val dead = java.net.ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { "http://127.0.0.1:${it.localPort}" }
        val saved = SavedPlace(Place(id = "p", environmentId = "e", label = "Cloud", kind = "cloud", transport = "https", origin = dead, addedAt = 0), "test-token")
        val ws = workspace(MemoryStore(), foreground = false, account = FakeAccount(cloud, asleep = true), saved = saved)
        ws.start()
        ws.until("asleep") { it.link == Link.Asleep }
        ws.stop()
    }

    @Test fun aMachineInstaBoxSuspendedIsResumedWithTheOwnersKeyAndConnects() = runBlocking<Unit> {
        cloud.providerPaused.set(true)
        val ws = workspace(MemoryStore(), foreground = true, saved = linked())
        watchOnline(ws)
        ws.start()
        ws.until("waking") { it.link is Link.Waking }
        ws.until("online") { it.link is Link.Online }
        assertEquals("one resume", 1, instabox.calls.count { it.startsWith("POST") })
        assertTrue(instabox.calls.first { it.startsWith("POST") }.endsWith("/v1/machines/${FakeInstaBox.MACHINE}/resume"))
        assertEquals(setOf("Bearer ${FakeInstaBox.KEY}"), instabox.keys.toSet())
        assertEquals("the edge never woke it", 0, cloud.wakes.get())
        val log = ws.log.report("t")
        assertTrue(log, log.contains("resume"))
        assertFalse("the log never holds the key", log.contains(FakeInstaBox.KEY) || log.contains("127.0.0.1"))
        ws.stop()
    }

    @Test fun aSuspendedMachineWaitsInTheBackgroundUntilAMessageNeedsIt() = runBlocking<Unit> {
        cloud.providerPaused.set(true)
        val store = MemoryStore()
        val ws = workspace(store, foreground = false, saved = linked())
        ws.start()
        ws.until("asleep") { it.link == Link.Asleep }
        delay(1_000)
        assertEquals("nothing starts it unasked", 0, instabox.calls.count { it.startsWith("POST") })
        ws.send("b", null, "t", "hello", sendId = "s9")
        ws.until("online") { it.link is Link.Online }
        withTimeout(15_000) { while ("s9" !in cloud.taken || store.waiting.isNotEmpty()) delay(100) }
        assertEquals(1, instabox.calls.count { it.startsWith("POST") })
        assertEquals(listOf("s9"), cloud.posts.toList())
        ws.stop()
    }

    @Test fun anExpiredKeyIsSaidOnceAndInstaBoxIsNotAskedAgainUntilItIsReplaced() = runBlocking<Unit> {
        cloud.providerPaused.set(true)
        instabox.refuse = 401 to "expired_key"
        val ws = workspace(MemoryStore(), foreground = true, saved = linked())
        ws.start()
        ws.until("offline") { it.link is Link.Offline }
        val asked = instabox.calls.size
        ws.retry()
        ws.wake()
        delay(1_500)
        assertEquals("a key only its owner can fix is not tried again", asked, instabox.calls.size)
        instabox.refuse = null
        ws.relink(InstaBoxLink(FakeInstaBox.KEY, FakeInstaBox.MACHINE, "OpenBot"))
        ws.until("online") { it.link is Link.Online }
        ws.stop()
    }
}
