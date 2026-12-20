package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * "Phone apps": this phone offers its own calendar, contacts, location and messages to the workspace's bots through
 * `/api/phones/self`. The workspace queues a PHONE_* tool call as a job; the phone long-polls for it, leases it, runs it
 * against the OS, and posts the result. The phone is known by the session that signed the request, never by the body.
 */
object PhoneApps {
    /** The capabilities an Android phone can offer. Reminders and home have no system app on Android, so they are never offered. */
    val ANDROID_CAPABILITIES = listOf("calendar", "contacts", "location", "messages")

    /** Results above this are refused by the workspace (`too_large`). */
    const val MAX_RESULT_BYTES = 262_144

    /** A long poll is held this long by the workspace; the client waits a little longer before calling it lost. */
    const val POLL_TIMEOUT_MS = 35_000L

    /** The error codes the workspace understands in a failed result. */
    enum class Failure(val code: String) {
        Denied("denied"), ForegroundRequired("foreground_required"), NotFound("not_found"), TooLarge("too_large"),
        Unsupported("unsupported"), Offline("offline"), Timeout("timeout"),
    }

    fun registration(installId: String, name: String, appVersion: String, timeZone: String, capabilities: Map<String, String>): JsonObject =
        buildJsonObject {
            put("installId", installId)
            put("name", name.ifBlank { "Android phone" }.take(120))
            put("platform", "android")
            put("appVersion", appVersion.take(40))
            put("timeZone", timeZone.take(64))
            put("capabilities", JsonObject(capabilities.filterKeys { it in ANDROID_CAPABILITIES }.mapValues { JsonPrimitive(it.value) }))
        }

    /** An install id the workspace accepts (`^[\w-]{8,64}$`). */
    fun validInstallId(id: String) = Regex("^[\\w-]{8,64}$").matches(id)

    /** Epoch milliseconds for an ISO 8601 time with an offset (or a `Z`), or a date-only `yyyy-mm-dd` read in [zone]. */
    fun parseTime(text: String?, zone: ZoneId = ZoneId.systemDefault()): Long? {
        if (text.isNullOrBlank()) return null
        return runCatching { OffsetDateTime.parse(text).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { Instant.parse(text).toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.LocalDate.parse(text).atStartOfDay(zone).toInstant().toEpochMilli() }.getOrNull()
            ?: runCatching { java.time.LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli() }.getOrNull()
    }

    fun formatTime(epochMs: Long, zone: ZoneId = ZoneId.systemDefault()): String =
        OffsetDateTime.ofInstant(Instant.ofEpochMilli(epochMs), zone).format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)

    /** Gaps of at least [minutes] between [from] and [to], given busy intervals in any order (overlaps allowed). */
    fun freeSlots(busy: List<LongRange>, from: Long, to: Long, minutes: Int): List<LongRange> {
        val need = minutes * 60_000L
        val out = mutableListOf<LongRange>()
        var cursor = from
        for (b in busy.filter { it.last > from && it.first < to }.sortedBy { it.first }) {
            if (b.first - cursor >= need) out += cursor until b.first
            cursor = maxOf(cursor, b.last)
        }
        if (to - cursor >= need) out += cursor until to
        return out
    }

    /** Digits (and a leading +) only, for matching numbers typed in different styles. */
    fun normalNumber(n: String): String = n.filterIndexed { i, c -> c.isDigit() || (c == '+' && i == 0) }

    /** Whether [to] reads as a phone number rather than a contact name. */
    fun looksLikeNumber(to: String): Boolean = normalNumber(to.trim()).count { it.isDigit() } >= 5 && to.none { it.isLetter() }

    /** What a WhatsApp link wants: the number in international form, digits only. */
    fun whatsAppNumber(number: String): String? = normalNumber(number).trimStart('+').takeIf { it.length >= 7 }
}

/** A tool call the workspace queued for this phone. */
data class PhoneJob(val id: String, val tool: String, val arguments: JsonObject, val expiresAt: Long?) {
    companion object {
        fun from(o: JsonObject?): PhoneJob? {
            o ?: return null
            val id = o.str("id") ?: return null
            val tool = o.str("tool") ?: return null
            return PhoneJob(id, tool, o.obj("arguments") ?: JsonObject(emptyMap()), o.long("expiresAt"))
        }
    }
}

/** The phone as the workspace has it registered, or null when it isn't. */
data class PhoneSelf(val name: String, val capabilities: Map<String, String>, val busy: Boolean, val online: Boolean = false) {
    companion object {
        fun from(o: JsonObject?): PhoneSelf? {
            o ?: return null
            val reg = o.obj("registration") ?: o
            return PhoneSelf(
                reg.str("name").orEmpty(),
                reg.obj("capabilities")?.mapNotNull { (k, v) -> (v as? JsonPrimitive)?.content?.let { k to it } }?.toMap().orEmpty(),
                o.bool("busy") == true,
                o.bool("online") == true,
            )
        }
    }
}

suspend fun WorkspaceClient.registerPhone(registration: JsonObject): PhoneSelf? =
    PhoneSelf.from((request("PUT", "/api/phones/self", registration) as? JsonObject)?.obj("phone"))

suspend fun WorkspaceClient.phoneSelf(): PhoneSelf? = PhoneSelf.from((request("GET", "/api/phones/self") as? JsonObject)?.obj("phone"))

suspend fun WorkspaceClient.unregisterPhone() { request("DELETE", "/api/phones/self") }

/** Waits for the next job; null when the workspace's long poll ended without one. */
suspend fun WorkspaceClient.nextPhoneJob(): PhoneJob? =
    PhoneJob.from((request("GET", "/api/phones/self/jobs", timeoutMs = PhoneApps.POLL_TIMEOUT_MS) as? JsonObject)?.obj("job"))

/** Claims the job; false when it already ended (the turn moved on or another call took it). */
suspend fun WorkspaceClient.leasePhoneJob(id: String): Boolean =
    (request("POST", "/api/phones/self/jobs/$id/lease", JsonObject(emptyMap())) as? JsonObject)?.bool("active") == true

suspend fun WorkspaceClient.finishPhoneJob(id: String, result: JsonElement) {
    request("POST", "/api/phones/self/jobs/$id/result", buildJsonObject { put("ok", true); put("result", result) })
}

suspend fun WorkspaceClient.failPhoneJob(id: String, failure: PhoneApps.Failure, message: String) {
    request("POST", "/api/phones/self/jobs/$id/result", buildJsonObject { put("ok", false); put("error", message.take(500)); put("code", failure.code) })
}
