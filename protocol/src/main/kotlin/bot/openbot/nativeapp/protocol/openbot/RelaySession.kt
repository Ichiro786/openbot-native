package bot.openbot.nativeapp.protocol.openbot

import bot.openbot.nativeapp.protocol.Codec
import kotlinx.serialization.json.*
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.math.ec.rfc7748.X25519
import java.nio.ByteBuffer

/** team-relay.ts. These ephemeral fingerprints are authenticated by the normal signed Team transcript. */
class RelaySession : AutoCloseable {
    private val secret = Codec.randomBytes(32)
    val publicKey = ByteArray(32).also { X25519.generatePublicKey(secret, 0, it, 0) }
    val localFingerprint = "team-relay-v1:" + TeamAuth.base64Url(publicKey)
    lateinit var remoteFingerprint: String
        private set
    private var keys: ByteArray? = null
    private var txOffset = 0
    private var sent = 0L
    private var received = 0L

    fun bind(id: String, remote: ByteArray, client: Boolean = true) {
        require(remote.size == 32 && !::remoteFingerprint.isInitialized)
        remoteFingerprint = "team-relay-v1:" + TeamAuth.base64Url(remote)
        val context = buildJsonArray {
            add("openbot-team-relay-v1")
            add(id)
            add(if (client) localFingerprint else remoteFingerprint)
            add(if (client) remoteFingerprint else localFingerprint)
        }
        val shared = ByteArray(32)
        try {
            require(X25519.calculateAgreement(secret, 0, remote, 0, shared, 0))
            keys = Codec.hkdf(shared, "", context.toString(), 64)
            txOffset = if (client) 0 else 32
        } finally {
            secret.fill(0)
            shared.fill(0)
        }
    }

    fun encrypt(data: ByteArray) = record(data, true, sent++)
    fun decrypt(data: ByteArray) = record(data, false, received++)

    private fun record(data: ByteArray, sending: Boolean, sequence: Long): ByteArray {
        require(sequence < (1L shl 32))
        val nonce = ByteBuffer.allocate(12).putLong(4, sequence).array()
        val cipher = ChaCha20Poly1305()
        val key = KeyParameter(checkNotNull(keys), if (sending) txOffset else 32 - txOffset, 32)
        cipher.init(sending, AEADParameters(key, 128, nonce))
        val result = ByteArray(cipher.getOutputSize(data.size))
        val written = cipher.processBytes(data, 0, data.size, result, 0)
        cipher.doFinal(result, written)
        return result
    }

    override fun close() {
        keys?.fill(0)
        keys = null
        secret.fill(0)
    }
}
