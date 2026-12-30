package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

internal const val NOTIFICATION_RULES = "notification-rules-v1"

/** What the host may tell this account about, as team-protocol/notification-rules-v1.ts lists it. */
internal val noticeKinds = listOf("input", "approval", "sign-in", "browser", "reply", "failed", "workflow", "channel", "thread")
internal val needsYouKinds = setOf("input", "approval", "sign-in", "browser")
private val neverMuted = setOf("input", "approval")

internal enum class NoticeLevel(val wire: String, val label: String) {
    DEFAULT("default", "As the server"), ALL("all", "Everything"), NEEDS_YOU("needs-me", "Only when I’m needed"),
    NOTHING("nothing", "Nothing"), CUSTOM("custom", "Chosen kinds");
    companion object { fun of(wire: String?) = entries.firstOrNull { it.wire == wire } }
}

internal data class NoticeException(val scope: String, val id: String, val level: NoticeLevel, val kinds: List<String> = emptyList(),
    val computer: Boolean = true, val phone: Boolean = true, val muted: Boolean = false, val until: Long? = null) {
    fun mutedAt(now: Long) = muted && (until == null || until > now)
    val plain get() = level == NoticeLevel.DEFAULT && !muted && computer && phone

    fun json() = buildJsonObject {
        put("scope", scope)
        put("id", if (scope == "server") "server" else segment(id))
        put("level", level.wire)
        put("kinds", JsonArray(kinds.map(::JsonPrimitive)))
        putJsonObject("devices") { put("computer", computer); put("phone", phone) }
        put("mute", if (!muted) JsonNull else buildJsonObject { put("until", until) })
    }
}

/** The account's own rules on one server. They hold on every device, so the host applies them before it sends a push. */
internal class NoticeRulesSnapshot(val kinds: List<String>, val onlyWhenAway: Boolean, val awaySeconds: Long, private val updatedAt: Long,
    val onlyMine: Boolean, val exceptions: List<NoticeException>, private val others: Set<String>) {

    fun exception(scope: String, id: String) = exceptions.firstOrNull { it.scope == scope && it.id == id }
        ?: NoticeException(scope, id, NoticeLevel.DEFAULT)

    fun allows(kind: String, agent: String?, channel: String?, now: Long): Boolean {
        if (kind != "channel" && onlyMine && agent in others) return false
        val chain = listOfNotNull(channel?.let { exception("channel", it) }, agent?.let { exception("agent", it) }, exception("server", "server"))
        if (chain.any { !it.phone } || kind !in neverMuted && chain.any { it.mutedAt(now) }) return false
        val chosen = chain.firstNotNullOfOrNull { rule ->
            when (rule.level) {
                NoticeLevel.DEFAULT -> null
                NoticeLevel.CUSTOM -> rule.kinds
                NoticeLevel.ALL -> noticeKinds
                NoticeLevel.NEEDS_YOU -> needsYouKinds
                NoticeLevel.NOTHING -> emptyList()
            }
        } ?: kinds
        return kind in chosen
    }

    fun defaults(kinds: List<String> = this.kinds, onlyWhenAway: Boolean = this.onlyWhenAway) = buildJsonObject {
        put("kinds", JsonArray(kinds.map(::JsonPrimitive)))
        put("phoneOnlyWhenAway", onlyWhenAway)
        put("awayAfterSeconds", awaySeconds)
        put("updatedAt", maxOf(System.currentTimeMillis(), updatedAt))
        if (onlyMine) put("onlyMyAgents", true)
    }

    companion object {
        fun from(value: JsonObject): NoticeRulesSnapshot {
            val defaults = value.record("defaults")
            return NoticeRulesSnapshot(defaults.kinds(), defaults.flag("phoneOnlyWhenAway"), defaults.count("awayAfterSeconds"),
                defaults.count("updatedAt"), defaults["onlyMyAgents"] == JsonPrimitive(true),
                value.rows("exceptions").mapNotNull { row ->
                    val devices = row.record("devices")
                    val mute = row["mute"] as? JsonObject
                    NoticeException(row.string("scope"), row.string("id"), NoticeLevel.of(row.text("level")) ?: return@mapNotNull null,
                        row.kinds(), devices.flag("computer"), devices.flag("phone"), mute != null, (mute?.get("until") as? JsonPrimitive)?.longOrNull)
                }, (value["otherMembersAgentIds"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.toSet())
        }

        private fun JsonObject.kinds() = (get("kinds") as? JsonArray ?: malformed())
            .mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.filter { it in noticeKinds }
    }
}

private suspend fun IntegrationSession.noticeRules(action: String, body: JsonObject, write: Boolean): JsonObject {
    if (NOTIFICATION_RULES !in offered) throw RpcFailure.Unsupported()
    return call(Route("POST", "/v1/notification-rules$action"), body, write).obj().also { NoticeRulesSnapshot.from(it) }
}

internal suspend fun IntegrationSession.noticeRules() = noticeRules("", emptyBody, false)
internal suspend fun IntegrationSession.setNoticeDefaults(defaults: JsonObject) =
    noticeRules("/defaults", buildJsonObject { put("defaults", defaults) }, true)

/** A rule that says nothing is removed, so the server's list holds only real exceptions. */
internal suspend fun IntegrationSession.setNoticeException(rule: NoticeException) =
    if (rule.plain) noticeRules("/exception/remove", buildJsonObject { put("scope", rule.scope); put("id", rule.id) }, true)
    else noticeRules("/exception", buildJsonObject { put("exception", rule.json()) }, true)

internal data class UnreadRow(val thread: String, val name: String, val time: Long, val text: String?)

/**
 * Picks the new answers to show while another app is in front. It goes by what the server counts as unread and by the time
 * of each chat's last message, so an answer that came during a dropped link is still shown, and none is shown twice.
 */
internal class UnreadAlerts(var seen: Long) {
    fun next(rows: List<UnreadRow>, busy: Set<String>, away: Boolean): List<UnreadRow> {
        val newest = rows.maxOfOrNull { it.time } ?: return emptyList()
        if (seen == 0L || !away) {
            seen = maxOf(seen, newest)
            return emptyList()
        }
        // An answer that is still being written waits, and so does the mark, or it would be skipped later.
        val waiting = rows.filter { it.time > seen && it.thread in busy }.minOfOrNull { it.time }
        val ready = rows.filter { it.time > seen && it.thread !in busy && (waiting == null || it.time < waiting) }
        if (ready.isNotEmpty()) seen = maxOf(seen, ready.maxOf { it.time })
        return ready.sortedBy { it.time }
    }
}
