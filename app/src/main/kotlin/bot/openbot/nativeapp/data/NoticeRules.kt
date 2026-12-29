package bot.openbot.nativeapp.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateMapOf

/**
 * Per-bot notification rules, kept on this phone: every notice, only when the bot @mentions the person or asks
 * them something, or none. The workspace has no such setting, so these filter what this phone draws.
 */
enum class NotifyRule(val label: String) { All("All messages"), Mentions("Only @mentions and asks"), Muted("Muted") }

object NoticeRules {
    private const val PREFS = "notice_rules"
    private const val ROOMS = "room_names"
    private val rules = mutableStateMapOf<String, NotifyRule>()
    /** Bots and channels that stay quiet until a time, or until they are turned on again (`Long.MAX_VALUE`). */
    private val quiet = mutableStateMapOf<String, Long>()
    private val rooms = HashMap<String, String>()
    private var prefs: SharedPreferences? = null
    private var roomPrefs: SharedPreferences? = null

    fun load(context: Context) {
        val store = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).also { prefs = it }
        store.all.forEach { (id, value) ->
            if (value is Long && id.startsWith(UNTIL)) quiet[id.removePrefix(UNTIL)] = value
        }
        store.all.forEach { (id, value) -> (value as? String)?.let { name -> NotifyRule.entries.firstOrNull { it.name == name }?.let { rules[id] = it } } }
        val names = context.getSharedPreferences(ROOMS, Context.MODE_PRIVATE).also { roomPrefs = it }
        names.all.forEach { (id, value) -> (value as? String)?.let { rooms[id] = it } }
    }

    operator fun get(botId: String?): NotifyRule = botId?.let { rules[it] } ?: NotifyRule.All

    fun set(botId: String, rule: NotifyRule) {
        if (rule == NotifyRule.All) rules.remove(botId) else rules[botId] = rule
        prefs?.edit()?.apply { if (rule == NotifyRule.All) remove(botId) else putString(botId, rule.name) }?.apply()
    }

    fun quietUntil(id: String, now: Long = System.currentTimeMillis()): Long? = quiet[id]?.takeIf { it > now }

    fun quiet(id: String, until: Long?) {
        if (until == null) quiet.remove(id) else quiet[id] = until
        prefs?.edit()?.apply { if (until == null) remove(UNTIL + id) else putLong(UNTIL + id, until) }?.apply()
    }

    /** Whether a notice of [kind] from [botId] is drawn; an ask (approval, question, sign-in, secret) is never muted to mentions-only. */
    fun allows(botId: String?, kind: String?, mentionsYou: Boolean): Boolean = when {
        botId != null && quietUntil(botId) != null && kind !in ASKS -> false
        else -> when (get(botId)) {
            NotifyRule.All -> true
            NotifyRule.Muted -> false
            NotifyRule.Mentions -> mentionsYou || kind in ASKS
        }
    }

    private const val UNTIL = "until:"
    private val ASKS = setOf("approval", "question", "sign-in", "secret", "ask", "input", "browser")

    /** Room names for pushes, which carry only the room's id: refreshed whenever the workspace's rooms change. */
    fun rememberRooms(names: Map<String, String>) {
        if (names.all { (id, name) -> rooms[id] == name }) return
        rooms.putAll(names)
        roomPrefs?.edit()?.apply { names.forEach { (id, name) -> putString(id, name) } }?.apply()
    }

    fun roomName(id: String?): String? = id?.let { rooms[it] }
}
