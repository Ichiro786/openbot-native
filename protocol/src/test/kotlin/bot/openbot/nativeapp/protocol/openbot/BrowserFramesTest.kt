package bot.openbot.nativeapp.protocol.openbot

import java.nio.ByteBuffer
import org.junit.Assert.*
import org.junit.Test

class BrowserFramesTest {
    @Test fun onlyTheCurrentStreamCanSupplyACompleteFrame() {
        val wire = ByteBuffer.allocate(22)
            .putInt(0x4f424431).put(3).put("abc".encodeToByteArray())
            .putInt(0x4f425631).putInt(1).putShort(720).putShort(1280).put(byteArrayOf(4, 5)).array()
        val frame = requireNotNull(browserFrame(wire, "abc"))
        assertEquals(720, frame.width)
        assertEquals(1280, frame.height)
        assertArrayEquals(byteArrayOf(4, 5), frame.image)
        assertNull(browserFrame(wire, "old"))
        assertNull(browserFrame(wire.copyOf(15), "abc"))
    }
}
