package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Official routine Duplicate: POST /api/routines with a paused copy, no run/state fields. */
object RoutineDuplicate {
    private val keep = listOf(
        "prompt", "target", "botId", "groupId", "runOn", "modelSelection", "fallback", "schedule",
        "durationMinutes", "timeoutMinutes", "catchUpMinutes", "overlap", "continuity", "runOnStartup",
        "checks", "access", "deliver", "chain", "attachments", "probe", "timing",
    )

    fun input(source: Routine): JsonObject = buildJsonObject {
        val suffix = " copy"
        put("name", source.name.trim().take(80 - suffix.length) + suffix)
        for (key in keep) source.raw[key]?.let { put(key, it) }
        if ("prompt" !in source.raw) put("prompt", source.prompt)
        if ("botId" !in source.raw && source.botId.isNotBlank()) put("botId", source.botId)
        put("enabled", false)
    }
}

suspend fun WorkspaceClient.duplicateRoutine(source: Routine): Routine? =
    (request("POST", "/api/routines", RoutineDuplicate.input(source)) as? JsonObject)
        ?.obj("routine")?.let(Routine::from)

/** Voice-input choices that follow the person (shared/voice-input-sync.ts), via /api/config. */
data class SyncedVoiceInput(
    val engine: String = "system",
    val language: String = "",
    val models: Map<String, String> = emptyMap(),
    val realtime: Boolean = true,
    val compatBaseUrl: String = "",
    val cleanupOn: Boolean = false,
    val cleanupInstanceId: String = "",
    val cleanupModel: String = "",
    val at: Long = 0,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("engine", engine.take(40)); put("language", language.take(35))
        put("models", JsonObject(models.entries.take(20).associate { it.key.take(40) to JsonPrimitive(it.value.take(200)) }))
        put("realtime", realtime); put("compatBaseUrl", compatBaseUrl.take(2000))
        put("cleanup", buildJsonObject {
            put("on", cleanupOn); put("instanceId", cleanupInstanceId.take(200)); put("model", cleanupModel.take(500))
        })
        put("at", at)
    }

    companion object {
        fun from(o: JsonObject?): SyncedVoiceInput? {
            if (o == null) return null
            val cleanup = o.obj("cleanup")
            return SyncedVoiceInput(
                engine = o.str("engine")?.take(40)?.ifBlank { "system" } ?: "system",
                language = o.str("language")?.take(35).orEmpty(),
                models = o.obj("models")?.entries?.take(20)?.mapNotNull { (k, v) ->
                    (v as? JsonPrimitive)?.content?.take(200)?.let { k.take(40) to it }
                }?.toMap().orEmpty(),
                realtime = o.bool("realtime") != false,
                compatBaseUrl = o.str("compatBaseUrl")?.take(2000).orEmpty(),
                cleanupOn = cleanup?.bool("on") == true,
                cleanupInstanceId = cleanup?.str("instanceId")?.take(200).orEmpty(),
                cleanupModel = cleanup?.str("model")?.take(500).orEmpty(),
                at = o.long("at") ?: 0,
            )
        }
    }
}

suspend fun WorkspaceClient.voiceInput(): SyncedVoiceInput? =
    SyncedVoiceInput.from((request("GET", "/api/config") as? JsonObject)?.obj("voiceInput"))

suspend fun WorkspaceClient.putVoiceInput(value: SyncedVoiceInput) {
    request("PUT", "/api/config", buildJsonObject { put("voiceInput", value.toJson()) })
}

/** A pairing link from a newer app, apart from a broken one. */
fun pairingLinkIsNewer(input: String): Boolean {
    val value = Links.appLinkFromUniversal(input) ?: input.trim()
    val version = Links.mobileLinkVersionOf(value) ?: return false
    return version > MOBILE_LINK_VERSION
}

/** Chat auto-scroll: follow new/live items only while pinned to latest (reverse list index 0).
 *  Scrolling up even one message unpins; an insertion shifting indices without a user scroll does not. */
object ScrollAnchor {
    fun pinned(firstVisibleIndex: Int, firstVisibleOffset: Int): Boolean =
        firstVisibleIndex == 0 && firstVisibleOffset < 64
    fun nextPinned(wasPinned: Boolean, userScrolling: Boolean, firstVisibleIndex: Int, firstVisibleOffset: Int): Boolean =
        if (userScrolling || pinned(firstVisibleIndex, firstVisibleOffset)) pinned(firstVisibleIndex, firstVisibleOffset) else wasPinned
    fun shouldFollow(pinned: Boolean): Boolean = pinned
}
