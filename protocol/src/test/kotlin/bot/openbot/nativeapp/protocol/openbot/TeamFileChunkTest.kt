package bot.openbot.nativeapp.protocol.openbot

import org.junit.Assert.*
import org.junit.Test

class TeamFileChunkTest {
    private val chunk = TeamFileChunk("é", 0x01020304050607, byteArrayOf(-1, 0))
    private val wire = byteArrayOf(2, 2, -61, -87, 0, 1, 2, 3, 4, 5, 6, 7, -1, 0)
    private val max = 9_007_199_254_740_991L

    @Test fun wireAndBoundaries() {
        assertArrayEquals(wire, TeamFraming.encodeChunk(chunk, wire.size))
        for (value in listOf(chunk, TeamFileChunk("a", 0, byteArrayOf(1)),
            TeamFileChunk("a".repeat(255), max, ByteArray(65536 - 265)))) {
            val decoded = TeamFraming.decodeChunk(TeamFraming.encodeChunk(value))
            assertEquals(value.transferId, decoded.transferId)
            assertEquals(value.offset, decoded.offset)
            assertArrayEquals(value.bytes, decoded.bytes)
        }
    }

    @Test fun rejectEncode() {
        fun reject(value: TeamFileChunk, limit: Int = Int.MAX_VALUE) {
            assertThrows(ProtocolError::class.java) { TeamFraming.encodeChunk(value, limit) }
        }
        reject(chunk, wire.size - 1)
        reject(chunk, Int.MIN_VALUE)
        reject(chunk.copy(bytes = ByteArray(65536 - 12 + 1)))
        reject(chunk.copy(bytes = byteArrayOf()))
        for (id in listOf("", "\ud800", "é".repeat(128))) reject(chunk.copy(transferId = id))
        for (offset in listOf(-1L, max + 1)) reject(chunk.copy(offset = offset))
    }

    @Test fun rejectDecode() {
        fun reject(bytes: ByteArray) {
            assertThrows(ProtocolError::class.java) { TeamFraming.decodeChunk(bytes) }
        }
        reject(wire.copyOf(65537))
        reject(wire.copyOf(11))
        reject(wire.copyOf(12))
        reject(wire.clone().apply { this[0] = 1 })
        reject(wire.clone().apply { this[1] = 0 })
        reject(wire.clone().apply { this[1] = -1 })
        reject(wire.clone().apply { this[3] = 0 })
        reject(wire.clone().apply { this[5] = 32 })
        reject(wire.clone().apply { this[4] = -128 })
    }
}
