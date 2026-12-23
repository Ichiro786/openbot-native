package bot.openbot.nativeapp.protocol.openbot

import java.nio.ByteBuffer

/** [width] and [height] are page pixels; the picture itself can be smaller or larger. */
data class BrowserFrame(val width: Int, val height: Int, val image: ByteArray, val sequence: Long = 1)

// OpenBot v0.92 remote-stream-v1 and browser-view-v1.
fun browserFrame(bytes: ByteArray, stream: String): BrowserFrame? {
    if (bytes.size !in 19..1_048_645) return null
    val wire = ByteBuffer.wrap(bytes)
    if (wire.int != 0x4f424431) return null
    val idLength = wire.get().toInt() and 0xff
    if (idLength !in 1..64 || wire.remaining() <= idLength + 12) return null
    val id = ByteArray(idLength).also { wire.get(it) }.decodeToString()
    if (id != stream || wire.int != 0x4f425631) return null
    val sequence = wire.int.toLong() and 0xffffffffL
    if (sequence == 0L) return null
    val width = wire.short.toInt() and 0xffff
    val height = wire.short.toInt() and 0xffff
    if (width !in 1..4096 || height !in 1..4096) return null
    return BrowserFrame(width, height, ByteArray(wire.remaining()).also { wire.get(it) }, sequence)
}
