package bot.openbot.nativeapp.protocol.openbot

import io.github.ichiro786.openbotnative.protocol.openbot.SyncCodec
import kotlinx.serialization.json.*
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

sealed class ProtocolError(message: String) : IllegalArgumentException(message) {
    class InvalidSignal : ProtocolError("Invalid Signal message")
    class SignalOversize : ProtocolError("Signal message exceeds 64 KiB")
    class MissingFingerprint : ProtocolError("Missing SDP SHA-256 fingerprint")
    class InvalidSync : ProtocolError("Invalid sync message")
    class InvalidFrame : ProtocolError("Invalid Team frame")
    class UnknownFrameType : ProtocolError("Unknown Team frame type")
    class Oversize : ProtocolError("Team JSON frame exceeds 2 MiB")
}

data class TeamFileChunk(val transferId: String, val offset: Long, val bytes: ByteArray)

private val jsonNumber = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")

// kotlinx can preserve unquoted non-JSON literals even in strict JsonElement mode.
internal fun JsonElement.hasValidLiterals(depth: Int = 0): Boolean = depth <= 256 && when (this) {
    is JsonObject -> values.all { it.hasValidLiterals(depth + 1) }
    is JsonArray -> all { it.hasValidLiterals(depth + 1) }
    is JsonPrimitive -> isString || this === JsonNull || content == "true" || content == "false" ||
        jsonNumber.matches(content)
}

object TeamFraming {
    const val VERSION = 2
    const val RPC_CHANNEL = "openbot-team-v2-rpc"
    const val EVENTS_CHANNEL = "openbot-team-v2-events"
    const val FILES_CHANNEL = "openbot-team-v2-files"
    const val MAX_FILE_BYTES = 100 * 1024 * 1024
    const val MAX_FILE_SET_BYTES = 250 * 1024 * 1024
    const val MAX_BINARY_FRAME_BYTES = 64 * 1024
    const val MAX_JSON_FRAME_BYTES = 2 * 1024 * 1024
    const val BUFFERED_HIGH_BYTES = 4 * 1024 * 1024
    const val BUFFERED_LOW_BYTES = 1024 * 1024
    const val INITIAL_SYNC_LIMIT = 256

    private val nonce = Regex("[A-Za-z0-9_-]{16,128}")
    private val signature = Regex("[A-Za-z0-9_-]{64,256}")
    private val rpcId = Regex("[A-Za-z0-9:_-]{1,128}")
    private val operation = Regex("[a-z0-9][a-z0-9._:/-]{0,127}")
    private const val MAX_ID_LENGTH = 256
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L

    fun decode(text: String): JsonObject {
        checkSize(text)
        return validate(parseObject(text) ?: malformed())
    }

    fun encode(frame: JsonElement): String = validate(frame).toString().also(::checkSize)

    private fun checkSize(text: String) {
        if (text.length > MAX_JSON_FRAME_BYTES || text.encodeToByteArray().size > MAX_JSON_FRAME_BYTES)
            throw ProtocolError.Oversize()
    }

    private fun malformed(): Nothing = throw ProtocolError.InvalidFrame()

    private const val CHUNK_HEADER_BYTES = 2 + Long.SIZE_BYTES

    fun encodeChunk(chunk: TeamFileChunk, maxMessageSize: Int = MAX_BINARY_FRAME_BYTES): ByteArray {
        if (chunk.transferId.length !in 1..255 || chunk.offset !in 0..MAX_SAFE_INTEGER || chunk.bytes.isEmpty())
            malformed()
        val id = try {
            chunk.transferId.encodeToByteArray(throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            malformed()
        }
        val size = CHUNK_HEADER_BYTES + id.size + chunk.bytes.size.toLong()
        if (id.size > 255 || size > minOf(MAX_BINARY_FRAME_BYTES, maxMessageSize)) malformed()
        return ByteBuffer.allocate(size.toInt())
            .put(VERSION.toByte()).put(id.size.toByte()).put(id).putLong(chunk.offset).put(chunk.bytes).array()
    }

    fun decodeChunk(frame: ByteArray): TeamFileChunk {
        if (frame.size !in 12..MAX_BINARY_FRAME_BYTES || frame[0].toInt() != VERSION) malformed()
        val idLength = frame[1].toInt() and 0xff
        val payloadOffset = CHUNK_HEADER_BYTES + idLength
        if (idLength == 0 || payloadOffset >= frame.size) malformed()
        val id = try {
            frame.decodeToString(2, 2 + idLength, throwOnInvalidSequence = true)
        } catch (_: CharacterCodingException) {
            malformed()
        }
        val offset = ByteBuffer.wrap(frame).getLong(2 + idLength)
        if (offset !in 0..MAX_SAFE_INTEGER) malformed()
        return TeamFileChunk(id, offset, frame.copyOfRange(payloadOffset, frame.size))
    }

    private fun JsonObject.fields(vararg allowed: String) {
        if (keys.any { it !in allowed }) malformed()
    }

    private fun JsonObject.text(key: String) = get(key).string() ?: malformed()
    private fun JsonObject.id(key: String) = text(key).takeIf { it.isNotBlank() && it.length <= MAX_ID_LENGTH }
        ?: malformed()

    private fun JsonObject.number(key: String, max: Long = MAX_SAFE_INTEGER): Long {
        val value = get(key) as? JsonPrimitive ?: malformed()
        if (value.isString) malformed()
        return value.content.toLongOrNull()?.takeIf { it in 0..max } ?: malformed()
    }

    private fun JsonObject.flag(key: String) {
        if (get(key) != JsonPrimitive(true) && get(key) != JsonPrimitive(false)) malformed()
    }

    private fun JsonObject.obj(key: String) = get(key) as? JsonObject ?: malformed()

    private fun JsonObject.strings(key: String) {
        val values = get(key) as? JsonArray ?: malformed()
        if (values.size > 256 || values.any { (it.string()?.length ?: 0) !in 1..128 }) malformed()
    }

    // webrtc-framing.ts isJson counts depth from the payload, excluding envelope fields.
    private fun JsonElement.checkPayload(depth: Int = 0) {
        if (depth > 32) malformed()
        when (this) {
            is JsonArray -> {
                if (size > 10_000) malformed()
                forEach { it.checkPayload(depth + 1) }
            }
            is JsonObject -> {
                if (size > 10_000) malformed()
                values.forEach { it.checkPayload(depth + 1) }
            }
            is JsonPrimitive -> if (!isString && doubleOrNull?.isFinite() == false) malformed()
        }
    }

    private fun validate(frame: JsonElement): JsonObject {
        if (frame !is JsonObject || frame["version"] != JsonPrimitive(VERSION)) malformed()
        if (!frame.hasValidLiterals()) malformed()
        fun only(vararg names: String) = frame.fields("version", "type", *names)
        with(frame) {
            when (text("type")) {
                "request" -> {
                    only("requestId", "operation", "payload")
                    if (!rpcId.matches(text("requestId")) || !operation.matches(text("operation"))) malformed()
                    (get("payload") ?: malformed()).checkPayload()
                }
                "response" -> {
                    only("requestId", "result", "error")
                    if (!rpcId.matches(text("requestId"))) malformed()
                    if (("result" in this) == ("error" in this)) malformed()
                    get("result")?.checkPayload()
                    if ("error" in this) with(obj("error")) {
                        fields("code", "message", "retryable", "status")
                        if (!operation.matches(text("code")) || text("message").length !in 1..512) malformed()
                        flag("retryable")
                        if ("status" in this && number("status") !in 400L..599L) malformed()
                    }
                }
                "auth-init" -> {
                    only("ticket", "clientPublicKey", "clientNonce", "signature")
                    if (text("ticket").length !in 1..8192 || text("clientPublicKey").length !in 1..8192) malformed()
                    if (!nonce.matches(text("clientNonce"))) malformed()
                    if (!signature.matches(text("signature"))) malformed()
                }
                "auth-ready" -> {
                    only("clientNonce", "hostNonce", "signature")
                    if (!nonce.matches(text("clientNonce"))) malformed()
                    if (!nonce.matches(text("hostNonce"))) malformed()
                    if (!signature.matches(text("signature"))) malformed()
                }
                "auth-complete" -> {
                    only("clientNonce", "hostNonce", "compatibilityRequest", "sync")
                    if (!nonce.matches(text("clientNonce"))) malformed()
                    if (!nonce.matches(text("hostNonce"))) malformed()
                    if ("compatibilityRequest" in this) with(obj("compatibilityRequest")) {
                        fields("capabilities", "absent", "client")
                        strings("capabilities")
                        if ("absent" in this) strings("absent")
                        if ("client" in this && !operation.matches(text("client"))) malformed()
                    }
                    if ("sync" in this) {
                        val sync = get("sync") as? JsonArray ?: malformed()
                        if (sync.size > INITIAL_SYNC_LIMIT || "compatibilityRequest" !in this) malformed()
                        sync.forEach { SyncCodec.client(it, initial = true) }
                    }
                }
                "auth-confirmed" -> {
                    only("clientNonce", "hostNonce", "compatibility", "initialSyncAccepted")
                    if (!nonce.matches(text("clientNonce"))) malformed()
                    if (!nonce.matches(text("hostNonce"))) malformed()
                    if ("compatibility" in this) with(obj("compatibility")) {
                        fields("status", "body")
                        if (number("status") !in 100L..599L) malformed()
                        (get("body") ?: malformed()).checkPayload()
                    }
                    if ("initialSyncAccepted" in this && ("compatibility" !in this || get("initialSyncAccepted") != JsonPrimitive(true))) malformed()
                }
                "event" -> {
                    if (number("sequence") == 0L) malformed()
                    val payload = get("payload") ?: malformed()
                    payload.checkPayload()
                    SyncCodec.server(payload)
                }
                "event-ack" -> {
                    number("throughSequence")
                }
                "event-reset" -> {
                    if (number("nextSequence") == 0L) malformed()
                }
                "event-control" -> SyncCodec.client(obj("control"))
                "file-open" -> {
                    only("transferId", "name", "size", "mimeType", "sha256", "requestId")
                    id("transferId")
                    text("name")
                    number("size", MAX_FILE_BYTES.toLong())
                    text("mimeType")
                    text("sha256")
                    if ("requestId" in this) id("requestId")
                }
                "file-ack" -> {
                    only("transferId", "receivedThrough")
                    id("transferId")
                    number("receivedThrough", MAX_FILE_BYTES.toLong())
                }
                "file-complete" -> {
                    only("transferId")
                    id("transferId")
                }
                "file-cancel" -> {
                    only("transferId", "reason")
                    id("transferId")
                    text("reason")
                }
                else -> throw ProtocolError.UnknownFrameType()
            }
        }
        return frame
    }
}
