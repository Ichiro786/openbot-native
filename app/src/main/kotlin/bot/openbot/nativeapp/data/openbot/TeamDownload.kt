package bot.openbot.nativeapp.data.openbot

import bot.openbot.nativeapp.protocol.openbot.TeamFileChunk
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.*

// One bounded receiver per authenticated peer. File and RPC channels may finish in either order.
internal class TeamDownload(val request: String, private val limit: Int) {
    var transfer: String? = null
        private set
    private lateinit var bytes: ByteArray
    private lateinit var digest: String
    private var received = 0
    val complete = CompletableDeferred<ByteArray>()

    fun open(frame: JsonObject) {
        require(transfer == null && frame["requestId"] == JsonPrimitive(request))
        val size = frame.getValue("size").jsonPrimitive.int
        require(size in 1..limit)
        digest = frame.getValue("sha256").jsonPrimitive.content
        require(digest.matches(Regex("[0-9a-f]{64}")))
        transfer = frame.getValue("transferId").jsonPrimitive.content
        bytes = ByteArray(size)
    }

    fun append(chunk: TeamFileChunk): Int {
        require(!complete.isCompleted && chunk.transferId == transfer && chunk.offset == received.toLong())
        require(chunk.bytes.size in 1..(bytes.size - received))
        chunk.bytes.copyInto(bytes, received)
        received += chunk.bytes.size
        return received
    }

    fun finish() {
        require(received == bytes.size)
        require(MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) } == digest)
        complete.complete(bytes)
    }
}
