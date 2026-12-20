package bot.openbot.nativeapp.protocol

import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object Codec {
    private val random = SecureRandom()

    fun base64url(bytes: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun unbase64(value: String): ByteArray = Base64.getDecoder().decode(
        value.replace('-', '+').replace('_', '/').let { it + "=".repeat((4 - it.length % 4) % 4) },
    )

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun sha256(bytes: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256hex(value: String): String = hex(sha256(value.toByteArray()))

    fun randomBytes(size: Int): ByteArray = ByteArray(size).also(random::nextBytes)

    fun randomToken(): String = base64url(randomBytes(32))

    fun hkdf(ikm: ByteArray, salt: String, info: String, length: Int): ByteArray {
        val extract = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(salt.toByteArray().let { if (it.isEmpty()) ByteArray(32) else it }, "HmacSHA256")) }
        val prk = extract.doFinal(ikm)
        val expand = Mac.getInstance("HmacSHA256").apply { init(SecretKeySpec(prk, "HmacSHA256")) }
        val out = java.io.ByteArrayOutputStream()
        var block = ByteArray(0)
        var counter = 1
        while (out.size() < length) {
            expand.update(block)
            expand.update(info.toByteArray())
            expand.update(counter.toByte())
            block = expand.doFinal()
            out.write(block)
            counter++
        }
        return out.toByteArray().copyOf(length)
    }

    /** iv (12), ciphertext, tag (16): the layout WebCrypto's AES-GCM gives the desktop and the link agent. */
    fun sealRaw(key: ByteArray, aad: String, plain: ByteArray): ByteArray {
        val iv = randomBytes(12)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD(aad.toByteArray())
        return iv + cipher.doFinal(plain)
    }

    fun seal(key: ByteArray, aad: String, plain: ByteArray): String = base64url(sealRaw(key, aad, plain))

    fun unsealRaw(key: ByteArray, aad: String, raw: ByteArray): ByteArray {
        require(raw.size >= 29) { "invalid sealed value" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, raw.copyOfRange(0, 12)))
        cipher.updateAAD(aad.toByteArray())
        return cipher.doFinal(raw, 12, raw.size - 12)
    }

    fun unseal(key: ByteArray, aad: String, sealed: String): ByteArray = unsealRaw(key, aad, unbase64(sealed))

    private val PKCS8_PREFIX = byteArrayOf(0x30, 0x2e, 0x02, 0x01, 0x00, 0x30, 0x05, 0x06, 0x03, 0x2b, 0x65, 0x6e, 0x04, 0x22, 0x04, 0x20)

    /** A private key is kept as RFC 8410 PKCS#8, the form the web phone app exports, so either app reads the other's keys. */
    fun createRelaySecrets(): RelaySecrets {
        val priv = ByteArray(X25519.SCALAR_SIZE).also { X25519.generatePrivateKey(random, it) }
        val pub = ByteArray(X25519.POINT_SIZE).also { X25519.generatePublicKey(priv, 0, it, 0) }
        return RelaySecrets(priv = base64url(PKCS8_PREFIX + priv), pub = base64url(pub), token = randomToken())
    }

    fun deviceChannelKey(priv: String, agentPub: String, channel: String): ByteArray {
        val pkcs8 = unbase64(priv)
        require(pkcs8.size == PKCS8_PREFIX.size + 32 && pkcs8.copyOfRange(0, PKCS8_PREFIX.size).contentEquals(PKCS8_PREFIX)) { "invalid relay key" }
        val shared = ByteArray(X25519.POINT_SIZE)
        check(X25519.calculateAgreement(pkcs8, PKCS8_PREFIX.size, unbase64(agentPub), 0, shared, 0)) { "invalid agent key" }
        return hkdf(shared, "omb-link-v1|$channel", "seal", 32)
    }
}

@kotlinx.serialization.Serializable
data class RelaySecrets(val priv: String, val pub: String, val token: String) {
    override fun toString() = "RelaySecrets(redacted)"
}
