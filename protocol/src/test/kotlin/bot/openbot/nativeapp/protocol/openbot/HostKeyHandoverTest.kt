package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import java.security.KeyPair

class HostKeyHandoverTest {
    private val keys = List(4) { TeamAuth.generateKeyPair() }
    private fun pem(key: KeyPair) = TeamAuth.encodePublicKeyPem(key.public) + "\n"

    private fun step(from: KeyPair, to: KeyPair, host: String = "h", at: Long = 1, signer: KeyPair = from, second: KeyPair = to): JsonObject {
        // JSON.stringify of the same array in packages/contracts/src/host-key-handover.ts
        val escaped = { text: String -> "\"" + text.replace("\n", "\\n") + "\"" }
        val statement = "[\"openbot-host-key-handover-v1\",\"$host\",$at,${escaped(pem(from))},${escaped(pem(to))}]"
        return buildJsonObject {
            put("hostId", host)
            put("issuedAt", at)
            put("previousPublicKey", pem(from))
            put("publicKey", pem(to))
            put("previousSignature", TeamAuth.sign(signer.private, statement))
            put("signature", TeamAuth.sign(second.private, statement))
        }
    }

    private fun follow(vararg steps: JsonObject, trusted: KeyPair = keys[0], offered: KeyPair = keys[2]) = HostKeyHandover.follow(
        "h", remoteHostFingerprint(pem(trusted)), pem(offered), HostKeyHandover.list(JsonArray(steps.toList())))

    @Test fun followsAnUnbrokenChain() {
        assertTrue(follow(step(keys[0], keys[1]), step(keys[1], keys[2], at = 2)))
        assertTrue("Starts in the middle", follow(step(keys[0], keys[1]), step(keys[1], keys[2]), trusted = keys[1]))
        assertTrue("Nothing changed", follow(offered = keys[0]))
    }

    @Test fun refusesEverythingElse() {
        assertFalse("No step", follow())
        assertFalse("Gap", follow(step(keys[0], keys[1])))
        assertFalse("Out of order", follow(step(keys[1], keys[2]), step(keys[0], keys[1])))
        assertFalse("Another server", follow(step(keys[0], keys[2], host = "x")))
        assertFalse("Not signed by the old key", follow(step(keys[0], keys[2], signer = keys[3])))
        assertFalse("Not signed by the new key", follow(step(keys[0], keys[2], second = keys[3])))
        assertFalse("Ends elsewhere", follow(step(keys[0], keys[3])))
    }

    @Test fun malformedListsProveNothing() {
        val good = step(keys[0], keys[2])
        assertEquals(1, HostKeyHandover.list(JsonArray(listOf(good))).size)
        assertEquals(0, HostKeyHandover.list(JsonArray(listOf(good, JsonObject(good - "signature")))).size)
        assertEquals(0, HostKeyHandover.list(JsonArray(List(33) { good })).size)
        assertEquals(0, HostKeyHandover.list(null).size)
    }
}
