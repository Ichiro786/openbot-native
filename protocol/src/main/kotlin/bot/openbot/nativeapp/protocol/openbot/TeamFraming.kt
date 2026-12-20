package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException

sealed class ProtocolError(message: String) : IllegalArgumentException(message) {
    class MissingFingerprint : ProtocolError("Missing SDP SHA-256 fingerprint")
    class InvalidFrame : ProtocolError("Invalid Team frame")
    class UnknownFrameType : ProtocolError("Unknown Team frame type")
    class Oversize : ProtocolError("Team JSON frame exceeds 2 MiB")
}

data class TeamFileChunk(val transferId: String, val offset: Long, val bytes: ByteArray)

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

    private const val MAX_ID_LENGTH = 256
    private const val MAX_SAFE_INTEGER = 9_007_199_254_740_991L
    private val jsonNumber = Regex("""-?(0|[1-9][0-9]*)(\.[0-9]+)?([eE][+-]?[0-9]+)?""")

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

    // kotlinx can preserve unquoted non-JSON literals even in strict JsonElement mode.
    private fun checkLiterals(value: JsonElement, depth: Int = 0) {
        if (depth > 256) malformed()
        when (value) {
            is JsonObject -> value.values.forEach { checkLiterals(it, depth + 1) }
            is JsonArray -> value.forEach { checkLiterals(it, depth + 1) }
            is JsonPrimitive -> if (!value.isString && value !== JsonNull) {
                val token = value.content
                if (token != "true" && token != "false" && !jsonNumber.matches(token)) malformed()
            }
        }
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
        if (values.any { it.string() == null }) malformed()
    }

    private fun validate(frame: JsonElement): JsonObject {
        if (frame !is JsonObject || frame["version"] != JsonPrimitive(VERSION)) malformed()
        checkLiterals(frame)
        fun only(vararg names: String) = frame.fields("version", "type", *names)
        with(frame) {
            when (text("type")) {
                "request" -> {
                    only("requestId", "operation", "payload")
                    id("requestId")
                    id("operation")
                    if ("payload" !in this) malformed()
                }
                "response" -> {
                    only("requestId", "result", "error")
                    id("requestId")
                    if (("result" in this) == ("error" in this)) malformed()
                    if ("error" in this) with(obj("error")) {
                        fields("code", "message", "retryable", "status")
                        id("code")
                        text("message")
                        flag("retryable")
                        if ("status" in this) number("status")
                    }
                }
                "auth-init" -> {
                    only("ticket", "clientPublicKey", "clientNonce", "signature")
                    text("ticket")
                    text("clientPublicKey")
                    id("clientNonce")
                    text("signature")
                }
                "auth-ready" -> {
                    only("clientNonce", "hostNonce", "signature")
                    id("clientNonce")
                    id("hostNonce")
                    text("signature")
                }
                "auth-complete" -> {
                    only("clientNonce", "hostNonce", "compatibilityRequest", "sync")
                    id("clientNonce")
                    id("hostNonce")
                    if ("compatibilityRequest" in this) with(obj("compatibilityRequest")) {
                        fields("capabilities", "absent", "client")
                        strings("capabilities")
                        if ("absent" in this) strings("absent")
                        if ("client" in this) obj("client")
                    }
                    if ("sync" in this) {
                        val sync = get("sync") as? JsonArray ?: malformed()
                        if (sync.size > INITIAL_SYNC_LIMIT) malformed()
                    }
                }
                "auth-confirmed" -> {
                    only("clientNonce", "hostNonce", "compatibility", "initialSyncAccepted")
                    id("clientNonce")
                    id("hostNonce")
                    if ("compatibility" in this) with(obj("compatibility")) {
                        fields("status", "body")
                        number("status")
                        if ("body" !in this) malformed()
                    }
                    if ("initialSyncAccepted" in this && get("initialSyncAccepted") != JsonPrimitive(true)) malformed()
                }
                "event" -> {
                    only("sequence", "payload")
                    number("sequence")
                    if ("payload" !in this) malformed()
                }
                "event-ack" -> {
                    only("throughSequence")
                    number("throughSequence")
                }
                "event-reset" -> {
                    only("nextSequence")
                    number("nextSequence")
                }
                "event-control" -> {
                    only("control")
                    with(obj("control")) {
                        when (id("type")) {
                            "runtime-snapshot-request" -> fields("type")
                            "team-typing" -> {
                                fields("type", "botId", "typing")
                                if (get("botId") != JsonNull) id("botId")
                                flag("typing")
                            }
                            "team-direct-typing" -> {
                                fields("type", "recipientMemberId", "typing")
                                id("recipientMemberId")
                                flag("typing")
                            }
                            // Other sync controls remain opaque.
                        }
                    }
                }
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
