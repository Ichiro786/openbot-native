package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.net.URLEncoder

/** A message waiting for the bot's running turn (shared/wire.ts BotQueuedMessages): steer it in now, or take it back. */
data class QueuedItem(val queueId: String, val text: String, val why: String?, val expectedTurn: String? = null,
    /** Files that the waiting message carries. */
    val attachments: List<String> = emptyList()) {
    companion object {
        /** threadId → its queue, as the snapshot's `botQueuedMessages` and the `bot.queued` frame carry it. */
        fun parse(o: JsonObject?): Map<String, List<QueuedItem>> = o?.entries?.associate { (threadId, list) ->
            threadId to (list as? JsonArray)?.mapNotNull { item ->
                val e = item as? JsonObject ?: return@mapNotNull null
                QueuedItem(e.str("queueId") ?: return@mapNotNull null, e.str("text").orEmpty(), e.str("why"))
            }.orEmpty()
        }?.filterValues { it.isNotEmpty() }.orEmpty()
    }
}

/** The ways a message sent while the bot works meets the running turn (shared/follow-up.ts FOLLOW_UPS). */
object FollowUp {
    const val STEER = "steer"
    const val QUEUE = "queue"
    const val RESTART = "restart"
}

private fun enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

/** DELETE /api/bots/:id/queue/:queueId: takes a waiting message back. */
suspend fun WorkspaceClient.cancelQueued(botId: String, threadId: String, queueId: String) {
    request("DELETE", "/api/bots/${enc(botId)}/queue/${enc(queueId)}", buildJsonObject { put("threadId", threadId) })
}

/** POST /api/bots/:id/queue/:queueId/steer: steers the queue into the running turn without stopping it. */
suspend fun WorkspaceClient.steerQueued(botId: String, threadId: String, queueId: String): JsonObject =
    request("POST", "/api/bots/${enc(botId)}/queue/${enc(queueId)}/steer", buildJsonObject { put("threadId", threadId) }) as? JsonObject
        ?: JsonObject(emptyMap())

suspend fun WorkspaceClient.steerRoomQueued(roomId: String, threadId: String, queueId: String): JsonObject =
    request("POST", "/api/groups/${enc(roomId)}/queue/${enc(queueId)}/steer",
        buildJsonObject { put("threadId", threadId) }) as? JsonObject ?: JsonObject(emptyMap())
