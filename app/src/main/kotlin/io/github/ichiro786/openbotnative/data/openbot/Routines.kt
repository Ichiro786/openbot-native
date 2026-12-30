package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle
import java.util.Locale

// ipc-routines.ts, routine-recovery-v1.ts, events-v1.ts and the routine-*-v1.ts files beside them.
internal data class Webhook(val url: String?, val event: String?, val filters: JsonArray, val unreadable: Boolean = false)

internal data class RoutineDraft(val name: String = "", val instruction: String = "", val active: Boolean = true, val zone: String = ZoneId.systemDefault().id,
    val schedule: JsonObject? = schedule("09:00"), val webhook: Webhook? = null, val wait: Boolean? = null, val catchUp: Boolean? = null,
    /** These four exist for an agent's routines only. */
    val inThread: Boolean? = null, val model: ModelChoice? = null, val endsAt: String? = null, val result: ResultPlace? = null) {
    val valid get() = name.trim().length in 1..80 && instruction.isNotBlank() && instruction.length <= 100_000 && zone.length in 1..128 &&
        (webhook != null || schedule?.validSchedule() == true)
}

internal data class ResultPlace(val connection: String, val place: String, val name: String)
internal data class ResultOption(val connection: String, val label: String, val places: List<ResultPlace>, val failed: Boolean)
internal data class RoutineHold(val paused: Boolean, val kind: String, val failures: Long, val next: Long?)
internal data class RoutineRow(val id: String, val draft: RoutineDraft, val next: Long?, val hold: RoutineHold? = null, val pausedByRun: Boolean = false,
    val ended: Long? = null, val cutOff: Boolean = false, val script: String? = null) {
    val once get() = draft.schedule?.text("kind") == "once"
}

/** What the host shows only once, after a webhook routine is made or its secret is renewed. */
internal data class WebhookSecret(val secret: String, val token: String?)

private val clock = Regex("([01][0-9]|2[0-3]):[0-5][0-9]")
private fun JsonObject.whole(key: String, range: LongRange) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull?.let { it in range } == true
private fun JsonObject.wholes(key: String, range: LongRange) = (get(key) as? JsonArray)?.takeIf { it.isNotEmpty() }?.all { (it as? JsonPrimitive)?.longOrNull?.let { n -> n in range } == true } == true

internal fun JsonObject.validSchedule(): Boolean {
    val timed = text("time")?.matches(clock) == true
    return when (text("kind")) {
        "hourly" -> whole("minute", 0L..59)
        "daily", "weekdays" -> timed
        "weekly" -> timed && whole("weekday", 0L..6)
        "monthly" -> timed && whole("day", 1L..31)
        "interval" -> whole("amount", 1L..100_000) && text("unit") in setOf("minutes", "hours", "days") && runCatching { Instant.parse(text("anchorAt")) }.isSuccess &&
            // The host refuses to run more often than every three minutes.
            (text("unit") != "minutes" || !whole("amount", 1L..2))
        "custom" -> text("expression")?.trim()?.length in 1..255
        "once" -> timed && runCatching { LocalDate.parse(text("date")) }.isSuccess
        "advanced" -> wholes("months", 1L..12) && get("days") is JsonObject && get("time") is JsonObject
        else -> false
    }
}

private fun weekday(day: Long, locale: Locale) = DayOfWeek.of(if (day == 0L) 7 else day.toInt()).getDisplayName(TextStyle.FULL, locale)

/** A schedule in words, such as "Every Monday at 09:00". */
internal fun JsonObject.scheduleText(locale: Locale = Locale.getDefault()): String {
    if (!validSchedule()) return "Schedule set on the server"
    val time = text("time")
    return when (text("kind")) {
        "hourly" -> "Every hour at :${count("minute").toString().padStart(2, '0')}"
        "daily" -> "Every day at $time"
        "weekdays" -> "Monday to Friday at $time"
        "weekly" -> "Every ${weekday(count("weekday"), locale)} at $time"
        "monthly" -> "Day ${count("day")} of every month at $time"
        "interval" -> count("amount").let { amount -> if (amount == 1L) "Every ${string("unit").removeSuffix("s")}" else "Every $amount ${string("unit")}" }
        "custom" -> "Cron: ${string("expression")}"
        "once" -> "Once on ${LocalDate.parse(string("date")).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))} at $time"
        else -> {
            val days = record("days")
            val at = record("time")
            val list = (days["days"] as? JsonArray).orEmpty().mapNotNull { it.jsonPrimitive.longOrNull }
            listOf(when (days.text("kind")) {
                "days-of-week" -> list.joinToString { weekday(it, locale) }
                "days-of-month" -> "Day ${list.joinToString()} of the month"
                else -> "Every day"
            }, if (at.text("kind") == "at-time") "at ${at.text("time")}" else "every ${at.text("amount") ?: (at["amount"] as? JsonPrimitive)?.content} ${at.text("unit")}",
                (get("months") as JsonArray).takeIf { it.size < 12 }?.let { "in months ${it.joinToString { m -> m.jsonPrimitive.content }}" }).filterNotNull().joinToString(" ")
        }
    }
}

internal fun RoutineHold.words() = when (kind) {
    "sign-in" -> "the model needs a new sign-in"
    "billing" -> "of a billing problem"
    "model" -> "the model is unavailable"
    "temporary" -> "of a temporary problem"
    "reported" -> "the agent reported a failure"
    else -> "it kept failing"
}.let { reason -> if (paused) "Paused after $failures failures, because $reason" else "Runs less often after $failures failures, because $reason" }

private fun JsonObject.routineDraft(): RoutineDraft {
    val trigger = record("trigger")
    val hook = trigger.text("kind") == "webhook"
    return RoutineDraft(string("name"), string("instruction"), flag("active"), string("timezone"),
        if (hook) null else trigger["schedule"] as? JsonObject, if (hook) Webhook(trigger.text("url"), trigger.text("eventType"), trigger["filters"] as? JsonArray ?: JsonArray(emptyList()),
            trigger["secretUnreadable"] == JsonPrimitive(true)) else null,
        text("limitPolicy")?.let { it == "wait" }, text("missedPolicy")?.let { it == "run-once" }, text("runIn")?.let { it == "thread" })
}

/** Every routine of an agent or a channel, with what the host keeps beside it. A part that fails is left out, not the routine. */
internal suspend fun Editors.routineRows(owner: RoutineOwner): List<RoutineRow> {
    val listed = routines(owner)
    val full = if (has("routine-recovery-v1")) post("routine-recovery-v1", "admin/routine-recovery/routines/list", buildJsonObject { put("owner", owner.owner) }).rows() else emptyList()
    val next = listed.associate { it.string("id") to it.record("trigger").text("nextRunAt")?.millis()?.takeIf { at -> at > 0 } }
    val rows = (full + listed).distinctBy { it.checked().string("id") }
    suspend fun side(feature: String, path: String): Map<String, JsonObject> {
        if (owner.channel || !has(feature)) return emptyMap()
        return try { post(feature, path, ref("agentId", owner.id)).obj().rows("routines").associateBy { it.string("routineId") } }
        catch (_: RpcFailure) { emptyMap() }
    }
    val models = side("routine-models-v1", "routine-models")
    val ends = side("routine-end-times-v1", "routine-end-times")
    val places = side("routine-run-place-v1", "routine-run-places")
    val scripts = side("routine-check-scripts-v1", "routine-check-scripts")
    val holds = side("routine-failure-holds-v1", "routine-failure-holds")
    val pauses = side("routine-pause-reasons-v1", "routine-pause-reasons")
    return rows.map { row ->
        val id = row.string("id")
        val model = (models[id]?.get("model") as? JsonObject)?.let { runCatching { ModelChoice(it.string("provider"), it.string("model"), it.text("providerAccountId"), it.text("reasoningEffort")) }.getOrNull() }
        val draft = row.routineDraft()
        val hold = holds[id]
        RoutineRow(id, draft.copy(inThread = places[id]?.text("runIn")?.let { it == "thread" } ?: draft.inThread, model = model, endsAt = ends[id]?.text("endsAt")), next[id],
            hold?.let { RoutineHold(it.text("state") == "paused", it.text("kind").orEmpty(), it.count("failures"), it.text("nextAt")?.millis()) }, id in pauses,
            ends[id]?.text("endedAt")?.millis(), ends[id]?.text("endReason") == "cutoff", scripts[id]?.text("checkScript"))
    }.sortedWith(compareBy<RoutineRow> { !it.draft.active }.thenBy { it.next ?: Long.MAX_VALUE }.thenBy { it.draft.name })
}

private fun JsonObjectBuilder.policies(draft: RoutineDraft) {
    draft.wait?.let { put("limitPolicy", if (it) "wait" else "skip") }
    draft.catchUp?.let { put("missedPolicy", if (it) "run-once" else "skip") }
}

/** Saves a routine and what belongs to it. Returns the secret of a new webhook, which the host shows only now. */
internal suspend fun Editors.saveRoutine(owner: RoutineOwner, before: RoutineRow?, draft: RoutineDraft): Pair<String, WebhookSecret?> {
    require(draft.valid)
    var secret: WebhookSecret? = null
    val once = draft.schedule?.text("kind") == "once"
    val basics: JsonObjectBuilder.() -> Unit = {
        put("owner", owner.owner)
        put("name", draft.name.trim())
        put("instruction", draft.instruction)
        put("active", draft.active)
        put("timezone", draft.zone)
        policies(draft)
    }
    val saved = if (draft.webhook == null && (once || before?.once == true)) {
        // Before routines-once-timezone-v1 the host keeps a one-time routine's time zone on update and drops a new one.
        val zoned = before == null || has("routines-once-timezone-v1")
        val body = buildJsonObject {
            basics()
            before?.let { put("id", it.id) }
            put("schedule", checkNotNull(draft.schedule))
            if (!owner.channel) draft.inThread?.let { put("runIn", if (it) "thread" else "chat") }
        }
        post(if (before != null && zoned) "routines-once-timezone-v1" else "routines-once-v1", "routines-once/" + if (before == null) "create" else "update",
            if (zoned) body else JsonObject(body - "timezone"), true).obj().record("routine")
    } else if (has("routine-recovery-v1")) {
        val answer = post("routine-recovery-v1", "admin/routine-recovery/routines/save", buildJsonObject {
            basics()
            before?.let { put("id", it.id) }
            putJsonObject("trigger") {
                val hook = draft.webhook
                put("kind", if (hook == null) "schedule" else "webhook")
                if (hook == null) put("schedule", checkNotNull(draft.schedule)) else { put("eventType", hook.event?.trim()?.ifEmpty { null }); put("filters", hook.filters) }
            }
        }, true).obj()
        secret = answer.text("secret")?.let { WebhookSecret(it, answer.text("urlToken")) }
        answer.record("routine")
    } else {
        // Hosts without recovery save plain schedules only.
        if (draft.webhook != null) throw RpcFailure.Unsupported()
        saveRoutine(owner, before?.id, draft.name, draft.instruction, draft.active, draft.zone, checkNotNull(draft.schedule))
        return (before?.id ?: "") to null
    }
    val id = saved.checked(before?.id).string("id")
    if (!owner.channel) {
        suspend fun side(feature: String, path: String, changed: Boolean, put: JsonObjectBuilder.() -> Unit) {
            if (changed && has(feature)) post(feature, path, buildJsonObject { put("agentId", owner.id); put("routineId", id); put() }, true)
        }
        side("routine-models-v1", "routine-models/set", draft.model != before?.draft?.model) { put("model", draft.model?.fields() ?: JsonNull) }
        side("routine-end-times-v1", "routine-end-times/set", draft.endsAt != before?.draft?.endsAt) { put("endsAt", draft.endsAt) }
        side("routine-run-place-v1", "routine-run-places/set", !once && draft.inThread != null && draft.inThread != (before?.draft?.inThread ?: false)) { put("runIn", if (draft.inThread == true) "thread" else "chat") }
        side("routine-results-v1", "admin/routine-results/destination/update", draft.result != before?.draft?.result) {
            put("destination", draft.result?.let { buildJsonObject { put("connectionId", it.connection); put("placeId", it.place); put("placeName", it.name) } } ?: JsonNull)
        }
    }
    return id to secret
}

internal suspend fun Editors.resultPlaces(): List<ResultOption> {
    if (!has("routine-results-v1")) return emptyList()
    return post("routine-results-v1", "admin/routine-results/options").obj().rows("connections").map { row ->
        val id = row.string("connectionId")
        ResultOption(id, "${row.string("connectionName")} · ${row.string("platform").replaceFirstChar(Char::uppercase)}",
            row.rows("places").map { ResultPlace(id, it.string("id"), it.string("name")) }, row.flag("placesFailed"))
    }
}

internal suspend fun Editors.resultPlace(owner: RoutineOwner, routine: String): ResultPlace? {
    if (owner.channel || !has("routine-results-v1")) return null
    return (post("routine-results-v1", "admin/routine-results/destination", buildJsonObject { put("agentId", owner.id); put("routineId", segment(routine)) }).obj()["destination"] as? JsonObject)
        ?.let { ResultPlace(it.string("connectionId"), it.string("placeId"), it.string("placeName")) }
}

internal data class RunRow(val id: String, val status: String, val at: Long, val error: String?, val note: String?)

internal suspend fun Editors.routineRuns(owner: RoutineOwner, id: String): List<RunRow> {
    val rows = if (has("routine-recovery-v1")) post("routine-recovery-v1", "admin/routine-recovery/runs", buildJsonObject {
        put("owner", owner.owner); put("routineId", segment(id)); put("limit", 50)
    }).rows() else routineAction(owner, id, RoutineAction.RUNS)
    return rows.map { row ->
        val missed = (row["missed"] as? JsonObject)?.let { it.count("count") } ?: 0
        val linked = (row["linkedFailure"] ?: row["linkedSkip"]) as? JsonObject
        RunRow(row.checked().string("id"), row.string("status"), (row.text("scheduledFor") ?: row.text("createdAt")).millis(), row.text("error")?.takeIf { it.isNotBlank() },
            listOfNotNull(when (row.text("source")) { "test" -> "Test"; "webhook" -> "From a webhook"; "script" -> "Check script"; else -> null },
                if (row["quiet"] == JsonPrimitive(true)) "Nothing to report" else null,
                if (missed > 0) "$missed earlier runs were missed" else null,
                linked?.let { "${it.text("agentName").orEmpty()}: ${it.text("error") ?: "did not finish"}" }).joinToString(" · ").ifEmpty { null })
    }
}

internal val runWords = mapOf("queued" to "Waiting", "running" to "Running", "needs-attention" to "Needs you", "succeeded" to "Done", "failed" to "Failed",
    "interrupted" to "Interrupted", "cancelled" to "Cancelled")

private fun hookRef(owner: RoutineOwner, id: String) = buildJsonObject { put("id", segment(id)); put("owner", owner.owner) }

internal suspend fun Editors.deleteRoutine(owner: RoutineOwner, row: RoutineRow) {
    if (row.draft.webhook != null) post("events-v1", "admin/events/routines/delete", hookRef(owner, row.id), true)
    else routineAction(owner, row.id, RoutineAction.DELETE)
}

internal suspend fun Editors.testRoutine(owner: RoutineOwner, row: RoutineRow) {
    if (row.draft.webhook == null) routineAction(owner, row.id, RoutineAction.TEST)
    else if (has("webhook-tests-v1")) {
        val answer = post("webhook-tests-v1", "admin/webhook-tests/send", hookRef(owner, row.id), true).obj()
        if (answer.text("status") == "ignored") throw RpcFailure.Http(409, when (answer.text("reason")) {
            "inactive" -> "The test arrived, but this routine is off."
            "filter", "event-type" -> "The test arrived, but the event filter of this routine skipped it."
            else -> "The test arrived, but this routine skipped it."
        })
    } else post("events-v1", "admin/events/routines/test", hookRef(owner, row.id), true)
}

internal suspend fun Editors.renewWebhook(owner: RoutineOwner, id: String): WebhookSecret =
    post("events-v1", "admin/events/routines/rotate-secret", hookRef(owner, id), true).obj().let { WebhookSecret(it.string("secret"), it.text("urlToken")) }

/** Uses a secret that the sender chose, for services that do not take one from us. */
internal suspend fun Editors.setWebhookSecret(owner: RoutineOwner, id: String, secret: String) {
    require(secret.isNotBlank() && secret.length <= 1_024)
    post("webhook-sender-secret-v1", "admin/events/routines/set-secret", JsonObject(hookRef(owner, id) + ("secret" to JsonPrimitive(secret))), true)
}

internal suspend fun Editors.webhookActivity(owner: RoutineOwner, id: String): List<RunRow> =
    post("events-v1", "admin/events/activity", buildJsonObject { put("owner", owner.owner); put("routineId", segment(id)); put("limit", 50) }).rows().map { row ->
        RunRow(row.checked().string("id"), row.string("status"), row.text("occurredAt").millis(), null, listOfNotNull(row.text("eventType"), when (row.text("reason")) {
            "event-type" -> "other event type"; "filter" -> "did not match the filter"; "inactive" -> "routine is off"; else -> null }).joinToString(" · "))
    }

internal suspend fun Editors.removeCheckScript(owner: RoutineOwner, id: String) =
    post("routine-check-scripts-v1", "routine-check-scripts/remove", buildJsonObject { put("agentId", owner.id); put("routineId", segment(id)) }, true)

internal data class CalendarEntry(val at: Long, val name: String, val owner: String?, val status: String?, val routine: String?)

/** What ran and what will run. The host sends each routine's times as gaps, to keep a month small. */
internal fun JsonObject.calendarEntries(names: Map<String, String>): List<CalendarEntry> {
    val routines = objects("routines").associateBy { it.string("id") }
    fun entries(row: JsonObject, statuses: JsonArray?): List<CalendarEntry> {
        val routine = routines[row.string("routineId")] ?: return emptyList()
        val owner = routine.record("owner").let { it.text("agentId") ?: it.text("channelId") }?.let(names::get)
        var at = 0L
        return (row["times"] as? JsonArray ?: malformed()).mapIndexed { index, gap ->
            at = Math.addExact(at, gap.jsonPrimitive.long)
            CalendarEntry(at, routine.string("name"), owner, statuses?.getOrNull(index)?.jsonPrimitive?.content, routine.string("id"))
        }
    }
    return (objects("history").flatMap { entries(it, it["statuses"] as? JsonArray ?: malformed()) } + objects("scheduled").flatMap { entries(it, null) }).sortedBy { it.at }
}

internal fun localMoment(date: LocalDate, time: String): String = LocalDateTime.parse("${date}T$time").atZone(ZoneId.systemDefault()).toInstant().toString()
