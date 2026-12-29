package io.github.ichiro786.openbotnative.data.openbot

import io.github.ichiro786.openbotnative.protocol.openbot.SyncNames
import kotlinx.serialization.json.*
import java.time.Instant

internal const val CALENDAR = "routine-calendar-v1"
internal enum class Panel { NEEDS, FAVORITES, RECENT, ROUTINES, NEW }
internal enum class Availability { SIGNED_OUT, OFFLINE, ONLINE }
internal fun availability(scope: String?, online: Boolean) = when {
    scope == null -> Availability.SIGNED_OUT
    online -> Availability.ONLINE
    else -> Availability.OFFLINE
}

internal fun refreshAllowed(active: String?, sessions: Set<String>, busy: Boolean) =
    !busy && active != null && active in sessions

internal fun route(scope: String?, active: String?, thread: String) = thread.takeIf {
    scope != null && scope == active && it.substringBefore(':') in setOf("AGENT","CHANNEL") &&
        ':' in it && identifier.matches(it.substringAfter(':'))
}

internal data class Tile(val thread: String, val name: String, val time: Long)
internal data class Projection(val lists: Map<Panel,List<Tile>>, val turns: Map<String, Turn>,
    val unread: List<UnreadRow> = emptyList()) {
    fun rows(panel: Panel) = lists[panel].orEmpty()
}

internal fun project(home: Home, approvals: Set<String>, pins: List<String>, routines: List<Tile>,
                     working: Set<String> = emptySet()): Projection {
    fun tiles(items: List<JsonObject>) = items.filter { it["hidden"] != JsonPrimitive(true) }.map {
        Tile(checkNotNull(it.text("threadId")), it.text("name").orEmpty().take(100),
            it["createdAt"]?.jsonPrimitive?.longOrNull ?: 0)
    }.sortedByDescending { it.time }
    val agents = tiles(home.bots)
    val all = (agents + tiles(home.rooms)).sortedByDescending { it.time }
    val byThread = agents.associateBy { it.thread }
    val needs = agents.filter { it.thread.substringAfter(':') in approvals }
    val turns = buildMap {
        for (row in all) if (row.thread in working) put(row.thread, Turn.WORKING)
        for (row in needs) put(row.thread, Turn.NEEDS)
    }
    return Projection(mapOf(
        Panel.NEW to agents,
        Panel.NEEDS to needs,
        Panel.FAVORITES to pins.distinct().mapNotNull { byThread["AGENT:$it"] },
        Panel.RECENT to all,
        Panel.ROUTINES to routines.filter { row -> all.any { it.thread == row.thread } }.sortedBy { it.time }
    ), turns, (home.bots + home.rooms).filter { it["unread"] == JsonPrimitive(true) && it["hidden"] != JsonPrimitive(true) }.map {
        UnreadRow(it.text("threadId").orEmpty(), it.text("name").orEmpty().take(100),
            it["createdAt"]?.jsonPrimitive?.longOrNull ?: 0, it.text("preview")?.take(500)?.ifBlank { null })
    })
}

internal fun ServerState.projection(home: Home, routines: List<Tile>): Projection {
    val pins = (collections[SyncNames.PINS]?.get(SyncNames.SNAPSHOT)?.value as? JsonObject).objects("items")
        .filter { it.text("kind") in setOf("agent", "bot") }.mapNotNull { it.text("id") }
    val needs = runtime.objects("pendingApprovals").mapNotNull { it.text("agentId") ?: it.text("botId") }.toSet()
    val working = home.bots.filter { working(it.text("id")!!) } +
        home.rooms.filter { it["working"] == JsonPrimitive(true) }
    return project(home, needs, pins, routines, working.mapNotNull { it.text("threadId") }.toSet())
}

internal fun calendarRows(calendar: JsonObject, now: Long): List<Tile> {
    val entries = calendar.objects("routines").associateBy { it.text("id") }
    return calendar.objects("scheduled").mapNotNull { row ->
        val entry = entries[row.text("routineId") ?: return@mapNotNull null] ?: return@mapNotNull null
        if (entry["active"] != JsonPrimitive(true)) return@mapNotNull null
        val owner = entry["owner"] as? JsonObject ?: return@mapNotNull null
        val thread = when (owner.text("kind")) {
            "agent" -> "AGENT:" + (owner.text("agentId") ?: return@mapNotNull null)
            "channel" -> "CHANNEL:" + (owner.text("channelId") ?: return@mapNotNull null)
            else -> return@mapNotNull null
        }
        var at = 0L
        for (gap in row.getValue("times").jsonArray) {
            at = Math.addExact(at, gap.jsonPrimitive.long.also { require(it >= 0) })
            if (at >= now) return@mapNotNull Tile(thread, entry.text("name")?.take(100) ?: return@mapNotNull null, at)
        }
        null
    }
}

internal suspend fun OpenBotRpc.calendar(includeHistory: Boolean = false): RoutineWindow {
    val now = Instant.now()
    val body = buildJsonObject {
        put("from", (if (includeHistory) now.minusSeconds(86400) else now).toString())
        put("to", now.plusSeconds(86400).toString())
        put("upcomingRunLimit", 20)
    }
    return routineWindow(http(Route("POST", "/v1/routine-calendar"), body, capabilities).jsonObject, now.toEpochMilli())
}

internal enum class Turn { WORKING, NEEDS, DONE }
internal class TurnUpdates {
    private val shown = mutableMapOf<String, Pair<Turn,Long>>()
    val threads get() = shown.keys.toSet()
    fun update(thread: String, next: Turn, now: Long): Turn? {
        val last = shown[thread]
        if (next == Turn.DONE) return if (shown.remove(thread) == null) null else next
        if (last?.first == next && now - last.second < 5000) return null
        shown[thread] = next to now
        return next
    }
}

internal fun targetId(scope: String, thread: String) =
    bot.openbot.nativeapp.protocol.openbot.remoteHostFingerprint("$scope/$thread")

internal fun Projection.resolveTarget(scope: String, target: String): String? =
    rows(Panel.RECENT).firstOrNull { targetId(scope, it.thread) == target }?.thread

internal data class RoutineWindow(val upcoming: List<Tile>, val recent: List<Tile>)

/** routine-calendar-v1 history uses per-routine gap encoding and parallel arrays.
 * The run ID is not a chat message ID. Route only to the owning conversation. */
internal fun routineWindow(calendar: JsonObject, now: Long): RoutineWindow {
    if (calendar["tooLarge"] == JsonPrimitive(true)) malformed()
    val routines = calendar.objects("routines").associateBy { it.text("id") }
    val recent = calendar.objects("history").mapNotNull { row ->
        val entry = routines[row.text("routineId") ?: return@mapNotNull null] ?: return@mapNotNull null
        val owner = entry["owner"] as? JsonObject ?: return@mapNotNull null
        val thread = when (owner.text("kind")) {
            "agent" -> "AGENT:" + segment(owner.string("agentId"))
            "channel" -> "CHANNEL:" + segment(owner.string("channelId"))
            else -> return@mapNotNull null
        }
        val times = row.getValue("times").jsonArray
        val statuses = row.getValue("statuses").jsonArray
        if (times.size != statuses.size || times.size != row.getValue("ids").jsonArray.size) malformed()
        var at = 0L
        var latest: Tile? = null
        for ((i, gap) in times.withIndex()) {
            at = Math.addExact(at, gap.jsonPrimitive.long.also { require(it >= 0) })
            if (at > now) break
            val status = when (statuses[i].jsonPrimitive.content) {
                "succeeded" -> "Completed"
                "needs-attention" -> "Needs attention"
                "failed" -> "Failed"
                "interrupted" -> "Interrupted"
                "cancelled" -> "Cancelled"
                "running" -> "Running"
                "queued" -> "Queued"
                else -> continue
            }
            latest = Tile(thread, "${entry.string("name").take(100)} · $status", at)
        }
        latest
    }
    return RoutineWindow(calendarRows(calendar, now), recent.sortedByDescending { it.time })
}
