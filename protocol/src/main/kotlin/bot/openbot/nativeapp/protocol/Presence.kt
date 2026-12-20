package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * `POST /api/presence/active`: the person opened or used the app, with [threadId] open. The workspace uses it for the
 * owner's "back" brief, the time zone and language its own lines are written in, and which chat is in front of them.
 * Only the owner's pings are recorded; a guest's are answered and ignored, so sending one is always safe.
 */
suspend fun WorkspaceClient.presence(timeZone: String?, language: String?, threadId: String?) {
    request("POST", "/api/presence/active", buildJsonObject {
        put("source", "phone")
        timeZone?.let { put("timeZone", it) }
        language?.let { put("language", it) }
        threadId?.let { put("threadId", it) }
    })
}

/** When a presence ping is due: on every change of open chat, and otherwise at most once per [PresenceGate.EVERY_MS]. */
class PresenceGate {
    private var lastAt = Long.MIN_VALUE / 2
    private var lastThread: String? = null

    @Synchronized
    fun due(threadId: String?, now: Long): Boolean {
        if (threadId == lastThread && now - lastAt < EVERY_MS) return false
        lastAt = now
        lastThread = threadId
        return true
    }

    companion object {
        const val EVERY_MS = 60_000L
    }
}
