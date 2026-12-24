package bot.openbot.nativeapp.protocol.openbot

import java.nio.ByteBuffer
import java.util.zip.Deflater
import kotlin.test.*

class WebRtcPayloadTest {
    @Test fun upstreamV095DeflatedCompatibilityFrame() {
        val frame = checkNotNull(javaClass.getResourceAsStream("/rc22-deflate.bin")).use { it.readBytes() }
        assertEquals(3, frame[16].toInt())
        val decoded = assertNotNull(WebRtcPayload().accept(frame))
        assertFalse(decoded.binary)
        assertTrue(decoded.bytes.size > frame.size)
        assertTrue(decoded.bytes.decodeToString().contains("\"frame-deflate-v1\""))
    }

    @Test fun uploadChunksKeepTheirBinaryTypeThroughRelayFragmentation() {
        val bytes = ByteArray(30 * 1024) { it.toByte() }
        val chunk = TeamFraming.encodeChunk(TeamFileChunk("upload", 31, bytes))
        val frames = webRtcFragments(chunk, 8192, 11, binary = true).toList()
        val decoder = WebRtcPayload()
        frames.dropLast(1).forEach { assertNull(decoder.accept(it)) }
        val payload = assertNotNull(decoder.accept(frames.last()))
        assertTrue(payload.binary)
        val received = TeamFraming.decodeChunk(payload.bytes)
        assertEquals("upload", received.transferId)
        assertEquals(31L, received.offset)
        assertContentEquals(bytes, received.bytes)
    }

    @Test fun boundedOrderedFramesAndRawDeflate() {
        val data = "Hello 🚀".repeat(20000).encodeToByteArray()
        val frames = webRtcFragments(data, 1024, 7).toList()
        val reader = WebRtcPayload()
        assertTrue(frames.all { it.size <= 1024 })
        assertFails { reader.accept(frames[1]) }
        frames.dropLast(1).forEach { assertNull(reader.accept(it)) }
        assertContentEquals(data, reader.accept(frames.last())?.bytes)
        fun compressed(size: Int): ByteArray {
            val zip = Deflater(6, true)
            val bytes = ByteArray(16384)
            zip.setInput(ByteArray(size))
            zip.finish()
            val n = zip.deflate(bytes)
            zip.end()
            return ByteBuffer.allocate(n + 17).putInt(0x4f425732).putInt(5).putInt(n).putInt(0)
                .put(3).put(bytes, 0, n).array()
        }
        assertEquals(10000, reader.accept(compressed(10000))?.bytes?.size)
        assertFails { reader.accept(compressed(TeamFraming.MAX_JSON_FRAME_BYTES + 1)) }
    }
}
