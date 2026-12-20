package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** The relay no longer has this channel: the phone was removed, so pairing again is the only way back. */
class RelayGoneException : IOException("relay channel gone")

/** Frames are checked in the link service's clock (its Date header) so a phone whose clock is off still talks. */
object RelayClock {
    @Volatile private var offset = 0L
    fun note(date: String?, now: Long = System.currentTimeMillis()) {
        val at = runCatching { java.time.ZonedDateTime.parse(date, java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli() }.getOrNull() ?: return
        val off = at + 500 - now
        offset = if (abs(off) < 3000) 0 else off
    }
    fun now() = System.currentTimeMillis() + offset
}

class FrameGuard {
    private val seen = LinkedHashMap<String, Long>()
    @Synchronized fun accept(iv: String, ts: Double?): Boolean {
        val time = RelayClock.now()
        if (ts == null || abs(time - ts) > SKEW_MS || seen.containsKey(iv)) return false
        seen[iv] = time
        val it = seen.entries.iterator()
        while (it.hasNext()) { val e = it.next(); if (time - e.value <= 2 * SKEW_MS) break; it.remove() }
        return true
    }
    companion object { const val SKEW_MS = 5 * 60_000L }
}

class RelayFrame(val json: JsonObject?, val bytes: ByteArray? = null, val bytesId: String? = null) {
    val t get() = if (bytes != null) "bytes" else json?.get("t")?.jsonPrimitive?.contentOrNull
    val r get() = bytesId ?: json?.get("r")?.jsonPrimitive?.contentOrNull
    fun str(key: String) = (json?.get(key) as? JsonPrimitive)?.contentOrNull
}

object RelayFrames {
    fun seal(key: ByteArray, channel: String, direction: String, frame: JsonObject): String {
        val stamped = JsonObject(frame + ("ts" to JsonPrimitive(RelayClock.now())))
        return Codec.seal(key, "$channel|$direction", stamped.toString().toByteArray())
    }

    fun open(key: ByteArray, channel: String, direction: String, sealed: String, guard: FrameGuard): RelayFrame? {
        val plain = Codec.unseal(key, "$channel|$direction", sealed)
        val frame = if (plain.isNotEmpty() && plain[0].toInt() == 1 && plain.size >= 21) {
            val ts = java.nio.ByteBuffer.wrap(plain, 13, 8).double
            RelayFrame(buildJsonObject { put("ts", ts) }, plain.copyOfRange(21, plain.size), String(plain, 1, 12))
        } else RelayFrame(WireJson.parseToJsonElement(String(plain)).jsonObject)
        val ts = frame.json?.get("ts")?.jsonPrimitive?.doubleOrNull
        return if (guard.accept(sealed.take(16), ts)) frame else null
    }
}

/** A response body fed by relay frames as they arrive. */
private class FrameStream : InputStream() {
    private val queue = LinkedBlockingQueue<Any>()
    private var current: ByteArray? = null
    private var at = 0
    @Volatile var finished = false; private set
    fun push(bytes: ByteArray) { if (bytes.isNotEmpty()) queue.put(bytes) }
    fun end() { finished = true; queue.put(END) }
    fun fail(error: Throwable) { finished = true; queue.put(error) }
    override fun read(): Int {
        val one = ByteArray(1)
        return if (read(one, 0, 1) < 0) -1 else one[0].toInt() and 0xff
    }
    override fun read(b: ByteArray, off: Int, len: Int): Int {
        while (current == null || at >= current!!.size) {
            when (val next = queue.poll(90, TimeUnit.SECONDS) ?: throw IOException("relay stream stalled")) {
                END -> { queue.put(END); return -1 }
                is Throwable -> { queue.put(next); throw IOException(next.message, next) }
                else -> { current = next as ByteArray; at = 0 }
            }
        }
        val n = minOf(len, current!!.size - at)
        System.arraycopy(current!!, at, b, off, n)
        at += n
        return n
    }
    override fun close() { if (!finished) fail(IOException("closed")) }
    companion object { private val END = Any() }
}

/** One phone's sealed pipe through the link service (src/mobile/transport/relay.ts), as a [Transport]. */
class RelayChannel(
    base: String,
    private val channel: String,
    private val token: String,
    private val key: ByteArray,
    private val bearer: String? = null,
    private val client: OkHttpClient = Http.base,
) : Transport {
    override val kind = "relay"
    override val label = "relay"
    private val root = base.trimEnd('/')
    @Volatile private var route = "$root/v1/channels/$channel"
    private val guard = FrameGuard()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = ConcurrentHashMap<String, Pending>()
    private val postLock = Mutex()
    private val linkLock = Any()
    private var epoch = randomId()
    private var seq = 0
    private var poller: Job? = null
    @Volatile private var gone = false
    @Volatile private var closed = false
    @Volatile private var agentSince: Double? = null
    private val streamClient = client.newBuilder().readTimeout(40, TimeUnit.SECONDS).build()

    private class Pending(val at: Long, val head: CompletableDeferred<RelayFrame>, val stream: FrameStream?, val ctl: CompletableDeferred<RelayFrame>?)

    init {
        require(Regex("^[a-z2-7]{10}$").matches(channel) && key.size == 32) { "invalid relay route" }
    }

    private val wake = kotlinx.coroutines.channels.Channel<Unit>(kotlinx.coroutines.channels.Channel.CONFLATED)

    private fun ensurePolling() = synchronized(linkLock) {
        wake.trySend(Unit)
        if (poller?.isActive == true) return
        epoch = randomId(); seq = 0
        poller = scope.launch { poll() }
    }

    private fun refused(status: Int): IOException {
        if (status == 404 && route.startsWith(root)) { gone = true; return RelayGoneException() }
        return IOException("relay $status")
    }

    /** A node that is not the channel's home answers 409 "moved" with where it lives; only listed nodes are followed. */
    private fun follow(text: String): Boolean {
        val body = runCatching { WireJson.parseToJsonElement(text).jsonObject }.getOrNull() ?: return false
        if (body["code"]?.jsonPrimitive?.contentOrNull != "moved") return false
        val url = body["url"]?.jsonPrimitive?.contentOrNull?.trimEnd('/') ?: return false
        val listed = runCatching { body["nodes"]!!.jsonArray.mapNotNull { it.jsonObject["url"]?.jsonPrimitive?.contentOrNull?.trimEnd('/') } }.getOrDefault(emptyList())
        if (url != root && url !in listed) return false
        route = "$url/v1/channels/$channel"
        return true
    }

    private suspend fun post(frames: List<JsonObject>) = postLock.withLock {
        if (gone) throw RelayGoneException()
        val sealed = frames.map { RelayFrames.seal(key, channel, "to-vps", it) }
        val body = buildJsonObject {
            put("frames", kotlinx.serialization.json.JsonArray(sealed.map(::JsonPrimitive)))
            put("epoch", epoch); put("seq", seq++)
        }.toString()
        for (attempt in 0..1) {
            val request = Request.Builder().url("$route/to-vps").header("Authorization", "Bearer $token")
                .post(body.toRequestBody("application/json".toMediaType())).build()
            val response = client.newCall(request).await()
            val text = response.body.string()
            RelayClock.note(response.header("date"))
            if (response.code == 409 && attempt == 0 && follow(text)) continue
            if (!response.isSuccessful) throw refused(response.code)
            return@withLock
        }
    }

    private suspend fun poll() {
        try {
            while (scope.isActive && !closed) {
                if (pending.isEmpty()) {
                    val woke = kotlinx.coroutines.withTimeoutOrNull(IDLE_MS) { wake.receive() }
                    if (woke == null) synchronized(linkLock) { if (pending.isEmpty()) { poller = null; return } }
                    continue
                }
                val request = Request.Builder().url("$route/to-app?wait=25&stream=1").header("Authorization", "Bearer $token").build()
                val response = streamClient.newCall(request).await()
                if (response.code == 409) {
                    val text = response.body.string()
                    if (follow(text)) continue
                    throw refused(409)
                }
                if (!response.isSuccessful) { response.close(); throw refused(response.code) }
                RelayClock.note(response.header("date"))
                response.body.source().use { source ->
                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        if (line.isBlank()) continue
                        val frames = WireJson.parseToJsonElement(line).jsonObject["frames"]?.jsonArray ?: throw IOException("invalid relay batch")
                        for (sealed in frames) dispatch(sealed.jsonPrimitive.content)
                    }
                }
            }
        } catch (error: Throwable) {
            failAll(error)
        }
    }

    private fun dispatch(sealed: String) {
        val frame = runCatching { RelayFrames.open(key, channel, "to-app", sealed, guard) }.getOrNull() ?: return
        val id = frame.r ?: return
        if (frame.t == "head") {
            val since = frame.json?.get("since")?.jsonPrimitive?.doubleOrNull
            if (since != null) {
                val known = agentSince
                if (known != null && since > known) pending.forEach { (other, one) -> if (other != id && one.at < since - 1000) fail(other, IOException("relay restarted")) }
                agentSince = maxOf(known ?: 0.0, since)
            }
        }
        val one = pending[id] ?: return
        when (frame.t) {
            "head" -> one.head.complete(frame)
            "data" -> one.stream?.push(Codec.unbase64(frame.str("d").orEmpty()))
            "bytes" -> one.stream?.push(frame.bytes!!)
            "end" -> { one.stream?.end(); pending.remove(id); if (!one.head.isCompleted) one.head.completeExceptionally(IOException("relay ended before headers")) }
            "err" -> fail(id, IOException("relay request failed"))
            "ctl" -> { one.ctl?.complete(frame); pending.remove(id) }
        }
    }

    private fun fail(id: String, error: Throwable) {
        val one = pending.remove(id) ?: return
        one.head.completeExceptionally(error)
        one.ctl?.completeExceptionally(error)
        one.stream?.fail(error)
    }

    private fun failAll(error: Throwable) = pending.keys.toList().forEach { fail(it, error) }

    suspend fun control(op: String, data: JsonElement, timeoutMs: Long = 15_000): RelayFrame {
        if (gone) throw RelayGoneException()
        val r = randomId()
        val answer = CompletableDeferred<RelayFrame>()
        pending[r] = Pending(RelayClock.now(), CompletableDeferred(), null, answer)
        ensurePolling()
        return try {
            post(listOf(buildJsonObject { put("t", "ctl"); put("r", r); put("op", op); put("data", data) }))
            withTimeout(timeoutMs) { answer.await() }
        } finally { pending.remove(r) }
    }

    override suspend fun call(method: String, path: String, headers: Map<String, String>, body: ByteArray?, stream: Boolean, timeoutMs: Long): Reply {
        if (gone) throw RelayGoneException()
        if (closed) throw IOException("relay closed")
        require(path.startsWith("/") && !path.startsWith("//")) { "invalid relay path" }
        val r = randomId()
        val head = CompletableDeferred<RelayFrame>()
        val out = FrameStream()
        pending[r] = Pending(RelayClock.now(), head, out, null)
        ensurePolling()
        val all = headers.toMutableMap()
        if (bearer != null) all["Authorization"] = "Bearer $bearer"
        try {
            post(listOf(buildJsonObject {
                put("t", "req"); put("r", r); put("method", method); put("path", path)
                put("headers", JsonObject(all.mapValues { JsonPrimitive(it.value) }))
                put("end", body == null || body.isEmpty())
            }))
            if (body != null && body.isNotEmpty()) {
                var at = 0
                while (at < body.size && pending.containsKey(r)) {
                    val end = minOf(body.size, at + PIECE)
                    post(listOf(buildJsonObject { put("t", "body"); put("r", r); put("d", Codec.base64url(body.copyOfRange(at, end))); put("end", end >= body.size) }))
                    at = end
                }
            }
            val frame = withTimeout(timeoutMs) { head.await() }
            val status = frame.json?.get("status")?.jsonPrimitive?.intOrNull ?: 502
            val answerHeaders = (frame.json?.get("headers") as? JsonObject)?.mapValues { (it.value as? JsonPrimitive)?.contentOrNull.orEmpty() } ?: emptyMap()
            if (method == "HEAD" || status in setOf(204, 205, 304)) { out.end() }
            // A reply left before its end tells the agent, which then drops the request to the workspace.
            return Reply(status, answerHeaders, out, onAbort = {
                if (pending.remove(r) != null) scope.launch { runCatching { post(listOf(buildJsonObject { put("t", "cancel"); put("r", r) })) } }
            })
        } catch (error: Throwable) {
            pending.remove(r)
            scope.launch { runCatching { post(listOf(buildJsonObject { put("t", "cancel"); put("r", r) })) } }
            throw error
        }
    }

    /** The phone forgets its channel (DELETE), as when it is removed from this phone. */
    suspend fun forget() {
        runCatching { client.newCall(Request.Builder().url(route).header("Authorization", "Bearer $token").delete().build()).await().close() }
    }

    override fun close() {
        closed = true
        failAll(IOException("relay closed"))
        scope.cancel()
    }

    companion object {
        const val IDLE_MS = 60_000L
        private const val PIECE = 128 * 1024
        private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz234567"
        fun randomId(): String = Codec.randomBytes(12).joinToString("") { ALPHABET[it.toInt() and 31].toString() }
    }
}
