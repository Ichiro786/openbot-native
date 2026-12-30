package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.*
import java.time.Instant

// follow-ups-v1.ts: what the host noticed in chats and mail that still waits.
internal const val FOLLOW_UPS = "follow-ups-v1"
internal val followTopics = listOf("commitment" to "What you promised", "waiting" to "What you wait for", "goal" to "Your goals", "idea" to "Ideas")
internal data class FollowUp(val id: String, val agent: String, val topic: String, val source: String, val message: String?, val title: String, val reason: String, val evidence: String, val draft: String?, val due: String?, val snoozed: Long?,
    val state: String, val pinned: Boolean, val updated: String)
internal data class FollowUps(val revision: Long, val settings: JsonObject, val agents: List<Pair<String, String>>, val items: List<FollowUp>, val today: List<String>, val reviewing: Boolean, val checked: Long?, val issue: String?, val mailboxes: List<Pair<String, String>>, val github: Boolean)

internal suspend fun IntegrationSession.followUps(): FollowUps = ask(FOLLOW_UPS, "follow-ups/list", wait = 60_000).obj().followUps()
internal fun JsonObject.followUps() = FollowUps(count("revision"), record("settings"), rows("agents").map { it.string("id") to it.string("name") }, rows("items").map { row ->
    FollowUp(row.string("id"), row.string("agentId"), row.string("topic"), row.string("source"), row.text("messageId"), row.string("title"), row.string("reason"), row.string("evidence"), row.text("draft"), row.text("dueAt"), row.text("snoozedUntil")?.millis(),
        row.string("state"), row.flag("pinned"), row.string("updatedAt"))
}, (get("today") as? JsonArray).orEmpty().map { it.jsonPrimitive.content }, flag("reviewing"), text("lastCheckedAt")?.millis(), text("issue"), rows("mailboxes").map { it.string("id") to it.string("address") }, flag("githubAvailable"))

internal suspend fun IntegrationSession.changeFollowUp(kind: String, body: JsonObjectBuilder.() -> Unit = {}): FollowUps =
    ask(FOLLOW_UPS, "follow-ups/change", buildJsonObject { put("kind", kind); body() }, true, 60_000).obj().followUps()
/** The host takes times only in this exact form. */
internal fun wireTime(at: Long): String = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'").withZone(java.time.ZoneOffset.UTC).format(Instant.ofEpochMilli(at))

internal val followIssues = mapOf("provider" to "The model couldn’t be reached, so the last check is incomplete.", "budget" to "Today’s checks are used up. They go on tomorrow.", "mail" to "The mailbox couldn’t be read.",
    "github" to "GitHub couldn’t be read.", "capacity" to "There is more to go through. It takes a few checks.")

// proactive-assistance-v1.ts: the assistant's own offers.
internal const val ASSISTANCE = "proactive-assistance-v1"
internal data class Offer(val id: String, val kind: String, val version: Long, val message: String, val draft: String, val later: Long?, val sources: List<Pair<String?, String>>)
internal data class Assistance(val revision: Long, val settings: JsonObject, val choices: List<JsonObject>, val offers: List<Offer>, val checked: Long?, val issue: String?, val cost: Long)
internal fun JsonObject.assistance() = Assistance(count("revision"), record("settings"), rows("choices"), rows("offers").map { row ->
    Offer(row.string("id"), row.string("kind"), row.count("version"), row.string("message"), row.string("draft"), row.text("laterUntil")?.millis(), row.rows("sources").map { it.text("messageId") to it.string("evidence") })
}, text("lastCheckedAt")?.millis(), text("issue"), record("usage").count("costMicros"))
internal suspend fun IntegrationSession.assistance() = ask(ASSISTANCE, "proactive-assistance/list").obj().assistance()
internal suspend fun IntegrationSession.changeAssistance(revision: Long, kind: String, body: JsonObjectBuilder.() -> Unit): Assistance =
    ask(ASSISTANCE, "proactive-assistance/change", buildJsonObject { put("kind", kind); put("revision", revision); body() }, true).obj().assistance()
internal val assistanceIssues = mapOf("paused" to "Offers are paused.", "access" to "The chosen agent can’t be used any more.", "provider" to "The model couldn’t be reached.", "capacity" to "The server is busy.", "pricing" to "The model has no known price.",
    "limit" to "Today’s spending limit is reached.", "usage" to "The account’s limit is reached.", "mail" to "The mailbox couldn’t be read.", "reserve" to "The rest of the account’s limit is kept for you.", "model" to "The chosen model is gone.")

/** Every open thread of the server, newest first. An agent that can't answer leaves its rows out. */
internal suspend fun IntegrationSession.allThreads(agents: List<String>): List<Pair<String, AgentTask>> = coroutineScope {
    agents.chunked(6).flatMap { some ->
        some.map { agent -> async { try { tasks(agent).map { agent to it } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyList() } } }.awaitAll().flatten()
    }.sortedByDescending { it.second.updated }
}

// follow-up-controls-v1.ts: how much OpenBot speaks up, which mailboxes and calendars it reads, and the calendar events it noticed.
internal const val FOLLOW_CONTROLS = "follow-up-controls-v1"
internal val attentionLevels = listOf("off" to "Never", "low" to "Only what matters most", "normal" to "As usual", "high" to "Everything it notices")
internal data class FollowSource(val id: String, val agent: String)
internal data class FollowEvent(val id: String, val agent: String, val title: String, val reason: String, val start: Long, val state: String, val snoozed: Long?)
internal data class FollowCalendar(val id: String, val name: String, val agents: List<String>?)
internal data class FollowControls(val revision: Long, val attention: String, val mailboxes: List<FollowSource>, val calendars: List<FollowSource>, val accounts: List<FollowCalendar>,
    val issue: String?, val events: List<FollowEvent>, val cleared: Pair<Long, String>?)
internal fun JsonObject.followControls(): FollowControls {
    fun sources(key: String, id: String) = rows(key).map { FollowSource(it.string(id), it.string("agentId")) }
    return FollowControls(count("revision"), string("attention").also { if (attentionLevels.none { (key) -> key == it }) malformed() },
        sources("mailboxes", "mailboxId"), sources("calendars", "calendarId"),
        rows("calendarAccounts").map { row -> FollowCalendar(row.string("id"), row.string("name"), (row["agentIds"] as? JsonArray)?.map { it.jsonPrimitive.content }) },
        text("calendarIssue"),
        rows("events").map { FollowEvent(it.string("id"), it.string("agentId"), it.string("title"), it.string("reason"), it.string("startAt").millis(), it.string("state"), it.text("snoozedUntil")?.millis()) },
        (get("cleared") as? JsonObject)?.let { it.count("count") to it.string("at") })
}
internal suspend fun IntegrationSession.followControls() = ask(FOLLOW_CONTROLS, "follow-up-controls/list").obj().followControls()
private suspend fun IntegrationSession.changeControls(body: JsonObjectBuilder.() -> Unit) =
    ask(FOLLOW_CONTROLS, "follow-up-controls/change", buildJsonObject(body), true).obj().followControls()
internal suspend fun IntegrationSession.setAttention(revision: Long, level: String): FollowControls {
    require(attentionLevels.any { it.first == level })
    return changeControls { put("kind", "attention"); put("revision", revision); put("attention", level) }
}
internal suspend fun IntegrationSession.setFollowSources(revision: Long, mailboxes: List<FollowSource>, calendars: List<FollowSource>): FollowControls {
    // follow-up-controls-v1.ts FOLLOW_UP_CONTROL_LIMITS, with one source per mailbox and calendar.
    require(mailboxes.size <= 10 && calendars.size <= 5 && mailboxes.distinctBy { it.id }.size == mailboxes.size && calendars.distinctBy { it.id }.size == calendars.size)
    return changeControls {
        put("kind", "sources"); put("revision", revision)
        put("mailboxes", JsonArray(mailboxes.map { buildJsonObject { put("mailboxId", it.id); put("agentId", it.agent) } }))
        put("calendars", JsonArray(calendars.map { buildJsonObject { put("calendarId", it.id); put("agentId", it.agent) } }))
    }
}
internal suspend fun IntegrationSession.clearFollowEvents(ids: List<String>, done: Boolean): FollowControls {
    require(ids.isNotEmpty() && ids.distinct().size == ids.size)
    return changeControls { put("kind", "clear"); put("ids", JsonArray(ids.map(::JsonPrimitive))); put("action", if (done) "done" else "dismiss") }
}
/** [at] is the host's own time of the clearing, sent back exactly. */
internal suspend fun IntegrationSession.restoreFollowEvents(at: String) = changeControls { put("kind", "restore"); put("at", at) }
