package bot.openbot.nativeapp.protocol.openbot

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.Inflater

// packages/team-client/src/webrtc-framing.ts. One decoder per ordered channel per attempt.
private const val MAGIC = 0x4f425732
private const val HEADER = 17

fun webRtcFragments(bytes: ByteArray, limit: Int, id: Int, binary: Boolean = false): Sequence<ByteArray> = sequence {
    require(bytes.size in 1..TeamFraming.MAX_JSON_FRAME_BYTES && limit > HEADER)
    for (offset in bytes.indices step (limit - HEADER)) {
        val count = minOf(bytes.size - offset, limit - HEADER)
        yield(ByteBuffer.allocate(HEADER + count).putInt(MAGIC).putInt(id).putInt(bytes.size)
            .putInt(offset).put(if (binary) 2 else 1).put(bytes, offset, count).array())
    }
}

class WebRtcPayload {
    class Payload(val bytes: ByteArray, val binary: Boolean)
    private class Assembly(val type: Int, val buffer: ByteBuffer, var updated: Long)
    private val pending = mutableMapOf<Int, Assembly>()

    fun accept(frame: ByteArray, now: Long = System.nanoTime()): Payload? {
        require(frame.size in HEADER..TeamFraming.MAX_BINARY_FRAME_BYTES)
        val input = ByteBuffer.wrap(frame)
        require(input.int == MAGIC)
        val id = input.int
        val size = input.int
        val offset = input.int
        val type = input.get().toInt()
        require(type in 1..3 && size in 0..TeamFraming.MAX_JSON_FRAME_BYTES &&
            offset in 0..size && input.remaining() <= size - offset && (size == 0 || input.hasRemaining()))
        pending.values.removeAll { now - it.updated >= 30_000_000_000L }
        if (offset == 0) {
            pending.remove(id)
            require(pending.size < 16 && pending.values.sumOf { it.buffer.capacity() } + size <= 8 * 1024 * 1024)
            pending[id] = Assembly(type, ByteBuffer.allocate(size), now)
        }
        val part = requireNotNull(pending[id])
        require(part.type == type && part.buffer.capacity() == size && part.buffer.position() == offset)
        part.updated = now
        part.buffer.put(input)
        if (part.buffer.hasRemaining()) return null
        pending.remove(id)
        val bytes = part.buffer.array()
        return Payload(if (type == 3) inflate(bytes) else bytes, type == 2)
    }

    private fun inflate(bytes: ByteArray): ByteArray {
        val zip = Inflater(true)
        try {
            zip.setInput(bytes)
            val result = ByteArrayOutputStream()
            val chunk = ByteArray(8192)
            while (!zip.finished()) {
                val count = zip.inflate(chunk)
                require((count > 0 || zip.finished()) && result.size() + count <= TeamFraming.MAX_JSON_FRAME_BYTES)
                result.write(chunk, 0, count)
            }
            return result.toByteArray()
        } finally {
            zip.end()
        }
    }
}
