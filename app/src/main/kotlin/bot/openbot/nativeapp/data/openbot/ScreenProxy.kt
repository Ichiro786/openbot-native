package bot.openbot.nativeapp.data.openbot

import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

internal class LocalRequest(val method: String, val path: String, val mime: String, val body: ByteArray)
internal class LocalAnswer(val status: Int, val mime: String, val body: ByteArray, val headers: Map<String, String> = emptyMap())

/** One open WebSocket of the page. */
internal interface LocalSocket {
    fun send(text: String)
    fun send(bytes: ByteArray)
    fun close(code: Int = 1000)
}
internal interface SocketHandler {
    suspend fun text(text: String)
    suspend fun binary(bytes: ByteArray)
    suspend fun closed()
}

/**
 * A web server for one page on this phone. It listens on the loopback address only, and it answers only under a random
 * path that no other app can guess. The server's screen viewer is made for a browser on the same computer; this gives it one.
 */
internal class ScreenProxy(
    private val answer: suspend (LocalRequest) -> LocalAnswer,
    private val connect: suspend (String, LocalSocket) -> SocketHandler?,
) {
    private val token = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
    private val server = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sockets = ConcurrentHashMap.newKeySet<Socket>()
    val prefix = "/$token"
    val origin = "http://127.0.0.1:${server.localPort}"

    fun start(): Job = scope.launch {
        while (true) {
            val socket = try { server.accept() } catch (_: Exception) { return@launch }
            sockets += socket
            launch { try { serve(socket) } catch (_: Exception) { /* The page went away. */ } finally { sockets -= socket; runCatching { socket.close() } } }
        }
    }

    fun stop() {
        runCatching { server.close() }
        sockets.forEach { runCatching { it.close() } }
        scope.cancel()
    }

    private suspend fun serve(socket: Socket) {
        socket.soTimeout = 30_000
        socket.tcpNoDelay = true
        val input = BufferedInputStream(socket.getInputStream())
        val output = socket.getOutputStream()
        val first = line(input).split(' ')
        if (first.size < 3) return
        val headers = HashMap<String, String>()
        while (true) {
            val header = line(input)
            if (header.isEmpty()) break
            if (headers.size > 100) return
            headers[header.substringBefore(':').trim().lowercase()] = header.substringAfter(':', "").trim()
        }
        // A page on another site could point at this port. It can't know the path, and it can't pretend to be this host.
        val target = first[1]
        if (!target.startsWith("$prefix/") || headers["host"] != origin.removePrefix("http://")) return write(output, LocalAnswer(404, "text/plain", ByteArray(0)))
        val path = target.removePrefix(prefix)
        if (headers["upgrade"].equals("websocket", true)) return socket(socket, input, output, path, headers["sec-websocket-key"] ?: return)
        val size = headers["content-length"]?.toIntOrNull() ?: 0
        if (size !in 0..4 * 1024 * 1024) return write(output, LocalAnswer(413, "text/plain", ByteArray(0)))
        val body = ByteArray(size).also { DataInputStream(input).readFully(it) }
        val reply = try { answer(LocalRequest(if (first[0] == "HEAD") "GET" else first[0], path, headers["content-type"] ?: "application/octet-stream", body)) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { LocalAnswer(502, "text/plain", "The server didn’t answer".encodeToByteArray()) }
        write(output, reply, first[0] == "HEAD")
    }

    private fun line(input: InputStream): String {
        val bytes = java.io.ByteArrayOutputStream()
        while (true) {
            val next = input.read()
            if (next < 0) throw EOFException()
            if (next == 10) return bytes.toByteArray().decodeToString().trimEnd('\r')
            if (bytes.size() > 16_384) throw EOFException()
            bytes.write(next)
        }
    }

    private fun write(output: OutputStream, reply: LocalAnswer, head: Boolean = false) {
        val lines = listOf("HTTP/1.1 ${reply.status} OK", "Content-Type: ${reply.mime}", "Content-Length: ${reply.body.size}", "Connection: close", "Cache-Control: no-store",
            "X-Content-Type-Options: nosniff", "Referrer-Policy: no-referrer") + reply.headers.map { "${it.key}: ${it.value}" }
        output.write((lines.joinToString("\r\n") + "\r\n\r\n").encodeToByteArray())
        if (!head) output.write(reply.body)
        output.flush()
    }

    private suspend fun socket(socket: Socket, input: InputStream, output: OutputStream, path: String, key: String) {
        val accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").encodeToByteArray()))
        output.write("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: $accept\r\n\r\n".encodeToByteArray())
        output.flush()
        socket.soTimeout = 0
        val local = object : LocalSocket {
            private fun frame(kind: Int, bytes: ByteArray) = synchronized(output) {
                runCatching { output.write(webSocketFrame(kind, bytes)); output.flush() }.onFailure { runCatching { socket.close() } }
                Unit
            }
            override fun send(text: String) = frame(1, text.encodeToByteArray())
            override fun send(bytes: ByteArray) = frame(2, bytes)
            override fun close(code: Int) { frame(8, byteArrayOf((code shr 8).toByte(), code.toByte())); runCatching { socket.close() } }
            fun pong(bytes: ByteArray) = frame(10, bytes)
        }
        val handler = connect(path, local) ?: return local.close(1008)
        try {
            val whole = java.io.ByteArrayOutputStream()
            var kind = 0
            while (true) {
                val part = webSocketRead(input) ?: break
                when (part.kind) {
                    8 -> break
                    9 -> local.pong(part.bytes)
                    10 -> Unit
                    else -> {
                        if (part.kind != 0) { kind = part.kind; whole.reset() }
                        whole.write(part.bytes)
                        if (whole.size() > 4 * 1024 * 1024) break
                        if (part.last) if (kind == 1) handler.text(whole.toByteArray().decodeToString()) else handler.binary(whole.toByteArray())
                    }
                }
            }
        } catch (_: java.io.IOException) { /* Closed. */ } finally { kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { runCatching { handler.closed() } } }
    }
}

internal class SocketPart(val last: Boolean, val kind: Int, val bytes: ByteArray)

/** RFC 6455. A server never masks what it sends. */
internal fun webSocketFrame(kind: Int, bytes: ByteArray): ByteArray {
    val head = when {
        bytes.size < 126 -> byteArrayOf(bytes.size.toByte())
        bytes.size < 65_536 -> byteArrayOf(126, (bytes.size shr 8).toByte(), bytes.size.toByte())
        else -> byteArrayOf(127, 0, 0, 0, 0) + byteArrayOf((bytes.size shr 24).toByte(), (bytes.size shr 16).toByte(), (bytes.size shr 8).toByte(), bytes.size.toByte())
    }
    return byteArrayOf((0x80 or kind).toByte()) + head + bytes
}

internal fun webSocketRead(input: InputStream): SocketPart? {
    val first = input.read()
    if (first < 0) return null
    val data = DataInputStream(input)
    val second = data.readUnsignedByte()
    val size = when (val short = second and 0x7f) { 126 -> data.readUnsignedShort().toLong(); 127 -> data.readLong(); else -> short.toLong() }
    if (size !in 0..4L * 1024 * 1024) return null
    val mask = if (second and 0x80 != 0) ByteArray(4).also(data::readFully) else null
    val bytes = ByteArray(size.toInt()).also(data::readFully)
    if (mask != null) for (i in bytes.indices) bytes[i] = (bytes[i].toInt() xor mask[i % 4].toInt()).toByte()
    return SocketPart(first and 0x80 != 0, first and 0x0f, bytes)
}
