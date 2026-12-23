package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.bouncycastle.asn1.ASN1Integer
import org.bouncycastle.asn1.DERSequence
import org.bouncycastle.crypto.hpke.HPKE
import org.bouncycastle.crypto.params.ECDomainParameters
import org.bouncycastle.crypto.params.ECPublicKeyParameters
import org.bouncycastle.jce.ECNamedCurveTable
import org.bouncycastle.jce.provider.BouncyCastleProvider
import org.bouncycastle.jce.spec.ECPublicKeySpec
import java.math.BigInteger
import java.security.KeyFactory
import java.security.Signature

data class CardSealKey(
    val keyId: String,
    val x: String,
    val y: String,
    val identity: String?,
    val signature: String?,
) {
    companion object {
        fun from(o: JsonObject): CardSealKey? {
            val keyId = o.str("keyId") ?: return null
            val x = o.str("x") ?: return null
            val y = o.str("y") ?: return null
            return CardSealKey(keyId, x, y, o.str("identity"), o.str("signature"))
        }
    }
}

data class SealedCardSecret(
    val keyId: String,
    val encapsulatedKey: String,
    val ciphertext: String,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("keyId", keyId)
        put("encapsulatedKey", encapsulatedKey)
        put("ciphertext", ciphertext)
    }
}

open class SealTrustError(
    message: String = "This server could not prove it is the one this app linked, so nothing was sent.",
) : Exception(message)

/**
 * HPKE P-256 / HKDF-SHA256 / AES-256-GCM sealing for SecretRequestCard values (shared/saved-secrets.ts & src/lib/card-seal.ts).
 * Secrets are sealed for the server's ephemeral P-256 key after verifying its ECDSA P-256 signature from the server's identity key.
 */
object CardSeal {
    private const val CARD_SECRET_INFO = "dusk bot card secret v1"
    private const val CARD_SECRET_LABEL = "openmausbot-card-secret-v1"
    private const val SEAL_KEY_LABEL = "openmausbot-seal-key-v1"
    private val provider = BouncyCastleProvider()
    private val curveSpec = ECNamedCurveTable.getParameterSpec("secp256r1")
    private val domain = ECDomainParameters(curveSpec.curve, curveSpec.g, curveSpec.n, curveSpec.h)

    fun cardSecretAad(
        keyId: String,
        botId: String,
        threadId: String,
        messageId: String,
        requestKey: String,
        remember: Boolean,
    ): ByteArray = listOf(
        CARD_SECRET_LABEL, keyId, botId, threadId, messageId, requestKey, if (remember) "save" else "once",
    ).joinToString("\n").toByteArray()

    fun sealKeySigningInput(key: CardSealKey, identity: String): ByteArray =
        listOf(SEAL_KEY_LABEL, identity, key.keyId, key.x, key.y).joinToString("\n").toByteArray()

    /** Verifies the server's ECDSA P-256 SHA-256 signature (IEEE P1363 r||s, base64url) over sealKeySigningInput. */
    fun verifySealKey(key: CardSealKey) {
        val identity = key.identity ?: throw SealTrustError()
        val sig = key.signature ?: throw SealTrustError()
        val parts = identity.split('.')
        if (parts.size != 2 || parts[0].isEmpty() || parts[1].isEmpty()) throw SealTrustError()
        val ok = runCatching {
            val x = BigInteger(1, Codec.unbase64(parts[0]))
            val y = BigInteger(1, Codec.unbase64(parts[1]))
            val point = curveSpec.curve.createPoint(x, y)
            val pub = KeyFactory.getInstance("EC", provider).generatePublic(ECPublicKeySpec(point, curveSpec))
            val rawSig = Codec.unbase64(sig)
            if (rawSig.size != 64) return@runCatching false
            val der = DERSequence(arrayOf(
                ASN1Integer(BigInteger(1, rawSig.copyOfRange(0, 32))),
                ASN1Integer(BigInteger(1, rawSig.copyOfRange(32, 64))),
            )).encoded
            val verifier = Signature.getInstance("SHA256withECDSA", provider)
            verifier.initVerify(pub)
            verifier.update(sealKeySigningInput(key, identity))
            verifier.verify(der)
        }.getOrDefault(false)
        if (!ok) throw SealTrustError()
    }

    fun sealCardSecret(
        value: String,
        key: CardSealKey,
        botId: String,
        threadId: String,
        messageId: String,
        requestKey: String,
        remember: Boolean,
    ): SealedCardSecret {
        verifySealKey(key)
        val plain = value.toByteArray()
        return try {
            val x = BigInteger(1, Codec.unbase64(key.x))
            val y = BigInteger(1, Codec.unbase64(key.y))
            val point = curveSpec.curve.createPoint(x, y)
            val pubParams = ECPublicKeyParameters(point, domain)
            val hpke = HPKE(HPKE.mode_base, HPKE.kem_P256_SHA256, HPKE.kdf_HKDF_SHA256, HPKE.aead_AES_GCM256)
            val aad = cardSecretAad(key.keyId, botId, threadId, messageId, requestKey, remember)
            val sender = hpke.setupBaseS(pubParams, CARD_SECRET_INFO.toByteArray())
            val ciphertext = sender.seal(aad, plain)
            SealedCardSecret(
                keyId = key.keyId,
                encapsulatedKey = Codec.base64url(sender.encapsulation),
                ciphertext = Codec.base64url(ciphertext),
            )
        } finally {
            plain.fill(0)
        }
    }
}
