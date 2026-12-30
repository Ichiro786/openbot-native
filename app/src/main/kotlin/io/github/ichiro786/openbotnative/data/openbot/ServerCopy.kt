package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

// instance-transfer-{v1,chunks-v1,full-copy-v1,large-v1}.ts and agent-import-{v1,v2}.ts
internal class CopyChoice(val agents: List<String>, val files: Boolean, val settings: Boolean, val history: Boolean, val channels: Boolean, val preferences: Boolean)
internal class CopyAgent(val key: String, val name: String, val detail: String, val exists: Boolean)
internal enum class CopyKind { Server, Agents }
/** What the host found in a file that was sent to it. Nothing is added until [Editors.addCopy]. */
internal class CopyPreview(val kind: CopyKind, val token: String, val agents: List<CopyAgent>, val channels: List<CopyAgent>, val settings: Boolean, val warnings: List<String>)
internal class CopyResult(val added: List<String>, val skipped: List<Pair<String, String>>, val signIn: List<String>, val warnings: List<String>)

internal class BrokenCopy : java.io.IOException("The copy arrived damaged")

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
internal fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).hex()
private const val CHUNKS = "instance-transfer-chunks-v1"
private const val FULL = "instance-transfer-full-copy-v1"
private const val LARGE = "instance-transfer-large-v1"

private fun JsonObject.words(key: String) = (get(key) as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }

/** Writes a copy of the chosen agents to [into]. Each part is checked against the digest that the host gave for it. */
internal suspend fun Editors.saveCopy(choice: CopyChoice, into: OutputStream, progress: (Float) -> Unit): List<String> {
    val body = buildJsonObject {
        put("agentIds", JsonArray(choice.agents.map(::JsonPrimitive)))
        put("includeFiles", choice.files)
        put("includeSettings", choice.settings)
        if (has(FULL) || has(LARGE)) {
            put("includeHistory", choice.history)
            put("includeChannelMessages", choice.channels)
            put("includeServerPreferences", choice.preferences)
        }
    }
    val copy = when {
        has(LARGE) -> post(LARGE, "instance-transfer-large/export/begin", body, wait = 600_000)
        has(FULL) -> post(FULL, "instance-transfer-full-copy/export/begin", body, wait = 600_000)
        else -> post(CHUNKS, "instance-transfer-chunks/export/begin", body, wait = 600_000)
    }.obj()
    val id = copy.string("exportId")
    try {
        val size = copy.count("size")
        val step = copy.count("chunkBytes").toInt()
        val digests = copy.words("chunks")
        if (step !in 1..(64 shl 20) || digests.size.toLong() != (size + step - 1) / step) malformed()
        val whole = MessageDigest.getInstance("SHA-256")
        digests.forEachIndexed { index, digest ->
            val part = fetch(CHUNKS, "instance-transfer-chunks/export/chunk", buildJsonObject { put("exportId", id); put("index", index) }, step)
            if (sha256(part) != digest) throw BrokenCopy()
            withContext(Dispatchers.IO) { into.write(part); whole.update(part) }
            progress((index + 1f) / digests.size)
        }
        if (whole.digest().hex() != copy.string("sha256")) throw BrokenCopy()
        return copy.words("warnings")
    } finally {
        withContext(NonCancellable) { runCatching { post(CHUNKS, "instance-transfer-chunks/export/done", buildJsonObject { put("exportId", id) }, wait = 5_000) } }
    }
}

private fun InputStream.part(size: Int): ByteArray {
    val bytes = ByteArray(size)
    java.io.DataInputStream(this).readFully(bytes)
    return bytes
}

/** Sends a file and answers what it holds. [open] is called twice, since the host asks for the digest first. */
internal suspend fun Editors.readCopy(kind: CopyKind, name: String, size: Long, open: () -> InputStream, progress: (Float) -> Unit): CopyPreview {
    require(size > 0)
    if (kind == CopyKind.Agents) {
        val upload = post("agent-import-v2", "agent-import/v2/open", buildJsonObject { put("size", size) }, true).obj().string("uploadId")
        withContext(Dispatchers.IO) { open() }.use { input ->
            var offset = 0L
            while (offset < size) {
                val bytes = withContext(Dispatchers.IO) { input.part(minOf(8L shl 20, size - offset).toInt()) }
                part("agent-import-v2", "agent-import/v2/chunk?upload=${segment(upload)}&offset=$offset", name, "application/zip", bytes)
                offset += bytes.size
                progress(offset.toFloat() / size)
            }
        }
        return post("agent-import-v2", "agent-import/v2/stage", buildJsonObject { put("uploadId", upload) }, wait = 300_000).obj().copyPreview(kind)
    }
    val digest = withContext(Dispatchers.IO) {
        val hash = MessageDigest.getInstance("SHA-256")
        open().use { input -> val buffer = ByteArray(1 shl 16); while (true) { val read = input.read(buffer); if (read < 0) break; hash.update(buffer, 0, read) } }
        hash.digest().hex()
    }
    val body = buildJsonObject { put("size", size); put("sha256", digest) }
    // A host answers the same upload again, with the parts it already has, after a lost connection.
    val upload = (if (has(LARGE)) post(LARGE, "instance-transfer-large/upload/begin", body, true) else post(CHUNKS, "instance-transfer-chunks/upload/begin", body, true)).obj()
    val id = upload.string("uploadId")
    val step = upload.count("chunkBytes")
    if (step !in 1L..(64L shl 20)) malformed()
    val done = (upload["received"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.longOrNull }.toSet()
    withContext(Dispatchers.IO) { open() }.use { input ->
        var index = 0L
        while (index * step < size) {
            val bytes = withContext(Dispatchers.IO) { input.part(minOf(step, size - index * step).toInt()) }
            if (index !in done) part(CHUNKS, "instance-transfer-chunks/upload/chunk?uploadId=${segment(id)}&index=$index&sha256=${sha256(bytes)}", name, "application/octet-stream", bytes)
            index++
            progress((index * step).coerceAtMost(size).toFloat() / size)
        }
    }
    return post(CHUNKS, "instance-transfer-chunks/upload/finish", buildJsonObject { put("uploadId", id) }, wait = 300_000).obj().copyPreview(kind)
}

internal fun JsonObject.copyPreview(kind: CopyKind): CopyPreview {
    fun JsonObject.detail() = listOf("skillCount" to "skills", "routineCount" to "routines", "memoryCount" to "memories", "fileCount" to "files")
        .mapNotNull { (key, word) -> (get(key) as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 }?.let { "$it $word" } }.joinToString().ifEmpty { text("title").orEmpty() }
    fun list(key: String) = if (get(key) is JsonArray) rows(key).map { CopyAgent(it.string("key"), it.string("name"), it.detail(), it.flagOr("nameExists")) } else emptyList()
    return CopyPreview(kind, string("token"), list("agents"), list("channels"), flagOr("hasSettings"), words("warnings"))
}
private fun JsonObject.flagOr(key: String) = get(key) == JsonPrimitive(true)

internal suspend fun Editors.addCopy(copy: CopyPreview, agents: List<String>, channels: List<String>, settings: Boolean, preferences: Boolean, zone: String): CopyResult {
    val body = buildJsonObject {
        put("token", copy.token)
        put("keys", JsonArray(agents.map(::JsonPrimitive)))
        if (copy.kind == CopyKind.Agents) put("channelKeys", JsonArray(channels.map(::JsonPrimitive))) else put("includeSettings", settings)
        if (copy.kind == CopyKind.Server && has(FULL)) put("includeServerPreferences", preferences)
        put("timezone", zone)
    }
    val result = when {
        copy.kind == CopyKind.Agents -> post("agent-import-v1", "agent-import/apply", body, true, 600_000)
        has(FULL) -> post(FULL, "instance-transfer-full-copy/apply", body, true, 600_000)
        else -> post("instance-transfer-v1", "instance-transfer/apply", body, true, 600_000)
    }.obj()
    return CopyResult(result.rows("agents").map { it.string("name") } + if (result["channels"] is JsonArray) result.rows("channels").map { "#" + it.string("name") } else emptyList(),
        result.rows("skipped").map { it.string("name") to it.string("reason") }, result.words("signIn"), result.words("warnings"))
}

internal suspend fun Editors.dropCopy(copy: CopyPreview) {
    if (copy.kind == CopyKind.Agents) post("agent-import-v1", "agent-import/discard", buildJsonObject { put("token", copy.token) }, true)
    else post("instance-transfer-v1", "instance-transfer/discard", buildJsonObject { put("token", copy.token) }, true)
}

// hermes-import-v1.ts: a Hermes folder on the server's own computer.
internal class HermesItem(val id: String, val title: String, val status: String, val reason: String?)
internal class HermesProfile(val key: String, val name: String, val agent: String?, val items: List<HermesItem>)
private val hermesKinds = mapOf("instructions" to "Instructions", "memories" to "Memories", "skills" to "Skills", "skill" to "Skill", "builtInSkills" to "Built-in skills", "mcpServer" to "MCP server", "routines" to "Routines",
    "routine" to "Routine", "terminal" to "Terminal", "gateway" to "Chat connections", "secrets" to "Keys and passwords", "history" to "Chat history")

/** Null when no Hermes folder is there. */
internal suspend fun Editors.hermes(): Pair<String, List<HermesProfile>>? = (post("hermes-import-v1", "hermes-import/read", wait = 120_000) as? JsonObject)?.let { row ->
    row.string("token") to row.rows("profiles").map { profile ->
        HermesProfile(profile.string("key"), profile.string("name"), (profile["agent"] as? JsonObject)?.text("name"), profile.rows("items").map { item ->
            HermesItem(item.string("id"), listOfNotNull(hermesKinds[item.string("kind")] ?: item.string("kind"), item.words("names").take(4).joinToString().ifEmpty { null }).joinToString(": "), item.string("status"), item.text("reason"))
        })
    }
}
internal suspend fun Editors.addHermes(token: String, profiles: Map<String, Set<String>>): CopyResult = post("hermes-import-v1", "hermes-import/apply", buildJsonObject {
    put("token", token)
    putJsonArray("profiles") { for ((key, allow) in profiles) addJsonObject { put("key", key); put("allow", JsonArray(allow.map(::JsonPrimitive))) } }
}, true, 600_000).obj().let { row -> CopyResult(row.rows("agents").map { it.string("name") }, row.rows("skipped").map { it.string("name") to it.string("reason") }, emptyList(), row.words("warnings")) }
