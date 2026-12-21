package bot.openbot.nativeapp.protocol.openbot

import org.junit.Assert.*
import org.junit.Test

class TeamAuthTest {
    @Test fun pemUsesEd25519SpkiAndRejectsOtherEncodings() {
        val key = TeamAuth.generateKeyPair().public
        val body = java.util.Base64.getEncoder().encodeToString(key.encoded)
        val pem = "-----BEGIN PUBLIC KEY-----\n$body\n-----END PUBLIC KEY-----\n"
        // Auth API requiredText trims the ticket claim. The host compares auth-init byte for byte.
        assertEquals(pem.trimEnd(), TeamAuth.encodePublicKeyPem(key))
        for (valid in listOf(pem, pem.trimEnd(), pem.replace("\n", "\r\n"))) {
            assertArrayEquals(key.encoded, TeamAuth.decodePublicKeyPem(valid).encoded)
        }
        for (bad in listOf(pem.replace("PUBLIC", "PRIVATE"), pem + pem, pem.replace(body, body.drop(4)),
            pem.replace(body, "AAAA" + body.drop(4)), pem.replace("=\n", "\n"))) {
            assertThrows(IllegalArgumentException::class.java) { TeamAuth.decodePublicKeyPem(bad) }
        }
    }

    @Test fun transcriptMatchesStringify() {
        assertEquals(
            """["openbot-team-v2-auth","h","s","a\"\\/\b\f\n\r\t\u000b\u001f","k","c","","é😀","x\ud800"]""",
            TeamAuth.transcript("h", "s", "a\"\\/\b\u000c\n\r\t\u000b\u001f", "k", "c", null, "é😀", "x\ud800")
        )
        fun build(f: List<String>) = TeamAuth.transcript(f[0], f[1], f[2], f[3], f[4], f[5], f[6], f[7])
        val fields = listOf("h", "s", "t", "k", "c", "n", "cf", "hf")
        assertEquals("""["openbot-team-v2-auth","h","s","t","k","c","n","cf","hf"]""", build(fields))
        for (i in fields.indices) {
            val changed = fields.toMutableList().apply { set(i, "") }
            if (i == 5) assertTrue(build(changed).contains(",\"\","))
            else assertThrows(IllegalArgumentException::class.java) { build(changed) }
        }
    }

    @Test fun firstSha256Fingerprint() {
        val sdp = "v=0\r\na=fingerprint:sha-1 ff\r\nA=Fingerprint:SHA-256\t aa:bC  \r\na=fingerprint:sha-256 dd"
        assertEquals("AA:BC", TeamAuth.fingerprint(sdp))
        assertEquals("FF", TeamAuth.fingerprint("v=0\na=fingerprint:sha-256 ff"))
        for (bad in listOf("", "xa=fingerprint:sha-256 ab", "a=fingerprint:sha-1 aa", "a=fingerprint:sha-256   ")) {
            assertThrows(ProtocolError.MissingFingerprint::class.java) { TeamAuth.fingerprint(bad) }
        }
    }

    @Test fun strictBase64UrlAndNonce() {
        val bytes = byteArrayOf(-5, -1)
        assertEquals("-_8", TeamAuth.base64Url(bytes))
        assertArrayEquals(bytes, TeamAuth.decodeBase64Url("-_8"))
        assertArrayEquals(byteArrayOf(), TeamAuth.decodeBase64Url(""))
        for (bad in listOf("-_8=", "+/8", "a", "-_9", "AB", "AA\n")) {
            assertThrows(IllegalArgumentException::class.java) { TeamAuth.decodeBase64Url(bad) }
        }
        val nonce = TeamAuth.randomNonce(17)
        assertEquals(17, TeamAuth.decodeBase64Url(nonce).size)
        assertNotEquals(nonce, TeamAuth.randomNonce(17))
        assertThrows(IllegalArgumentException::class.java) { TeamAuth.randomNonce(0) }
    }

    @Test fun ed25519WireRoundTripAndTamper() {
        val keys = TeamAuth.generateKeyPair()
        val raw = TeamAuth.rawPublicKey(keys.public)
        assertEquals(32, raw.size)
        assertArrayEquals(keys.public.encoded, TeamAuth.importPublicKey(raw).encoded)
        val publicKey = TeamAuth.base64Url(raw)
        val message = TeamAuth.transcript("h", "s", "ticket", publicKey, "c", "n", "cf", "hf")
        val signature = TeamAuth.sign(keys.private, message)
        assertEquals(64, TeamAuth.decodeBase64Url(signature).size)
        assertTrue(TeamAuth.verify(publicKey, message, signature))
        assertFalse(TeamAuth.verify(publicKey, message + "!", signature))
        assertFalse(TeamAuth.verify(publicKey, message, TeamAuth.base64Url(ByteArray(64) { -1 })))
        assertFalse(TeamAuth.verify(publicKey, message, "bad="))
        assertFalse(TeamAuth.verify("AA", message, signature))
        for (size in listOf(31, 33)) {
            assertThrows(IllegalArgumentException::class.java) { TeamAuth.importPublicKey(ByteArray(size)) }
        }
    }
}
