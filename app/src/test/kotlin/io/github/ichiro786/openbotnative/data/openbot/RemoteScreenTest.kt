package io.github.ichiro786.openbotnative.data.openbot

import bot.openbot.nativeapp.data.openbot.*
import bot.openbot.nativeapp.protocol.openbot.screenBytes
import bot.openbot.nativeapp.protocol.openbot.screenFrame
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test
import java.io.DataInputStream
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class RemoteScreenTest {
    @Test fun theViewerReachesOnlyItsOwnSession() {
        val base = "/v1/remote-screen/sessions/s1"
        assertEquals("$base/viewer?x=1", screenPath("s1", "$base/viewer?x=1"))
        assertNotNull(screenPath("s1", "$base/moonlight/js/app.js"))
        for (path in listOf("$base/stream2", "/v1/agents", "$base/moonlight/../../../agents", "/v1/remote-screen/sessions/s2/viewer", "$base/"))
            assertNull(path, screenPath("s1", path))
        assertEquals("""a="/t/v1/remote-screen/x" b="\/t\/v1\/remote-screen\/y"""", throughProxy("""a="/v1/remote-screen/x" b="\/v1\/remote-screen\/y"""", "/t"))
    }

    @Test fun statesAndKeysAreRead() {
        val state = screenState(Json.parseToJsonElement("""{"source":"openbot-moonlight","type":"viewer-state","state":"connected","transport":"p2p"}"""))!!
        assertEquals("connected", state.state); assertEquals(true, state.direct)
        assertNull(screenState(Json.parseToJsonElement("""{"source":"other","type":"viewer-state","state":"connected"}""")))
        assertEquals("KeyA" to true, screenKey('A')); assertEquals("Digit2" to true, screenKey('@')); assertEquals("Slash" to false, screenKey('/')); assertEquals("Slash" to true, screenKey('?'))
        assertNull(screenKey('é'))
    }

    @Test fun framesNameTheirStream() {
        val frame = screenFrame("abc", byteArrayOf(1, 2))
        assertArrayEquals(byteArrayOf(1, 2), screenBytes(frame, "abc")); assertNull(screenBytes(frame, "abd")); assertNull(screenBytes(byteArrayOf(1), "abc"))
    }

    @Test fun theProxyServesOnlyItsSecretPathAndSpeaksWebSocket() {
        val heard = LinkedBlockingQueue<String>()
        val proxy = ScreenProxy({ LocalAnswer(200, "text/plain", (it.method + it.path + it.body.decodeToString()).encodeToByteArray()) }) { path, socket ->
            object : SocketHandler {
                override suspend fun text(text: String) { heard += text; socket.send("$path $text") }
                override suspend fun binary(bytes: ByteArray) { socket.send(bytes) }
                override suspend fun closed() { heard += "closed" }
            }
        }
        proxy.start()
        val host = proxy.origin.removePrefix("http://"); val port = host.substringAfter(':').toInt()
        fun ask(text: String) = Socket("127.0.0.1", port).use { it.getOutputStream().write(text.encodeToByteArray()); it.getInputStream().readBytes().decodeToString() }
        try {
            assertTrue(ask("POST ${proxy.prefix}/v1/a?b HTTP/1.1\r\nHost: $host\r\nContent-Length: 2\r\n\r\nhi").endsWith("\r\n\r\nPOST/v1/a?bhi"))
            assertTrue(ask("GET /v1/a HTTP/1.1\r\nHost: $host\r\n\r\n").startsWith("HTTP/1.1 404"))
            // A site that points its own name at this phone doesn't get in.
            assertTrue(ask("GET ${proxy.prefix}/v1/a HTTP/1.1\r\nHost: evil.example\r\n\r\n").startsWith("HTTP/1.1 404"))
            Socket("127.0.0.1", port).use { socket ->
                val out = socket.getOutputStream(); val input = DataInputStream(socket.getInputStream())
                out.write("GET ${proxy.prefix}/s HTTP/1.1\r\nHost: $host\r\nUpgrade: websocket\r\nSec-WebSocket-Key: dGhlIHNhbXBsZSBub25jZQ==\r\n\r\n".encodeToByteArray())
                val head = StringBuilder(); while (!head.endsWith("\r\n\r\n")) head.append(input.read().toChar())
                assertTrue(head.contains("Sec-WebSocket-Accept: s3pPLMBiTxaQ9kYGzzhZRbK+xOo="))
                out.write(masked(0x01, "he")); out.write(masked(0x80, "y"))
                assertEquals("/s hey", webSocketRead(input)!!.bytes.decodeToString())
                out.write(masked(0x82, "x".repeat(300)))
                assertEquals(300, webSocketRead(input)!!.bytes.size)
                out.write(masked(0x88, ""))
            }
            assertEquals("hey", heard.poll(5, TimeUnit.SECONDS)); assertEquals("closed", heard.poll(5, TimeUnit.SECONDS))
        } finally { proxy.stop() }
    }

    private fun masked(first: Int, text: String): ByteArray {
        val bytes = text.encodeToByteArray(); val mask = byteArrayOf(1, 2, 3, 4)
        val size = if (bytes.size < 126) byteArrayOf((0x80 or bytes.size).toByte()) else byteArrayOf(0xFE.toByte(), (bytes.size shr 8).toByte(), bytes.size.toByte())
        return byteArrayOf(first.toByte()) + size + mask + ByteArray(bytes.size) { (bytes[it].toInt() xor mask[it % 4].toInt()).toByte() }
    }
}
