package bot.openbot.nativeapp.protocol.openbot

import bot.openbot.nativeapp.protocol.openbot.SignalMessage.*
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class SignalCodecTest {
    private fun wire(type: String, fields: String = "") =
        """{"version":1,"type":"$type"$fields}"""

    private fun decode(type: String, fields: String = "") = SignalCodec.decode(wire(type, fields))

    private fun encoded(message: Client, expected: String) {
        assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(SignalCodec.encode(message)))
    }

    @Test fun clientOnly() {
        val base = ""","peer":"client","token":"secret","teamRelay":true,"goAway":true"""
        encoded(Hello("secret"), wire("hello", base))
        val hello = Hello("secret", "previous", false)
        encoded(hello, wire("hello", base + ""","resumeFrom":"previous","waitForHost":false"""))
        assertFalse(hello.toString().contains("secret"))
        assertFalse(hello.toString().contains("previous"))
        encoded(TeamRelayRequest("c"), wire("team-relay-request", ",\"connectionId\":\"c\""))
    }

    @Test fun relayRoundTrips() {
        val id = ",\"connectionId\":\"c\""
        fun check(message: Relay, type: String, fields: String) {
            encoded(message, wire(type, fields))
            assertEquals(message, SignalCodec.decode(SignalCodec.encode(message)))
        }
        for (channel in listOf("team", "remote-desktop")) {
            val fields = "$id,\"channel\":\"$channel\""
            check(Offer("c", channel, "a"), "offer", "$fields,\"sdp\":\"a\"")
            check(Answer("c", channel, "b"), "answer", "$fields,\"sdp\":\"b\"")
            check(IceRestart("c", channel), "ice-restart", fields)
            val ice = fields + ""","candidate":"ice","sdpMid":"""
            check(IceCandidate("c", channel, "ice", null, null), "ice-candidate", ice + "null,\"sdpMLineIndex\":null")
            check(IceCandidate("c", channel, "ice", "0", 2), "ice-candidate", ice + "\"0\",\"sdpMLineIndex\":2")
        }
        check(TurnRefresh(null), "turn-refresh", ",\"connectionId\":null")
        check(TurnRefresh("c"), "turn-refresh", id)
        check(Disconnect("c"), "disconnect", id)
    }

    @Test fun readyAndWaiting() {
        val fields = ""","connectionId":null,"resumeToken":"secret","iceServers":[{"urls":"stun:a"},{"urls":["turn:b","turn:c"],"username":"user","credential":"pass"}]"""
        val ready = decode("ready", fields + ""","capabilities":["team-relay-v1"],"reconnectGraceMs":5000""") as Ready
        assertNull(ready.connectionId)
        assertEquals("secret", ready.resumeToken)
        assertEquals(listOf("stun:a"), ready.iceServers.first().urls)
        val turn = ready.iceServers.last()
        assertEquals(listOf("turn:b", "turn:c"), turn.urls)
        assertEquals("user", turn.username)
        assertEquals("pass", turn.credential)
        assertEquals(listOf("team-relay-v1"), ready.capabilities)
        assertEquals(5000L, ready.reconnectGraceMs)
        assertNull((decode("ready", fields) as Ready).reconnectGraceMs)
        val waiting = decode("host-waiting", ",\"resumeToken\":\"secret\"") as HostWaiting
        assertEquals("secret", waiting.resumeToken)
        for (value in listOf(ready, waiting, turn))
            for (secret in listOf("secret", "user", "pass")) assertFalse(value.toString().contains(secret))
    }

    @Test fun serverControls() {
        assertEquals(GoAway(0), decode("go-away", ",\"withinMs\":0"))
        assertEquals(AccountProfileChanged, decode("account-profile-changed"))
        assertEquals(AccountServersChanged, decode("account-servers-changed"))
        val id = ",\"connectionId\":\"c\""
        assertEquals(TeamRelayUnavailable("c"), decode("team-relay-unavailable", id))
        val grant = "r_" + "a".repeat(41) + "-_"
        val result = decode("team-relay-grant", "$id,\"grant\":\"$grant\"") as TeamRelayGrant
        assertEquals(grant, result.grant)
        assertFalse(result.toString().contains(grant))
        for (code in listOf("authentication_required", "invalid_message", "host_unavailable", "host_busy",
                "permission_denied", "rate_limited", "session_revoked", "protocol_error")) {
            val fields = ",\"code\":\"$code\",\"message\":\"oops\""
            assertEquals(SignalError(code, "oops", null), decode("error", fields))
            assertEquals(SignalError(code, "oops", "c"), decode("error", fields + id))
        }
        assertEquals(Unknown("future"), decode("future", ",\"extra\":[true]"))
    }

    @Test fun keepsAnErrorNameFromANewerSignal() {
        assertEquals("relay_draining", (SignalCodec.decode(wire("error", ""","code":"relay_draining","message":"x" """)) as SignalMessage.SignalError).code)
    }

    @Test fun rejectsMalformed() {
        val bad = listOf("[]", "{", "{}", """{"version":1,"type":3}""",
            wire("future", ",\"extra\":unquoted"),
            wire("ready", ""","resumeToken":"s","iceServers":[]"""),
            wire("ice-candidate", ""","connectionId":"c","channel":"team","candidate":"x","sdpMid":null"""),
            wire("account-servers-changed", ",\"extra\":true"),
            wire("turn-refresh"), wire("disconnect", ",\"connectionId\":null"),
            wire("offer", ""","connectionId":"c","channel":"other","sdp":"s" """),
            wire("ice-candidate", ""","connectionId":"c","channel":"team","candidate":"x","sdpMid":null,"sdpMLineIndex":"0" """),
            wire("host-waiting", ""","resumeToken":"s","capabilities":[false]"""),
            wire("ready", ""","resumeToken":"s","connectionId":null,"iceServers":[{"urls":[1]}]"""),
            wire("ready", ""","resumeToken":"s","connectionId":null,"iceServers":[{"urls":"x","credential":null}]"""),
            wire("error", ""","code":" ","message":"x" """),
            wire("team-relay-grant", ""","connectionId":"c","grant":"r_short" """))
        for (text in bad) assertThrows(text, ProtocolError.InvalidSignal::class.java) { SignalCodec.decode(text) }
        for (number in listOf("-1", "1.2", "01", "\"1\"", "null", "true"))
            assertThrows(ProtocolError.InvalidSignal::class.java) { decode("go-away", ",\"withinMs\":$number") }
        for (version in listOf("2", "\"1\""))
            assertThrows(ProtocolError.InvalidSignal::class.java) { SignalCodec.decode("""{"version":$version,"type":"future"}""") }
        assertThrows(ProtocolError.InvalidSignal::class.java) { SignalCodec.encode(IceRestart("c", "other")) }
    }

    @Test fun boundaries() {
        fun sessions(n: Int) = decode("sessions-ended", ",\"sessionIds\":" + List(n) { "\"s\"" })
        assertEquals(256, (sessions(256) as SessionsEnded).sessionIds.size)
        assertThrows(ProtocolError.InvalidSignal::class.java) { sessions(257) }
        fun offer(sdp: String) = Offer("c", "team", sdp)
        val padding = 65536 - SignalCodec.encode(offer("é")).encodeToByteArray().size
        val sdp = "é" + "a".repeat(padding)
        val text = SignalCodec.encode(offer(sdp))
        assertEquals(offer(sdp), SignalCodec.decode(text))
        assertThrows(ProtocolError.SignalOversize::class.java) { SignalCodec.decode("$text ") }
        assertThrows(ProtocolError.SignalOversize::class.java) { SignalCodec.encode(offer(sdp + "a")) }
    }
}
