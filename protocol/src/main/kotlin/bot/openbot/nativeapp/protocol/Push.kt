package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import org.bouncycastle.math.ec.rfc7748.X25519
import kotlinx.serialization.json.put

/**
 * A data-only FCM push from the workspace (server/mobile/push.ts fcmMessage, for an app that draws its own): who
 * wrote, in which conversation, never what was said. `read` takes a conversation's notification away.
 */
data class PushPayload(
    val kind: String,
    val id: String,
    val botId: String,
    val botName: String,
    val threadId: String,
    val groupId: String?,
    val requestId: String?,
    val badge: Int?,
    val environmentId: String? = null,
    val sealed: String? = null,
) {
    val isRead get() = kind == READ

    fun clears(latest: String?) = isRead && id.isNotBlank() && id == latest

    /** A bad or missing preview never prevents the generic notification. */
    fun preview(privateKey: String): String? {
        val box = sealed ?: return null
        return runCatching {
            val raw = Codec.unbase64(box)
            require(raw.size > 60)
            val shared = ByteArray(32)
            check(X25519.calculateAgreement(Codec.unbase64(privateKey), 0, raw, 0, shared, 0))
            val key = Codec.hkdf(shared, "OpenBot-push-preview-v1", "seal", 32)
            Codec.unsealRaw(key, "", raw.copyOfRange(32, raw.size)).decodeToString(throwOnInvalidSequence = true)
        }.getOrNull()
    }

    /** The line the notification shows: an ask reads as one, everything else as a message. */
    val line: String get() = when {
        requestId != null || kind == "approval" || kind == "question" -> "Needs your answer"
        kind == "done" || kind == "turn.done" -> "Finished"
        else -> "New message"
    }

    companion object {
        const val READ = "read"

        fun from(data: Map<String, String>): PushPayload? {
            if (data["OpenBot"] != "1") return null
            val kind = data["kind"] ?: return null
            val threadId = data["threadId"]?.takeIf { it.isNotBlank() } ?: return null
            return PushPayload(
                kind = kind,
                sealed = data["sealed"],
                id = data["id"].orEmpty(),
                botId = data["botId"].orEmpty(),
                botName = data["botName"]?.takeIf { it.isNotBlank() } ?: "OpenBot",
                threadId = threadId,
                groupId = data["groupId"]?.takeIf { it.isNotBlank() },
                requestId = data["requestId"]?.takeIf { it.isNotBlank() },
                badge = data["badge"]?.toIntOrNull(),
                environmentId = data["environmentId"]?.takeIf { it.isNotBlank() },
            )
        }
    }
}

fun previewPublicKey(privateKey: String): String {
    val publicKey = ByteArray(32)
    X25519.generatePublicKey(Codec.unbase64(privateKey), 0, publicKey, 0)
    return Codec.base64url(publicKey)
}

/** Only trust an existing key when this process already registered the same session, token and key. */
suspend fun WorkspaceClient.registerPush(token: String, previewKey: String, checkExisting: Boolean = false): Boolean {
    if (checkExisting) {
        val status = request("GET", "/api/mobile/device") as? JsonObject
        if (status?.bool("previewKey") == true) return status.bool("delivering") == true
    }
    val answer = request("PUT", "/api/mobile/push", buildJsonObject {
        put("service", "fcm")
        put("token", token)
        put("draws", true)
        put("previewKey", previewKey)
    }) as? JsonObject
    return answer?.bool("delivering") == true
}

suspend fun WorkspaceClient.mobilePresence(away: Boolean, threadId: String?) {
    request("PUT", "/api/mobile/presence", buildJsonObject {
        put("away", away)
        put("threadId", threadId.takeUnless { away })
    }, timeoutMs = 4_000)
}

/** DELETE /api/mobile/push: no more pushes to this phone. */
suspend fun WorkspaceClient.unregisterPush() { request("DELETE", "/api/mobile/push") }
