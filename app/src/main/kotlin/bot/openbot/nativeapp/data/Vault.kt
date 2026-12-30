package bot.openbot.nativeapp.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import bot.openbot.nativeapp.protocol.AccountGrant
import bot.openbot.nativeapp.protocol.Codec
import bot.openbot.nativeapp.protocol.InstaBoxLink
import bot.openbot.nativeapp.protocol.PendingSignIn
import bot.openbot.nativeapp.protocol.Place
import bot.openbot.nativeapp.protocol.RelaySecrets
import bot.openbot.nativeapp.protocol.SealTrustError
import bot.openbot.nativeapp.protocol.WireJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * [name]: what the person calls this workspace on this phone; its identity and address stay the workspace's own.
 * [instabox]: the owner's InstaBox machine this workspace runs on, and the key that resumes it.
 */
@Serializable
data class SavedPlace(
    val place: Place, val token: String, val relay: RelaySecrets? = null,
    val name: String? = null, val instabox: InstaBoxLink? = null,
    val sealIdentity: String? = null,
) {
    override fun toString() = "SavedPlace(redacted)"
    val shown: String get() = name?.trim()?.takeIf { it.isNotEmpty() } ?: place.label
}

@Serializable
data class VaultContents(
    val install: String,
    val places: List<SavedPlace> = emptyList(),
    val active: String? = null,
    val account: AccountGrant? = null,
    val pendingSignIn: PendingSignIn? = null,
    val voiceCall: VoiceCallConfig? = null,
    val speech: SpeechConfig? = null,
    val pushPrivateKey: String? = null,
    val sessions: Map<String, String> = emptyMap(),
    internal val autofill: Map<String, String> = emptyMap(),
) {
    override fun toString() = "VaultContents(redacted)"
}

internal class IdentityChange(val before: String, val after: String) : SealTrustError()

internal class VerifyIdentity(val workspace: String, val change: IdentityChange, val confirm: suspend () -> Unit) : SealTrustError()

internal fun VaultContents.replaceIdentity(pairing: SavedPlace, change: IdentityChange): VaultContents {
    val current = places.singleOrNull {
        it.place.id == pairing.place.id && it.token == pairing.token && it.sealIdentity == change.before
    } ?: throw SealTrustError()
    return copy(places = places.map { if (it === current) it.copy(sealIdentity = change.after) else it })
}

internal fun VaultContents.pinIdentity(pairing: SavedPlace, identity: String): VaultContents {
    val current = places.singleOrNull { it.place.id == pairing.place.id && it.token == pairing.token }
        ?: throw SealTrustError()
    if (current.sealIdentity == identity) return this
    if (current.sealIdentity != null) throw IdentityChange(current.sealIdentity, identity)
    return copy(places = places.map { if (it === current) it.copy(sealIdentity = identity) else it })
}

/**
 * Live voice calls through the person's own Gemini API key: the key stays in this sealed vault and goes only to
 * Gemini. [model] is one the key was shown to support (`bidiGenerateContent`); [voice] null is the model's default.
 */
@Serializable
data class VoiceCallConfig(val geminiKey: String, val model: String, val voice: String? = null) {
    override fun toString() = "VoiceCallConfig(redacted)"
}

/** Session tokens and relay private keys, sealed with an AES key that never leaves the Android Keystore. */
class Vault(context: Context) {
    private val file = File(context.noBackupFilesDir, "openbot-v1.bin")

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun open(raw: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, raw, 0, 12))
        return cipher.doFinal(raw, 12, raw.size - 12)
    }

    private suspend fun <T> access(block: () -> T): T = lock.withLock {
        withContext(Dispatchers.IO) {
            try { block() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: SealTrustError) { throw e }
            catch (e: Exception) { throw java.io.IOException("Could not access saved pairings") }
        }
    }

    private fun readLocked(): VaultContents {
        if (!file.exists()) return VaultContents(install = UUID.randomUUID().toString())
        return WireJson.decodeFromString(VaultContents.serializer(), String(open(file.readBytes())))
    }

    suspend fun read() = access { readLocked() }

    internal suspend fun autofill(key: String): Map<String, String>? = access {
        readLocked().autofill[key]?.let {
            val plain = open(java.util.Base64.getDecoder().decode(it))
            try { WireJson.decodeFromString<Map<String, String>>(plain.decodeToString()) }
            finally { plain.fill(0) }
        }
    }

    internal suspend fun rememberForm(server: String, key: String, values: Map<String, String>?) {
        update {
            require(server in it.sessions && key.startsWith("$server:"))
            val next = if (values == null) it.autofill - key else {
                val plain = WireJson.encodeToString(values).toByteArray()
                try { it.autofill + (key to java.util.Base64.getEncoder().encodeToString(seal(plain))) }
                finally { plain.fill(0) }
            }
            it.copy(autofill = next)
        }
    }

    /** Only called from the confirmed recovery dialog. Never replace an unreadable vault on update. */
    suspend fun reset() = access {
        java.nio.file.Files.deleteIfExists(File(file.parentFile, "openbot-v1.tmp").toPath())
        java.nio.file.Files.deleteIfExists(file.toPath())
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(ALIAS)
    }

    suspend fun update(change: (VaultContents) -> VaultContents): VaultContents = access {
        val next = change(readLocked())
        val temp = File(file.parentFile, "openbot-v1.tmp")
        try {
            temp.writeBytes(seal(WireJson.encodeToString(VaultContents.serializer(), next).toByteArray()))
            java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        } finally {
            temp.delete()
        }
        next
    }

    companion object {
        // The background FCM service and the activity access the same file.
        private val lock = Mutex()
        private const val ALIAS = "io.github.ichiro786.openbotnative.sessions.v1"
        fun newRelaySecrets(): RelaySecrets = Codec.createRelaySecrets()
    }
}
