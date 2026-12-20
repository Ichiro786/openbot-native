package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull

/** One turn's observed work (shared/digest.ts TurnDigest), carried on a hidden `digest` row and shown under the reply. */
data class TurnDigest(
    val turnId: String,
    val durationMs: Long,
    val firstReplyMs: Long?,
    val tools: List<Tool>,
    val toolCalls: Int,
    val changed: List<String>,
    val added: List<String>,
    val deleted: List<String>,
    val memory: List<String>,
    val model: String?,
    val input: Long?,
    val output: Long?,
    val costUsd: Double?,
) {
    data class Tool(val name: String, val count: Int, val failed: Int, val sample: String?)

    val files: Int get() = changed.size + added.size + deleted.size

    /** "2m 10s · 14 tool calls · 3 files", the collapsed line. */
    fun summary(): String = listOfNotNull(
        duration(durationMs).takeIf { durationMs > 0 },
        toolCalls.takeIf { it > 0 }?.let { "$it tool ${if (it == 1) "call" else "calls"}" },
        files.takeIf { it > 0 }?.let { "$it ${if (it == 1) "file" else "files"}" },
        memory.size.takeIf { it > 0 }?.let { "memory updated" },
    ).joinToString(" · ").ifEmpty { "Reply details" }

    companion object {
        fun duration(ms: Long): String {
            val s = (ms / 1000).coerceAtLeast(0)
            return when {
                s < 1 -> "${ms}ms"
                s < 60 -> "${s}s"
                s < 3600 -> "${s / 60}m ${s % 60}s"
                else -> "${s / 3600}h ${(s % 3600) / 60}m"
            }
        }

        private fun JsonObject.strings(key: String) = arr(key)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

        fun from(o: JsonObject): TurnDigest? {
            val turnId = o.str("turnId") ?: return null
            val tools = o.arr("tools")?.mapNotNull { t ->
                val e = t as? JsonObject ?: return@mapNotNull null
                Tool(e.str("name") ?: return@mapNotNull null, e.int("count") ?: 0, e.int("failed") ?: 0, e.str("sample"))
            }.orEmpty()
            val files = o.obj("files")
            val usage = o.obj("usage")
            return TurnDigest(
                turnId = turnId,
                durationMs = o.long("durationMs") ?: 0,
                firstReplyMs = o.long("firstReplyMs"),
                tools = tools,
                toolCalls = o.int("toolCalls") ?: tools.sumOf { it.count },
                changed = files?.strings("changed").orEmpty(),
                added = files?.strings("added").orEmpty(),
                deleted = files?.strings("deleted").orEmpty(),
                memory = o.arr("memory")?.mapNotNull { (it as? JsonObject)?.let { m -> "${m.str("kind")} ${m.str("path")}" } }.orEmpty(),
                model = o.str("model"),
                input = usage?.long("input"),
                output = usage?.long("output"),
                costUsd = (usage?.get("costUsd") as? JsonPrimitive)?.doubleOrNull,
            )
        }
    }
}
