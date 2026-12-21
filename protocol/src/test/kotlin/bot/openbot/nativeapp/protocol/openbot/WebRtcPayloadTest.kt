package bot.openbot.nativeapp.protocol.openbot

import java.nio.ByteBuffer
import java.util.zip.Deflater
import kotlin.test.*

class WebRtcPayloadTest {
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
