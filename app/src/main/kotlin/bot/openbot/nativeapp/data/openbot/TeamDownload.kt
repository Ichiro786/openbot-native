package bot.openbot.nativeapp.data.openbot

import bot.openbot.nativeapp.protocol.openbot.TeamFileChunk
import java.io.ByteArrayOutputStream
import java.io.OutputStream
import java.security.MessageDigest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.*

/**
 * One bounded receiver per authenticated peer. File and RPC channels may finish in either order.
 * With [into] the bytes go straight there, so a large file never sits in memory.
 */
internal class TeamDownload(val request: String, private val limit: Int, private val into: OutputStream? = null) {
    var transfer: String? = null
        private set
    var size = 0
        private set
    private lateinit var digest: String
    private lateinit var kept: ByteArrayOutputStream
    private val hash = MessageDigest.getInstance("SHA-256")
    /** How much has arrived. The transfer lives as long as this moves. */
    val received = MutableStateFlow(0)
    val complete = CompletableDeferred<ByteArray>()

    fun open(frame: JsonObject) {
        require(transfer == null && frame["requestId"] == JsonPrimitive(request))
        val announced = frame.getValue("size").jsonPrimitive.int
        require(announced in 1..limit)
        digest = frame.getValue("sha256").jsonPrimitive.content
        require(digest.matches(Regex("[0-9a-f]{64}")))
        transfer = frame.getValue("transferId").jsonPrimitive.content
        size = announced
        kept = ByteArrayOutputStream(if (into == null) announced else 0)
    }

    fun append(chunk: TeamFileChunk): Int {
        val before = received.value
        require(!complete.isCompleted && chunk.transferId == transfer && chunk.offset == before.toLong())
        require(chunk.bytes.size in 1..(size - before))
        (into ?: kept).write(chunk.bytes)
        hash.update(chunk.bytes)
        received.value = before + chunk.bytes.size
        return received.value
    }

    fun finish() {
        require(received.value == size)
        require(hash.digest().joinToString("") { "%02x".format(it) } == digest)
        complete.complete(kept.toByteArray())
    }
}

/** Something to upload that can be read more than once: first for its checksum, then to send. */
internal class UploadSource(val size: Int, val open: () -> java.io.InputStream) {
    constructor(bytes: ByteArray) : this(bytes.size, { bytes.inputStream() })
    constructor(file: java.io.File) : this(Math.toIntExact(file.length()), { file.inputStream() })
}
