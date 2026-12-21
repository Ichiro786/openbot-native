package bot.openbot.nativeapp.protocol.openbot

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import java.security.*
import java.security.spec.InvalidKeySpecException
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

object TeamAuth {
    private val loneSurrogate = Regex("""\p{Cs}""")
    private val sha256 = Regex("""(?im)^a=fingerprint:sha-256\s+(.+)$""")
    private val random = SecureRandom()
    // Use the bundled provider consistently, including Android versions without platform Ed25519.
    private val provider by lazy { org.bouncycastle.jce.provider.BouncyCastleProvider() }

    fun importPrivateKey(encoded: ByteArray): PrivateKey = KeyFactory.getInstance("Ed25519", provider)
        .generatePrivate(java.security.spec.PKCS8EncodedKeySpec(encoded))

    fun transcript(
        hostId: String,
        sessionId: String,
        ticket: String,
        clientPublicKey: String,
        clientNonce: String,
        hostNonce: String?,
        clientFingerprint: String,
        hostFingerprint: String,
    ): String {
        val fields = listOf(hostId, sessionId, ticket, clientPublicKey, clientNonce,
            hostNonce.orEmpty(), clientFingerprint, hostFingerprint)
        require(fields.withIndex().all { (i, value) -> i == 5 || value.isNotEmpty() })
        val json = JsonArray((listOf("openbot-team-v2-auth") + fields).map(::JsonPrimitive)).toString()
        // JSON.stringify escapes unpaired UTF-16 surrogates but preserves valid pairs.
        return loneSurrogate.replace(json) { "\\u" + it.value.single().code.toString(16) }
    }

    fun fingerprint(sdp: String): String =
        sha256.find(sdp)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()
            ?: throw ProtocolError.MissingFingerprint()

    fun base64Url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun decodeBase64Url(text: String): ByteArray =
        Base64.getUrlDecoder().decode(text).also { require(base64Url(it) == text) }

    fun randomNonce(size: Int): String {
        require(size > 0)
        return base64Url(ByteArray(size).also(random::nextBytes))
    }

    // RFC 8410 SubjectPublicKeyInfo for Ed25519, followed by the 32 raw key bytes.
    private val prefix = byteArrayOf(0x30, 0x2a, 0x30, 5, 6, 3, 0x2b, 0x65, 0x70, 3, 0x21, 0)

    // An Ed25519 SPKI is 44 bytes, so its base64 fits on one 64-column PEM line.
    fun encodePublicKeyPem(key: PublicKey): String {
        val body = Base64.getEncoder().encodeToString(prefix + rawPublicKey(key))
        return "-----BEGIN PUBLIC KEY-----\n$body\n-----END PUBLIC KEY-----\n"
    }

    fun decodePublicKeyPem(pem: String): PublicKey {
        val normalized = pem.replace("\r\n", "\n").removeSuffix("\n")
        val body = normalized.substringAfter('\n').substringBefore('\n')
        require(body.length == 60)
        val bytes = Base64.getDecoder().decode(body)
        require(bytes.size == prefix.size + 32 && bytes.copyOf(prefix.size).contentEquals(prefix))
        val key = importPublicKey(bytes.copyOfRange(prefix.size, bytes.size))
        require(encodePublicKeyPem(key).trimEnd() == normalized)
        return key
    }

    fun generateKeyPair(): KeyPair = KeyPairGenerator.getInstance("Ed25519", provider).generateKeyPair()

    fun rawPublicKey(key: PublicKey): ByteArray {
        val encoded = requireNotNull(key.encoded)
        require(encoded.size == prefix.size + 32 && encoded.copyOf(prefix.size).contentEquals(prefix))
        return encoded.copyOfRange(prefix.size, encoded.size)
    }

    fun importPublicKey(raw: ByteArray): PublicKey {
        require(raw.size == 32)
        return KeyFactory.getInstance("Ed25519", provider).generatePublic(X509EncodedKeySpec(prefix + raw))
    }

    fun sign(key: PrivateKey, transcript: String): String = Signature.getInstance("Ed25519", provider).run {
        initSign(key)
        update(transcript.encodeToByteArray())
        base64Url(sign())
    }

    fun verify(publicKey: String, transcript: String, signature: String): Boolean {
        if (publicKey.length != 43 || signature.length != 86) return false
        return try {
            val key = importPublicKey(decodeBase64Url(publicKey))
            Signature.getInstance("Ed25519", provider).run {
                initVerify(key)
                update(transcript.encodeToByteArray())
                verify(decodeBase64Url(signature))
            }
        } catch (_: IllegalArgumentException) {
            false
        } catch (_: InvalidKeySpecException) {
            false
        } catch (_: InvalidKeyException) {
            false
        } catch (_: SignatureException) {
            false
        }
    }
}
