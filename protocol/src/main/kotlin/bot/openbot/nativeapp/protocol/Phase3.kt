package bot.openbot.nativeapp.protocol

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

private fun p3Enc(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

// --- 1. Voice, TTS, STT, Live Calls ---

data class TtsVoice(
    val id: String,
    val name: String,
    val provider: String? = null,
    val description: String? = null,
    val previewUrl: String? = null,
    val shared: Boolean = false,
    val publicOwnerId: String? = null,
) {
    companion object {
        fun from(o: JsonObject): TtsVoice? {
            val id = o.str("id") ?: o.str("voiceId") ?: return null
            return TtsVoice(
                id = id,
                name = o.str("name") ?: o.str("label") ?: id,
                provider = o.str("provider"),
                description = o.str("description"),
                previewUrl = o.str("previewUrl"),
                shared = o.bool("shared") == true,
                publicOwnerId = o.str("publicOwnerId"),
            )
        }
    }
}

data class TtsPrepareAnswer(val ready: Boolean, val utterances: List<String>) {
    companion object {
        fun from(o: JsonObject): TtsPrepareAnswer = TtsPrepareAnswer(
            ready = o.bool("ready") == true,
            utterances = o.arr("utterances")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
        )
    }
}

data class SpokenAudio(val mime: String, val bytes: ByteArray)

data class LiveCallInfo(
    val callId: String,
    val botId: String,
    val botName: String,
    val threadId: String,
    val client: String? = null,
    val startedAt: Long = 0L,
) {
    companion object {
        fun from(o: JsonObject): LiveCallInfo? {
            val id = o.str("callId") ?: o.str("id") ?: return null
            return LiveCallInfo(
                callId = id,
                botId = o.str("botId").orEmpty(),
                botName = o.str("botName").orEmpty(),
                threadId = o.str("threadId").orEmpty(),
                client = o.str("client"),
                startedAt = o.long("startedAt") ?: 0L,
            )
        }
    }
}

data class LiveSessionAnswer(val call: LiveCallInfo?, val answerSdp: String?)

data class LiveSettings(
    val provider: String = "openai",
    val voice: String = "",
    val readTypedReplies: Boolean = false,
    val idleMinutes: Int = 5,
) {
    companion object {
        fun from(o: JsonObject): LiveSettings = LiveSettings(
            provider = o.str("provider") ?: "openai",
            voice = o.str("voice").orEmpty(),
            readTypedReplies = o.bool("readTypedReplies") == true,
            idleMinutes = o.int("idleMinutes") ?: 5,
        )
    }
}

suspend fun WorkspaceClient.ttsVoices(query: String? = null, current: String? = null): List<TtsVoice> {
    val params = listOfNotNull(
        query?.takeIf { it.isNotBlank() }?.let { "q=${p3Enc(it)}" },
        current?.takeIf { it.isNotBlank() }?.let { "current=${p3Enc(it)}" },
    )
    val path = "/api/tts/voices" + if (params.isEmpty()) "" else "?${params.joinToString("&")}"
    return (request("GET", path) as? JsonObject)
        ?.arr("voices")?.mapNotNull { (it as? JsonObject)?.let(TtsVoice::from) }.orEmpty()
}

suspend fun WorkspaceClient.ttsPrepare(text: String, voiceId: String? = null): TtsPrepareAnswer {
    val body = buildJsonObject {
        put("text", text)
        if (!voiceId.isNullOrBlank()) put("voiceId", voiceId)
    }
    return TtsPrepareAnswer.from(request("POST", "/api/tts/prepare", body) as? JsonObject ?: JsonObject(emptyMap()))
}

suspend fun WorkspaceClient.ttsSpeak(text: String, voiceId: String? = null): SpokenAudio = withContext(Dispatchers.IO) {
    val body = buildJsonObject {
        put("text", text.take(500))
        if (!voiceId.isNullOrBlank()) put("voiceId", voiceId)
    }
    transport.call("POST", "/api/tts/speak", mapOf("Content-Type" to "application/json"), body.toString().toByteArray(), timeoutMs = 30_000).use { reply ->
        if (!reply.ok) throw reply.refusal()
        val mime = reply.headers.entries.firstOrNull { it.key.equals("content-type", ignoreCase = true) }?.value ?: "audio/mpeg"
        SpokenAudio(mime, reply.body.readBytes())
    }
}

suspend fun WorkspaceClient.ttsTranscribe(wavBytes: ByteArray, language: String? = null): String = withContext(Dispatchers.IO) {
    val path = "/api/tts/transcribe" + if (!language.isNullOrBlank()) "?language=${p3Enc(language)}" else ""
    transport.call("POST", path, mapOf("Content-Type" to "audio/wav"), wavBytes, timeoutMs = 45_000).use { reply ->
        if (!reply.ok) throw reply.refusal()
        (reply.json() as? JsonObject)?.str("text").orEmpty()
    }
}

suspend fun WorkspaceClient.voiceClean(text: String): String {
    val o = request("POST", "/api/voice/clean", buildJsonObject { put("text", text) }, timeoutMs = 30_000) as? JsonObject
    return o?.str("text") ?: text
}

suspend fun WorkspaceClient.startLiveSession(botId: String, threadId: String?, sdpOffer: String): LiveSessionAnswer {
    val body = buildJsonObject {
        put("botId", botId)
        if (!threadId.isNullOrBlank()) put("threadId", threadId)
        put("sdp", sdpOffer)
        put("client", "android")
    }
    val o = request("POST", "/api/live/session", body, timeoutMs = 30_000) as? JsonObject ?: JsonObject(emptyMap())
    return LiveSessionAnswer(
        call = o.obj("call")?.let(LiveCallInfo::from),
        answerSdp = o.obj("transport")?.str("sdp"),
    )
}

suspend fun WorkspaceClient.currentLiveCall(): LiveCallInfo? =
    (request("GET", "/api/live/call") as? JsonObject)?.obj("call")?.let(LiveCallInfo::from)

suspend fun WorkspaceClient.endLiveCall(callId: String): LiveCallInfo? =
    (request("POST", "/api/live/call/end", buildJsonObject { put("callId", callId) }) as? JsonObject)?.obj("call")?.let(LiveCallInfo::from)

suspend fun WorkspaceClient.patchLiveSettings(
    provider: String? = null,
    voice: String? = null,
    readTypedReplies: Boolean? = null,
    idleMinutes: Int? = null,
): LiveSettings {
    val body = buildJsonObject {
        provider?.let { put("provider", it) }
        voice?.let { put("voice", it) }
        readTypedReplies?.let { put("readTypedReplies", it) }
        idleMinutes?.let { put("idleMinutes", it) }
    }
    val o = request("PATCH", "/api/live/settings", body) as? JsonObject ?: JsonObject(emptyMap())
    return LiveSettings.from(o.obj("live") ?: o)
}

val Bot.voiceId: String? get() = raw.str("voice")?.takeIf { it.isNotBlank() }
val Bot.voiceNotesEnabled: Boolean get() = raw.bool("voiceNotes") != false
val Bot.cwdPath: String get() = raw.str("cwd").orEmpty()
val Bot.toolScope: String get() = raw.str("toolScope") ?: "default"
val Bot.readsOtherChats: Boolean get() = raw.bool("readsOtherChats") == true
val Bot.memoryEnabled: Boolean get() = raw.bool("memoryEnabled") != false
val Bot.outboundEnabled: Boolean get() = raw.bool("outbound") != false

// --- 2. Rooms & Sidebar Sections (Folders) ---

val Room.description: String get() = raw.str("description").orEmpty()
val Room.bulletin: String get() = raw.str("bulletin").orEmpty()

suspend fun WorkspaceClient.patchRoomFull(
    roomId: String,
    name: String? = null,
    description: String? = null,
    bulletin: String? = null,
    memberIds: List<String>? = null,
    responder: Responder? = null,
    unread: Boolean? = null,
): Room? {
    val body = buildJsonObject {
        name?.let { put("name", it.trim()) }
        description?.let { put("description", it) }
        bulletin?.let { put("bulletin", it) }
        memberIds?.let { ids -> put("memberIds", buildJsonArray { ids.forEach { add(JsonPrimitive(it)) } }) }
        responder?.let { put("defaultResponder", it.toJson()) }
        unread?.let { put("unread", it) }
    }
    return (request("PATCH", "/api/groups/${p3Enc(roomId)}", body) as? JsonObject)?.obj("group")?.let { Room.from(it) }
}

suspend fun WorkspaceClient.deleteRoom(roomId: String) {
    request("DELETE", "/api/groups/${p3Enc(roomId)}")
}

suspend fun WorkspaceClient.markBotUnread(botId: String, unread: Boolean = true): Bot? =
    patchBot(botId, buildJsonObject { put("unread", unread) })

suspend fun WorkspaceClient.moveBotsToSection(sectionName: String, botIds: List<String>): List<String> {
    val body = buildJsonObject {
        put("name", sectionName.trim())
        put("botIds", buildJsonArray { botIds.forEach { add(JsonPrimitive(it)) } })
    }
    return (request("POST", "/api/sidebar-sections", body) as? JsonObject)
        ?.arr("sections")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
}

suspend fun WorkspaceClient.renameSection(section: String, newName: String): List<String> =
    (request("PATCH", "/api/sidebar-sections?section=${p3Enc(section)}", buildJsonObject { put("name", newName.trim()) }) as? JsonObject)
        ?.arr("sections")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

suspend fun WorkspaceClient.deleteSection(section: String): List<String> =
    (request("DELETE", "/api/sidebar-sections?section=${p3Enc(section)}") as? JsonObject)
        ?.arr("sections")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()

// --- 3. Notifications Inbox & Routines History ---

data class NotificationLogItem(
    val id: String,
    val title: String,
    val body: String,
    val botId: String? = null,
    val groupId: String? = null,
    val threadId: String? = null,
    val kind: String? = null,
    val read: Boolean = false,
    val createdAt: Long = 0L,
) {
    companion object {
        fun from(o: JsonObject): NotificationLogItem? {
            val id = o.str("id") ?: return null
            return NotificationLogItem(
                id = id,
                title = o.str("title") ?: "Notification",
                body = o.str("body") ?: o.str("text").orEmpty(),
                botId = o.str("botId"),
                groupId = o.str("groupId"),
                threadId = o.str("threadId"),
                kind = o.str("kind"),
                read = o.bool("read") == true,
                createdAt = o.long("createdAt") ?: o.long("at") ?: 0L,
            )
        }
    }
}

object NotificationInbox {
    fun groupByDay(items: List<NotificationLogItem>, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): List<Pair<String, List<NotificationLogItem>>> {
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val yesterday = today.minusDays(1)
        val grouped = linkedMapOf<String, MutableList<NotificationLogItem>>()
        items.sortedByDescending { it.createdAt }.forEach { item ->
            val date = if (item.createdAt > 0L) Instant.ofEpochMilli(item.createdAt).atZone(zone).toLocalDate() else today
            val label = when (date) {
                today -> "Today"
                yesterday -> "Yesterday"
                else -> date.toString()
            }
            grouped.getOrPut(label) { mutableListOf() }.add(item)
        }
        return grouped.entries.map { it.key to it.value }
    }
}

suspend fun WorkspaceClient.notifications(): List<NotificationLogItem> =
    (request("GET", "/api/notifications") as? JsonObject)
        ?.arr("notifications")?.mapNotNull { (it as? JsonObject)?.let(NotificationLogItem::from) }.orEmpty()

suspend fun WorkspaceClient.markNotificationRead(id: String) {
    request("POST", "/api/notifications/${p3Enc(id)}/read", JsonObject(emptyMap()))
}

suspend fun WorkspaceClient.markAllNotificationsRead() {
    request("POST", "/api/notifications/read-all", JsonObject(emptyMap()))
}

data class RoutineRun(
    val id: String,
    val routineId: String,
    val status: String,
    val startedAt: Long,
    val finishedAt: Long? = null,
    val summary: String? = null,
    val error: String? = null,
    val botId: String? = null,
    val groupId: String? = null,
    val threadId: String? = null,
    val seen: Boolean = true,
) {
    companion object {
        fun from(o: JsonObject): RoutineRun? {
            val id = o.str("id") ?: return null
            val routineId = o.str("routineId") ?: return null
            return RoutineRun(
                id = id,
                routineId = routineId,
                status = o.str("status") ?: "completed",
                startedAt = o.long("startedAt") ?: o.long("scheduledAt") ?: 0L,
                finishedAt = o.long("finishedAt"),
                summary = o.str("summary") ?: o.str("result"),
                error = o.str("error"),
                botId = o.str("botId"),
                groupId = o.str("groupId"),
                threadId = o.str("threadId") ?: o.str("resultsThreadId"),
                seen = o.bool("seen") != false,
            )
        }
    }
}

data class RoutinesSnapshot(val routines: List<Routine>, val runs: List<RoutineRun>)

suspend fun WorkspaceClient.routinesWithRuns(sinceMs: Long? = null): RoutinesSnapshot {
    val path = "/api/routines" + if (sinceMs != null) "?since=$sinceMs" else ""
    val o = request("GET", path) as? JsonObject ?: JsonObject(emptyMap())
    val routines = o.arr("routines")?.mapNotNull { (it as? JsonObject)?.let(Routine::from) }.orEmpty()
    val runs = o.arr("runs")?.mapNotNull { (it as? JsonObject)?.let(RoutineRun::from) }.orEmpty()
    return RoutinesSnapshot(routines, runs)
}

suspend fun WorkspaceClient.deleteRoutine(id: String) {
    request("DELETE", "/api/routines/${p3Enc(id)}")
}

suspend fun WorkspaceClient.cancelRoutineRun(runId: String) {
    request("POST", "/api/routine-runs/${p3Enc(runId)}/cancel", JsonObject(emptyMap()))
}

suspend fun WorkspaceClient.markRoutineRunSeen(runId: String) {
    request("POST", "/api/routine-runs/${p3Enc(runId)}/seen", JsonObject(emptyMap()))
}

// --- 4. Vault (Saved Logins & Secrets), Feedback & Updates ---

data class SavedLoginItem(
    val id: String,
    val site: String,
    val username: String,
    val source: String,
    val hasTotp: Boolean,
    val readOnly: Boolean,
) {
    companion object {
        fun from(o: JsonObject): SavedLoginItem? {
            val id = o.str("id") ?: return null
            return SavedLoginItem(
                id = id,
                site = o.str("site") ?: o.str("host") ?: id,
                username = o.str("username").orEmpty(),
                source = o.str("source") ?: "settings",
                hasTotp = o.bool("hasTotp") == true,
                readOnly = id.startsWith("1password:", ignoreCase = true) || o.str("source") == "1password",
            )
        }
    }
}

data class SavedSecretItem(
    val id: String,
    val label: String,
    val site: String?,
    val botIds: List<String>,
    val updatedAt: Long,
) {
    companion object {
        fun from(o: JsonObject): SavedSecretItem? {
            val id = o.str("id") ?: o.str("key") ?: return null
            val bots = o.arr("bots")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            return SavedSecretItem(
                id = id,
                label = o.str("label") ?: o.str("name") ?: id,
                site = o.str("site"),
                botIds = bots,
                updatedAt = o.long("updatedAt") ?: o.long("createdAt") ?: 0L,
            )
        }
    }
}

suspend fun WorkspaceClient.savedLogins(): List<SavedLoginItem> =
    (request("GET", "/api/logins") as? JsonObject)
        ?.arr("logins")?.mapNotNull { (it as? JsonObject)?.let(SavedLoginItem::from) } ?: error("Invalid vault response")

suspend fun WorkspaceClient.deleteSavedLogin(id: String) {
    request("DELETE", "/api/logins/${p3Enc(id)}")
}

suspend fun WorkspaceClient.savedSecrets(): List<SavedSecretItem> =
    (request("GET", "/api/saved-secrets") as? JsonObject)
        ?.arr("secrets")?.mapNotNull { (it as? JsonObject)?.let(SavedSecretItem::from) } ?: error("Invalid vault response")

suspend fun WorkspaceClient.deleteSavedSecret(id: String) {
    request("DELETE", "/api/saved-secrets/${p3Enc(id)}")
}

suspend fun WorkspaceClient.sendFeedback(text: String, email: String? = null): String? {
    val body = buildJsonObject {
        put("text", text.trim())
        if (!email.isNullOrBlank()) put("email", email.trim())
    }
    return (request("POST", "/api/feedback", body, timeoutMs = 30_000) as? JsonObject)?.str("id")
}

data class UpdateCheckResult(val current: String?, val latest: String?, val available: Boolean, val url: String?) {
    companion object {
        fun from(o: JsonObject) = UpdateCheckResult(
            current = o.str("current") ?: o.str("version"),
            latest = o.str("latest") ?: o.str("availableVersion"),
            available = o.bool("available") == true || o.bool("updateAvailable") == true,
            url = o.str("url") ?: o.str("releaseUrl"),
        )
    }
}

data class ChangelogEntry(val version: String, val date: String?, val notes: List<String>) {
    companion object {
        fun from(o: JsonObject): ChangelogEntry? {
            val v = o.str("version") ?: return null
            val list = o.arr("notes")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?: o.arr("changes")?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                ?: listOfNotNull(o.str("summary"))
            return ChangelogEntry(v, o.str("date"), list)
        }
    }
}

suspend fun WorkspaceClient.updateCheck(): UpdateCheckResult =
    UpdateCheckResult.from((request("GET", "/api/updates/check") as? JsonObject)
        ?.takeIf { it.bool("available") != null || it.bool("updateAvailable") != null } ?: error("Invalid update status"))

suspend fun WorkspaceClient.updateChangelog(): List<ChangelogEntry> {
    val o = request("GET", "/api/updates/changelog") as? JsonObject ?: return emptyList()
    val arr = o.arr("releases") ?: o.arr("changelog") ?: o.arr("entries") ?: JsonArray(emptyList())
    return arr.mapNotNull { (it as? JsonObject)?.let(ChangelogEntry::from) }
}

// --- 5. Desktop / VM Screen Frames ---

data class ComputerFrameItem(
    val id: String,
    val label: String,
    val kind: String,
    val status: String,
    val width: Int,
    val height: Int,
    val version: String?,
    val imageBase64: String?,
    val mime: String,
    val botIds: List<String> = emptyList(),
) {
    // Team members can have independent screens. Never guess which member to control.
    fun desktopBotId(requested: String?): String? = when (kind) {
        "bot", "vps" -> id
        "team" -> requested?.takeIf { it in botIds }
        else -> null
    }

    companion object {
        fun from(o: JsonObject): ComputerFrameItem? {
            val id = o.str("id") ?: return null
            val frame = o.obj("frame")
            return ComputerFrameItem(
                id = id,
                label = o.str("label") ?: o.str("name") ?: id,
                kind = o.str("kind") ?: "vm",
                botIds = o.arr("botIds")?.mapNotNull { (it as? JsonPrimitive)?.takeIf { it.isString }?.content }.orEmpty(),
                status = o.str("status") ?: "ready",
                width = frame?.int("width") ?: o.int("width") ?: 1280,
                height = frame?.int("height") ?: o.int("height") ?: 720,
                version = frame?.str("version") ?: o.str("version"),
                imageBase64 = frame?.str("data") ?: frame?.str("image") ?: o.str("image"),
                mime = frame?.str("mime") ?: "image/jpeg",
            )
        }
    }
}

fun List<ComputerFrameItem>.forBot(botId: String?): ComputerFrameItem? =
    firstOrNull { it.id == botId } ?: firstOrNull { botId != null && botId in it.botIds }

suspend fun WorkspaceClient.joinDesktop(botId: String): String {
    require(botId.matches(Regex("[A-Za-z0-9_-]+"))) { "Invalid desktop ID" }
    request("POST", "/api/bots/$botId/computer/join?viewer=proxy", buildJsonObject {})
    return "vps/$botId"
}

suspend fun WorkspaceClient.desktopScreenshot(botId: String): String? =
    (request("POST", "/api/bots/${p3Enc(botId)}/computer/screenshot", buildJsonObject {}) as? JsonObject)?.str("png")

data class ComputerFramesSnapshot(val configured: Boolean, val available: Boolean, val computers: List<ComputerFrameItem>) {
    companion object {
        fun from(o: JsonObject) = ComputerFramesSnapshot(
            configured = o.bool("configured") == true,
            available = o.bool("available") == true,
            computers = o.arr("computers")?.mapNotNull { (it as? JsonObject)?.let(ComputerFrameItem::from) }.orEmpty(),
        )
    }
}

suspend fun WorkspaceClient.computerFrames(have: Map<String, String> = emptyMap()): ComputerFramesSnapshot {
    val q = if (have.isEmpty()) "" else "?have=" + p3Enc(have.entries.joinToString(",") { "${it.key}:${it.value}" })
    return ComputerFramesSnapshot.from(request("GET", "/api/computers/frames$q") as? JsonObject ?: JsonObject(emptyMap()))
}

// --- 6. Deep Links & Slash Commands ---

sealed interface DeepLinkTarget {
    data class OpenBot(val botId: String, val threadId: String? = null) : DeepLinkTarget
    data class OpenThread(val threadId: String, val botId: String? = null, val roomId: String? = null) : DeepLinkTarget
    data class OpenPlugin(val appId: String) : DeepLinkTarget
    data class InstallGithub(val url: String) : DeepLinkTarget
    data object CloudAccount : DeepLinkTarget
    class SlackOAuth(internal val code: String, internal val state: String) : DeepLinkTarget
}

object DeepLinks {
    private fun dec(v: String) = runCatching { URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)

    private fun queryParam(query: String?, key: String): String? {
        if (query.isNullOrBlank()) return null
        return query.split('&').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')?.let(::dec)?.takeIf { it.isNotBlank() }
    }

    fun parse(raw: String): DeepLinkTarget? {
        val uri = runCatching { URI(raw.trim()) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        val pathSegs = uri.rawPath.orEmpty().removePrefix("/").trimEnd('/').split('/').map(::dec)
        val web = scheme == "https" && host == "openbot.run" && pathSegs.firstOrNull() == "m"
        val kind = if (web) pathSegs.getOrNull(1) else host
        if (kind in setOf("bot", "thread", "apps")) {
            val expectedSize = if (web) 3 else 1
            if (pathSegs.size != expectedSize || !linkId.matches(pathSegs.last())) return null
            if (listOf("thread", "bot", "room").any { queryParam(uri.rawQuery, it)?.let { id -> !linkId.matches(id) } == true }) return null
        }

        if (web) {
            val rest = pathSegs.drop(1)
            return when (rest.firstOrNull()) {
                "bot" -> rest.getOrNull(1)?.let { DeepLinkTarget.OpenBot(it, queryParam(uri.rawQuery, "thread")) }
                "thread" -> rest.getOrNull(1)?.let { DeepLinkTarget.OpenThread(it, queryParam(uri.rawQuery, "bot"), queryParam(uri.rawQuery, "room")) }
                "apps" -> rest.getOrNull(1)?.let { DeepLinkTarget.OpenPlugin(it.lowercase()) }
                "cloud" -> DeepLinkTarget.CloudAccount
                else -> null
            }
        }
        if (scheme != "openbot-native") return null
        return when (host) {
            "bot" -> pathSegs.firstOrNull()?.let { DeepLinkTarget.OpenBot(it, queryParam(uri.rawQuery, "thread")) }
            "thread" -> pathSegs.firstOrNull()?.let { DeepLinkTarget.OpenThread(it, queryParam(uri.rawQuery, "bot"), queryParam(uri.rawQuery, "room")) }
            "apps" -> pathSegs.firstOrNull()?.let { DeepLinkTarget.OpenPlugin(it.lowercase()) }
            "install" -> queryParam(uri.rawQuery, "url")?.let { DeepLinkTarget.InstallGithub(it) }
            "cloud" -> DeepLinkTarget.CloudAccount
            "slack" -> parseSlackReturn(uri)
            else -> null
        }
    }
}

data class SlashCommand(val name: String, val description: String)

object SlashCommands {
    val ALL = listOf(
        SlashCommand("/new", "Start a fresh conversation with this bot"),
        SlashCommand("/model", "Switch the AI model or thinking effort"),
        SlashCommand("/find", "Search messages in this conversation"),
        SlashCommand("/copy", "Copy the conversation as Markdown"),
        SlashCommand("/call", "Start a live voice call with this bot"),
        SlashCommand("/profile", "Open this bot's profile and settings"),
        SlashCommand("/threads", "Open the threads beside this chat"),
        SlashCommand("/context", "See how full the context is, compact or clear it"),
        SlashCommand("/side", "Ask something without adding it to the chat"),
    )

    fun match(input: String): List<SlashCommand> {
        val trimmed = input.trimStart()
        if (!trimmed.startsWith("/") || trimmed.contains(' ')) return emptyList()
        val needle = trimmed.lowercase()
        return ALL.filter { it.name.startsWith(needle) }
    }
}

private fun parseSlackReturn(uri: URI): DeepLinkTarget.SlackOAuth? = runCatching {
    require(uri.rawAuthority == "slack" && uri.rawPath == "/oauth" && uri.rawFragment == null)
    val params = uri.uniqueQuery()
    val code = params.getValue("code")
    val state = params.getValue("state")
    require(params.size == 2 && code.matches(Regex("[A-Za-z0-9._-]{8,256}")) && state.matches(Regex("[0-9a-f]{64}")))
    DeepLinkTarget.SlackOAuth(code, state)
}.getOrNull()

suspend fun WorkspaceClient.exchangeSlack(link: DeepLinkTarget.SlackOAuth) {
    request("POST", "/api/slack/oauth", buildJsonObject { put("code", link.code); put("state", link.state) })
}
