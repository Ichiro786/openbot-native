package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class TeamFramingTest {
    private fun wire(type: String, fields: String) = """{"version":2,"type":"$type",$fields}"""

    private fun roundTrip(text: String) {
        val frame = TeamFraming.decode(text)
        assertEquals(Json.parseToJsonElement(text), frame)
        assertEquals(frame, Json.parseToJsonElement(TeamFraming.encode(frame)))
    }

    private fun reject(text: String) {
        val element = Json.parseToJsonElement(text)
        assertThrows(ProtocolError::class.java) { TeamFraming.decode(text) }
        assertThrows(ProtocolError::class.java) { TeamFraming.encode(element) }
    }

    private val nonce = "c".repeat(43)
    private val signature = "s".repeat(86)
    private val nonces = """"clientNonce":"$nonce","hostNonce":"${"h".repeat(43)}""""
    private val transfer = """"transferId":"t""""
    private val file = """$transfer,"name":"a","mimeType":"text/plain","sha256":"digest""""
    private val request = """"requestId":"r","operation":"get","payload":null"""

    @Test fun rpcAndAuth() {
        roundTrip(wire("request", request))
        roundTrip(wire("response", """"requestId":"r","result":null"""))
        roundTrip(wire("response", """"requestId":"r","error":{"code":"busy","message":"wait","retryable":true,"status":503}"""))
        roundTrip(wire("auth-init", """"ticket":"t","clientPublicKey":"k","clientNonce":"$nonce","signature":"$signature""""))
        roundTrip(wire("auth-ready", """$nonces,"signature":"$signature""""))
        roundTrip(wire("auth-complete", nonces))
        roundTrip(wire("auth-complete", """$nonces,"compatibilityRequest":{"capabilities":["a"],"absent":[],"client":"phone"},"sync":[{"type":"sync-barrier","id":"b"}]"""))
        roundTrip(wire("auth-confirmed", nonces))
        roundTrip(wire("auth-confirmed", """$nonces,"compatibility":{"status":200,"body":null},"initialSyncAccepted":true"""))
    }

    @Test fun eventsAndFiles() {
        roundTrip(wire("event", """"sequence":9007199254740991,"payload":[null,true,{"n":-1.2}]"""))
        roundTrip(wire("event-ack", """"throughSequence":0"""))
        roundTrip(wire("event-reset", """"nextSequence":1"""))
        for (control in listOf(
            """{"type":"runtime-snapshot-request"}""",
            """{"type":"team-typing","botId":null,"typing":false}""",
            """{"type":"team-typing","botId":"b","typing":true}""",
            """{"type":"team-direct-typing","recipientMemberId":"m","typing":true}""",
        )) roundTrip(wire("event-control", """"control":$control"""))
        roundTrip(wire("file-open", """$file,"size":104857600,"requestId":"r""""))
        roundTrip(wire("file-ack", """$transfer,"receivedThrough":0"""))
        roundTrip(wire("file-complete", transfer))
        roundTrip(wire("file-cancel", """$transfer,"reason":"stop""""))
    }

    @Test fun envelopesAndIds() {
        for (text in listOf("", "{", "null", "[]", """{"version":2}""", """{"type":"request",$request}"""))
            assertThrows(ProtocolError::class.java) { TeamFraming.decode(text) }
        assertThrows(ProtocolError.UnknownFrameType::class.java) { TeamFraming.decode(wire("other", request)) }
        for (version in listOf("1", "3", "null", "\"2\"")) reject("""{"version":$version,"type":"request",$request}""")
        reject(wire("request", """$request,"extra":1"""))
        reject(wire("request", request.replace("get", "bad op")))
        reject(wire("request", request.substringBeforeLast(',')))
        for (key in listOf("r", "get")) {
            for (value in listOf("null", "1", "\"\"", "\" \"", "\"" + "x".repeat(129) + "\""))
                reject(wire("request", request.replace("\"$key\"", value)))
            roundTrip(wire("request", request.replace("\"$key\"", "\"" + "x".repeat(128) + "\"")))
        }
    }

    @Test fun responseAndAuthShapes() {
        val error = """{"code":"busy","message":"wait","retryable":true}"""
        val id = """"requestId":"r""""
        roundTrip(wire("response", """$id,"error":$error"""))
        reject(wire("response", id))
        reject(wire("response", """$id,"error":{"code":"busy","message":"wait","retryable":true,"status":200}"""))
        reject(wire("response", """$id,"result":null,"error":$error"""))
        for (bad in listOf("null", "{}", error.replace("\"busy\"", "42"), error.replace("\"wait\"", "null"),
            error.replace("true", "\"true\""), error.replace("}", ""","status":"503"}""")))
            reject(wire("response", """$id,"error":$bad"""))
        reject(wire("auth-ready", nonces))
        reject(wire("auth-ready", """$nonces,"signature":"too-short""""))
        reject(wire("auth-complete", nonces.replace(nonce, "bad nonce")))
        reject(wire("auth-confirmed", """$nonces,"compatibility":{"status":600,"body":null}"""))
        reject(wire("auth-complete", """$nonces,"compatibilityRequest":{"capabilities":[""]}"""))
        reject(wire("auth-init", """"ticket":false,"clientPublicKey":"k","clientNonce":"$nonce","signature":"$signature""""))
        for (bad in listOf("false", "null", "\"true\"", "1"))
            reject(wire("auth-confirmed", """$nonces,"initialSyncAccepted":$bad"""))
        reject(wire("auth-confirmed", """$nonces,"compatibility":{"status":200}"""))
        for (bad in listOf("{}", """{"capabilities":[],"client":{}}""", """{"capabilities":[1]}""", """{"capabilities":[],"absent":null}"""))
            reject(wire("auth-complete", """$nonces,"compatibilityRequest":$bad"""))
        fun sync(count: Int) = wire("auth-complete", """$nonces,"compatibilityRequest":{"capabilities":[]},"sync":${List(count) { """{"type":"sync-barrier","id":"b"}""" }}""")
        roundTrip(sync(256))
        reject(sync(257))
    }

    @Test fun eventAndFileShapes() {
        reject(wire("event", """"sequence":0,"payload":null"""))
        reject(wire("event-reset", """"nextSequence":0"""))
        reject(wire("event-control", """"control":{"type":"sync-subscribe"}"""))
        reject(wire("auth-complete", """$nonces,"sync":[]"""))
        for (n in listOf("-1", "1.5", "\"1\"", "9007199254740992", "null", "true")) {
            reject(wire("event", """"sequence":$n,"payload":{}"""))
            reject(wire("event-ack", """"throughSequence":$n"""))
            reject(wire("event-reset", """"nextSequence":$n"""))
        }
        for (bad in listOf("[]", "{}", """{"type":3}""", """{"type":"team-typing","typing":true}""",
            """{"type":"team-typing","botId":1,"typing":true}""",
            """{"type":"team-direct-typing","recipientMemberId":"m","typing":"true"}""",
            """{"type":"unknown-control","extra":true}"""))
            reject(wire("event-control", """"control":$bad"""))
        for (n in listOf("-1", "104857601", "1.2")) {
            reject(wire("file-open", """$file,"size":$n"""))
            reject(wire("file-ack", """$transfer,"receivedThrough":$n"""))
        }
        reject(wire("file-open", """$file,"size":1,"requestId":null"""))
        reject(wire("file-cancel", """$transfer,"reason":false"""))
        reject(wire("file-complete", """"transferId":"" """))
    }

    @Test fun malformedLiterals() {
        for (literal in listOf("NaN", "+1", "01", "junk"))
            reject(wire("event", """"sequence":1,"payload":[$literal]"""))
        reject(wire("event-ack", """"throughSequence":01"""))
    }

    @Test fun utf8Limit() {
        val empty = wire("event", """"sequence":1,"payload":""""")
        val bytes = 2 * 1024 * 1024 - empty.length
        val payload = "é".repeat(bytes / 2) + "x".repeat(bytes % 2)
        roundTrip(empty.replace("\"\"", "\"$payload\""))
        reject(empty.replace("\"\"", "\"${payload}x\""))
    }
}
