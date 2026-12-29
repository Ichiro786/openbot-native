package bot.openbot.nativeapp.protocol.openbot

import bot.openbot.nativeapp.protocol.openbot.SignalMessage.*
import kotlinx.serialization.json.*

sealed interface SignalMessage {
    sealed interface Client : SignalMessage
    sealed interface Server : SignalMessage
    sealed interface Relay : Client, Server { val connectionId: String? }
    sealed interface ChannelRelay : Relay {
        override val connectionId: String
        val channel: String
    }

    data class Hello(val token: String, val resumeFrom: String? = null, val waitForHost: Boolean? = null) : Client {
        override fun toString() = "Hello([redacted])"
    }
    data class TeamRelayRequest(val connectionId: String) : Client
    data class Offer(override val connectionId: String, override val channel: String, val sdp: String) : ChannelRelay
    data class Answer(override val connectionId: String, override val channel: String, val sdp: String) : ChannelRelay
    data class IceCandidate(
        override val connectionId: String,
        override val channel: String,
        val candidate: String,
        val sdpMid: String?,
        val sdpMLineIndex: Int?,
    ) : ChannelRelay
    data class IceRestart(override val connectionId: String, override val channel: String) : ChannelRelay
    data class TurnRefresh(override val connectionId: String?) : Relay
    data class Disconnect(override val connectionId: String) : Relay

    data class IceServer(val urls: List<String>, val username: String?, val credential: String?) {
        override fun toString() = "IceServer([redacted])"
    }
    data class Ready(
        val connectionId: String?,
        val resumeToken: String,
        val iceServers: List<IceServer>,
        val capabilities: List<String>,
        val reconnectGraceMs: Long?,
    ) : Server {
        override fun toString() = "Ready([redacted])"
    }
    data class HostWaiting(val resumeToken: String, val capabilities: List<String>) : Server {
        override fun toString() = "HostWaiting([redacted])"
    }
    data class GoAway(val withinMs: Long) : Server
    data class SessionsEnded(val sessionIds: List<String>) : Server
    data class SignalError(val code: String, val message: String, val connectionId: String?) : Server
    data class TeamRelayGrant(val connectionId: String, val grant: String) : Server {
        override fun toString() = "TeamRelayGrant([redacted])"
    }
    data class TeamRelayUnavailable(val connectionId: String) : Server
    data object AccountProfileChanged : Server
    data object AccountServersChanged : Server
    data class Unknown(val type: String) : Server
}

object SignalCodec {
    const val VERSION = 1
    const val MAX_MESSAGE_BYTES = 64 * 1024
    const val TEAM_RELAY_PATH = "/v1/team-relay"
    const val MAX_TEAM_RELAY_FRAME_BYTES = 32 * 1024
    val GRANT_PATTERN = Regex("^r_[A-Za-z0-9_-]{43}$")
    val ERROR_CODES = setOf("authentication_required", "invalid_message", "host_unavailable", "host_busy",
        "permission_denied", "rate_limited", "session_revoked", "protocol_error")

    private fun malformed(): Nothing = throw ProtocolError.InvalidSignal()

    private fun checkSize(text: String) {
        if (text.length > MAX_MESSAGE_BYTES || text.encodeToByteArray().size > MAX_MESSAGE_BYTES)
            throw ProtocolError.SignalOversize()
    }

    private fun channel(value: String) = value.takeIf { it == "team" || it == "remote-desktop" } ?: malformed()
    private fun nonblank(value: String) = value.takeIf { it.isNotBlank() } ?: malformed()

    fun encode(message: Client): String = buildJsonObject {
        put("version", VERSION)
        if (message is Relay) put("connectionId", message.connectionId?.let(::nonblank))
        if (message is ChannelRelay) put("channel", channel(message.channel))
        when (message) {
            is Hello -> {
                put("type", "hello")
                put("peer", "client")
                put("token", nonblank(message.token))
                put("teamRelay", true)
                put("goAway", true)
                message.resumeFrom?.let { put("resumeFrom", nonblank(it)) }
                message.waitForHost?.let { put("waitForHost", it) }
            }
            is TeamRelayRequest -> {
                put("type", "team-relay-request")
                put("connectionId", nonblank(message.connectionId))
            }
            is Offer -> {
                put("type", "offer")
                put("sdp", message.sdp)
            }
            is Answer -> {
                put("type", "answer")
                put("sdp", message.sdp)
            }
            is IceCandidate -> {
                if (message.sdpMLineIndex != null && message.sdpMLineIndex < 0) malformed()
                put("type", "ice-candidate")
                put("candidate", message.candidate)
                put("sdpMid", message.sdpMid)
                put("sdpMLineIndex", message.sdpMLineIndex)
            }
            is IceRestart -> put("type", "ice-restart")
            is TurnRefresh -> put("type", "turn-refresh")
            is Disconnect -> put("type", "disconnect")
        }
    }.toString().also(::checkSize)

    private fun JsonObject.text(key: String) = get(key).string() ?: malformed()
    private fun JsonObject.optional(key: String) = if (key in this) text(key) else null
    private fun JsonObject.array(key: String) = get(key) as? JsonArray ?: malformed()
    private fun JsonObject.strings(key: String) = array(key).map { nonblank(it.string() ?: malformed()) }

    private fun JsonObject.number(key: String, max: Long = 9_007_199_254_740_991L): Long {
        val value = get(key) as? JsonPrimitive ?: malformed()
        val n = value.content.toLongOrNull() ?: malformed()
        if (value.isString || value.content != n.toString() || n !in 0..max) malformed()
        return n
    }

    private fun iceServer(element: JsonElement): IceServer {
        val server = element as? JsonObject ?: malformed()
        if (server.keys.any { it != "urls" && it != "username" && it != "credential" }) malformed()
        val urls = server["urls"].string()?.let { listOf(nonblank(it)) } ?: server.strings("urls")
        if (urls.isEmpty()) malformed()
        return IceServer(urls, server.optional("username"), server.optional("credential"))
    }

    fun decode(text: String): Server {
        checkSize(text)
        val obj = parseObject(text) ?: malformed()
        if (obj["version"] != JsonPrimitive(VERSION)) malformed()
        fun only(vararg keys: String) {
            if (obj.keys.any { it != "type" && it != "version" && it !in keys }) malformed()
        }
        fun id() = nonblank(obj.text("connectionId"))
        fun nullableId() = if (obj["connectionId"] == JsonNull) null else id()
        fun capabilities() = if ("capabilities" in obj) obj.strings("capabilities") else emptyList()
        return with(obj) {
            when (val type = nonblank(text("type"))) {
                "ready" -> {
                    only("connectionId", "resumeToken", "iceServers", "capabilities", "reconnectGraceMs")
                    Ready(nullableId(), nonblank(text("resumeToken")), array("iceServers").map(::iceServer),
                        capabilities(), if ("reconnectGraceMs" in obj) number("reconnectGraceMs") else null)
                }
                "host-waiting" -> {
                    only("resumeToken", "capabilities")
                    HostWaiting(nonblank(text("resumeToken")), capabilities())
                }
                "go-away" -> {
                    only("withinMs")
                    GoAway(number("withinMs"))
                }
                "sessions-ended" -> {
                    only("sessionIds")
                    if (array("sessionIds").size > 256) malformed()
                    SessionsEnded(strings("sessionIds"))
                }
                "error" -> {
                    only("code", "message", "connectionId")
                    // A newer Signal may name trouble that we don't know. That is still only trouble.
                    SignalError(nonblank(text("code")).take(64),
                        text("message"), optional("connectionId")?.let(::nonblank))
                }
                "team-relay-grant" -> {
                    only("connectionId", "grant")
                    TeamRelayGrant(id(), text("grant").takeIf(GRANT_PATTERN::matches) ?: malformed())
                }
                "team-relay-unavailable" -> {
                    only("connectionId")
                    TeamRelayUnavailable(id())
                }
                "account-profile-changed" -> AccountProfileChanged.also { only() }
                "account-servers-changed" -> AccountServersChanged.also { only() }
                "offer", "answer" -> {
                    only("connectionId", "channel", "sdp")
                    val channel = channel(text("channel"))
                    if (type == "offer") Offer(id(), channel, text("sdp")) else Answer(id(), channel, text("sdp"))
                }
                "ice-candidate" -> {
                    only("connectionId", "channel", "candidate", "sdpMid", "sdpMLineIndex")
                    IceCandidate(id(), channel(text("channel")), text("candidate"),
                        if (obj["sdpMid"] == JsonNull) null else text("sdpMid"),
                        if (obj["sdpMLineIndex"] == JsonNull) null else number("sdpMLineIndex", Int.MAX_VALUE.toLong()).toInt())
                }
                "ice-restart" -> {
                    only("connectionId", "channel")
                    IceRestart(id(), channel(text("channel")))
                }
                "turn-refresh" -> {
                    only("connectionId")
                    TurnRefresh(nullableId())
                }
                "disconnect" -> {
                    only("connectionId")
                    Disconnect(id())
                }
                else -> if (obj.hasValidLiterals()) Unknown(type) else malformed()
            }
        }
    }
}
