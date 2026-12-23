package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals

class PairingTest {
    private val relay = Route.Relay("https://link.openbot.run", "abcdefgh23", "t", "k")
    private val https = Route.Https("https://box.example.org")
    private val lan = Route.Local("http://10.0.0.2:7777", "lan", 30)

    @Test fun directRoutesGoBeforeTheRelay() {
        assertEquals(listOf(lan, https, relay), Pairing.order(listOf(https, relay, lan)))
        assertEquals(listOf(https, lan), Pairing.order(listOf(https, lan)))
        assertEquals(listOf(relay, lan, https), Pairing.order(listOf(https, relay, lan), last = "relay"))
    }

    @Test fun failuresMapLikeTheWebApp() {
        assertEquals(PairFailure.Expired, Pairing.failureOf(410, null))
        assertEquals(PairFailure.Expired, Pairing.failureOf(400, buildJsonObject { put("error", "grant expired") }))
        assertEquals(PairFailure.SignIn, Pairing.failureOf(403, buildJsonObject { put("code", "sign_in_instead") }))
        assertEquals(PairFailure.Used, Pairing.failureOf(409, null))
        assertEquals(PairFailure.Limited, Pairing.failureOf(429, null))
        assertEquals(PairFailure.Refused, Pairing.failureOf(401, null))
        assertEquals(PairFailure.Unreachable, Pairing.failureOf(502, null))
        assertEquals(PairFailure.Invalid, Pairing.failureOf(400, null))
    }
}
