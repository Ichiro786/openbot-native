package bot.openbot.nativeapp.data.openbot

import bot.openbot.nativeapp.protocol.openbot.*
import kotlinx.coroutines.*
import okhttp3.*
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.nio.ByteBuffer

/** Runs on the same serial dispatcher as the owning Signal attempt. */
internal class TeamRelay(
    private val scope: CoroutineScope,
    private val id: String,
    private val select: (RelaySession) -> Choice,
    private val receive: (TeamPeer.Channel, ByteArray, Boolean) -> Unit,
    private val lost: () -> Unit,
) : WebSocketListener() {
    /** HOLD keeps a finished relay ready while the direct link is being checked. */
    enum class Choice { USE, HOLD, DROP }

    private val session = RelaySession()
    private lateinit var socket: WebSocket
    private var closed = false
    private var started = false
    private var selected = false
    private var lastReceived = 0L
    private var outstanding = 0
    private var unacknowledged = 0
    private val queue = ArrayDeque<ByteArray>()
    private var queued = 0
    private var timer: Job? = null

    fun start(factory: WebSocket.Factory, url: String, grant: String) {
        val endpoint = Request.Builder().url(url).build().url.resolve(SignalCodec.TEAM_RELAY_PATH)!!
        socket = factory.newWebSocket(Request.Builder().url(endpoint).build(), this)
        check(socket.send(grant))
        timer = scope.launch {
            delay(20_000)
            while (!closed) {
                val idle = (System.nanoTime() - lastReceived) / 1_000_000
                if (!selected || idle >= 40_000) return@launch fail()
                if (idle >= 20_000) write(byteArrayOf(254.toByte()))
                delay(20_000)
            }
        }
    }

    private var held = false

    private fun choose() {
        when (select(session)) {
            Choice.USE -> held = false
            Choice.HOLD -> held = true
            Choice.DROP -> close()
        }
    }

    /** The direct link stalled: use this relay now, or as soon as it is ready. */
    fun promote() { if (held && !closed) choose() }

    fun close() {
        closed = true
        timer?.cancel()
        if (::socket.isInitialized) socket.cancel()
        session.close()
        queue.clear()
    }

    private fun fail() {
        if (closed) return
        close()
        lost()
    }

    private fun post(block: () -> Unit) {
        scope.launch {
            if (!closed) try { block() } catch (_: Exception) { fail() }
        }
    }

    override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = post(::fail)
    override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = post(::fail)
    override fun onMessage(webSocket: WebSocket, text: String) = post {
        check(!started && text == "ready")
        started = true
        check(socket.send(session.publicKey.toByteString()))
    }

    override fun onMessage(webSocket: WebSocket, bytes: ByteString) = post {
        require(started && bytes.size <= SignalCodec.MAX_TEAM_RELAY_FRAME_BYTES)
        lastReceived = System.nanoTime()
        if (!selected) {
            session.bind(id, bytes.toByteArray())
            selected = true
            choose()
            return@post
        }
        val data = session.decrypt(bytes.toByteArray())
        when (val header = data.first().toInt() and 255) {
            254, 253 -> {
                require(data.size == 1)
                if (header == 254) write(byteArrayOf(253.toByte()))
            }
            255 -> {
                require(data.size == 5)
                val ack = ByteBuffer.wrap(data).getInt(1)
                require(ack in 16384..outstanding)
                outstanding -= ack
                drain()
            }
            else -> {
                val channel = TeamPeer.Channel.entries[header and 127]
                receive(channel, data.copyOfRange(1, data.size), header < 128)
                unacknowledged += data.size
                if (unacknowledged >= 16384) {
                    write(ByteBuffer.allocate(5).put(255.toByte()).putInt(unacknowledged).array())
                    unacknowledged = 0
                }
            }
        }
    }

    fun send(channel: TeamPeer.Channel, text: String) {
        val bytes = text.encodeToByteArray()
        val limit = SignalCodec.MAX_TEAM_RELAY_FRAME_BYTES - 17
        val plain = bytes.size <= limit
        val frames = if (plain) sequenceOf(bytes) else webRtcFragments(bytes, limit, kotlin.random.Random.nextInt())
        for (frame in frames) {
            val header = channel.ordinal + if (plain) 128 else 0
            queue.addLast(byteArrayOf(header.toByte()) + frame)
            queued += frame.size + 1
            if (queued > TeamFraming.BUFFERED_HIGH_BYTES) return fail()
        }
        drain()
    }

    fun sendBinary(channel: TeamPeer.Channel, bytes: ByteArray) {
        require(bytes.size <= SignalCodec.MAX_TEAM_RELAY_FRAME_BYTES - 17)
        queue.addLast(byteArrayOf(channel.ordinal.toByte()) + bytes)
        queued += bytes.size + 1
        if (queued > TeamFraming.BUFFERED_HIGH_BYTES) return fail()
        drain()
    }

    private fun drain() {
        while (!closed && queue.isNotEmpty() && outstanding + queue.first().size <= 512 * 1024) {
            val record = queue.removeFirst()
            outstanding += record.size
            queued -= record.size
            write(record)
        }
    }

    private fun write(record: ByteArray) {
        if (!socket.send(session.encrypt(record).toByteString())) fail()
    }
}
