package bot.openbot.nativeapp.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import bot.openbot.nativeapp.protocol.Codec
import bot.openbot.nativeapp.protocol.Outbox
import bot.openbot.nativeapp.protocol.Snapshot
import bot.openbot.nativeapp.protocol.WireJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** What a workspace keeps on the phone between launches: its last conversations, to show while it wakes, and the messages waiting for it. */
interface PlaceStore {
    suspend fun snapshot(): Snapshot?
    suspend fun saveSnapshot(snapshot: Snapshot)
    suspend fun outbox(): Outbox
    suspend fun saveOutbox(outbox: Outbox)
    suspend fun clear()
    suspend fun connectionLog(): String? = null
    suspend fun saveConnectionLog(text: String) {}
}

/**
 * Each place's files, sealed with an AES key that never leaves the Android Keystore, in no-backup storage: chats and
 * unsent messages stay on this phone.
 */
class SealedPlaceStore(context: Context, placeId: String, pairing: ByteArray? = null) : PlaceStore {
    private val root = File(context.noBackupFilesDir, "places/" + Codec.sha256(placeId.toByteArray()).joinToString("") { "%02x".format(it) }.take(32))
    private val dir = if (pairing == null) root else File(root, Codec.sha256(pairing).joinToString("") { "%02x".format(it) })

    suspend fun clearSnapshot() = lock.withLock {
        withContext(Dispatchers.IO) { java.nio.file.Files.deleteIfExists(File(dir, "snapshot.bin").toPath()) }
    }

    // Parsing and writing out the kept workspace are the biggest single pieces of work at a cold start: off the main thread.
    override suspend fun snapshot(): Snapshot? = read("snapshot.bin")?.let { text ->
        withContext(Dispatchers.Default) { traced("theme.snapshot.parse") { runCatching { Snapshot.from(WireJson.parseToJsonElement(text).jsonObject) }.getOrNull() } }
    }

    override suspend fun saveSnapshot(snapshot: Snapshot) = write("snapshot.bin", withContext(Dispatchers.Default) { snapshot.toJson().toString() })

    override suspend fun outbox(): Outbox {
        adopt()
        return read("outbox.bin").let { withContext(Dispatchers.Default) { Outbox.decode(it) } }
    }

    /**
     * Pairing again gives this phone a new key and so a new folder. Bring over what was never sent (the place's ID already
     * says that it is the same person on the same server), then drop the old folder.
     */
    private suspend fun adopt() = lock.withLock {
        withContext(Dispatchers.IO) {
            if (dir == root) return@withContext
            for (old in root.listFiles { file -> file.isDirectory && file.name != dir.name }.orEmpty()) {
                val kept = File(old, "outbox.bin")
                if (kept.exists()) {
                    val items = runCatching { Outbox.decode(String(open(kept.readBytes()))).items }.getOrNull() ?: continue
                    val own = File(dir, "outbox.bin").takeIf { it.exists() }?.let { Outbox.decode(String(open(it.readBytes()))).items }.orEmpty()
                    writeLocked("outbox.bin", Outbox(items + own).encode())
                }
                old.deleteRecursively()
            }
        }
    }

    /** Ends what the phone keeps of the server, except the messages that it never took. */
    suspend fun clearChats() = lock.withLock {
        screenReads = null
        withContext(Dispatchers.IO) {
            dir.listFiles().orEmpty().filter { it.name != "outbox.bin" }.forEach { it.delete() }
        }
    }

    override suspend fun saveOutbox(outbox: Outbox) = if (outbox.isEmpty) remove("outbox.bin") else
        lock.withLock { writeLocked("outbox.bin", withContext(Dispatchers.Default) { outbox.encode() }) }

    override suspend fun connectionLog(): String? = read("log.bin")

    override suspend fun saveConnectionLog(text: String) = write("log.bin", text)

    override suspend fun clear() = lock.withLock {
        screenReads = null
        withContext(Dispatchers.IO) { dir.deleteRecursively(); Unit }
    }

    internal suspend fun archiveOverrides() = read("archive.bin")?.let {
        kotlinx.serialization.json.Json.parseToJsonElement(it) as? kotlinx.serialization.json.JsonObject
    }.orEmpty().mapNotNull { (id, value) ->
        (value as? kotlinx.serialization.json.JsonPrimitive)?.content?.toBooleanStrictOrNull()?.let { id to it }
    }.toMap()

    internal suspend fun saveArchiveOverrides(values: Map<String, Boolean>) =
        write("archive.bin", kotlinx.serialization.json.JsonObject(values.mapValues {
            kotlinx.serialization.json.JsonPrimitive(it.value)
        }).toString())

    private var screenReads: LinkedHashMap<String, kotlinx.serialization.json.JsonElement>? = null

    private suspend fun screenReadIndex() = screenReads ?: LinkedHashMap(
        read("screens.bin")?.let { text ->
            withContext(Dispatchers.Default) { runCatching { WireJson.parseToJsonElement(text).jsonObject }.getOrNull() }
        }.orEmpty()
    ).also { screenReads = it }

    internal suspend fun screenRead(key: String) = screenReadIndex()[key]

    internal suspend fun saveScreenRead(key: String, data: kotlinx.serialization.json.JsonElement) {
        val index = screenReadIndex()
        if (index[key] == data) return
        val size = withContext(Dispatchers.Default) { data.toString().length }
        if (size > 512 * 1024) return
        index.remove(key)
        index[key] = data
        val text = withContext(Dispatchers.Default) {
            while (index.size > 16) index.remove(index.keys.first())
            var encoded = kotlinx.serialization.json.JsonObject(index).toString()
            while (encoded.length > 1024 * 1024) {
                index.remove(index.keys.first())
                encoded = kotlinx.serialization.json.JsonObject(index).toString()
            }
            encoded
        }
        write("screens.bin", text)
    }

    internal suspend fun removeAdminScreenReads() {
        val index = screenReadIndex()
        val changed = index.keys.removeAll { key ->
            key.startsWith("connector:") || key.startsWith("/v1/admin/") || key == "/v1/agents/status" || key == "/v1/mcp-servers"
        }
        if (changed) write("screens.bin", withContext(Dispatchers.Default) { kotlinx.serialization.json.JsonObject(index).toString() })
    }

    private suspend fun read(name: String): String? = lock.withLock {
        withContext(Dispatchers.IO) {
            val file = File(dir, name)
            if (!file.exists()) return@withContext null
            runCatching { String(open(file.readBytes())) }.getOrNull()
        }
    }

    private suspend fun write(name: String, text: String) = lock.withLock { writeLocked(name, text) }

    private suspend fun writeLocked(name: String, text: String) {
        withContext(Dispatchers.IO) {
            dir.mkdirs()
            val temp = File(dir, "$name.tmp")
            temp.writeBytes(seal(text.toByteArray()))
            java.nio.file.Files.move(temp.toPath(), File(dir, name).toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            Unit
        }
    }

    private suspend fun remove(name: String) = lock.withLock { withContext(Dispatchers.IO) { File(dir, name).delete(); Unit } }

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

    private companion object {
        // Separate instances can overlap while switching or forgetting a place.
        val lock = Mutex()
        const val ALIAS = "theme.places.v1"
    }
}
