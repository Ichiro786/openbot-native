package bot.openbot.nativeapp.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put

/**
 * The order of the home's folders (the workspace's sidebar sections), kept the way the desktop keeps it: the synced app
 * preference `openbot.sidebarSectionOrder.v1` (`shared/synced-prefs.ts`), a JSON list of sidebar section ids in which a
 * named folder is `section:<name>` and the sidebar's own groups are `builtin:…`. The phone moves only the named
 * folders; the desktop's built-in groups keep their places.
 */
object FolderOrder {
    const val PREF = "openbot.sidebarSectionOrder.v1"
    private const val SECTION = "section:"

    /**
     * [present] (the folders in use, in their natural order) arranged by [saved]. A folder [saved] never placed goes
     * beside the natural neighbour it was saved next to, as `orderedSidebarSections` in `src/lib/sidebar-layout.ts` does,
     * so a new folder shows up where the desktop would show it.
     */
    fun ordered(present: List<String>, saved: List<String>): List<String> {
        val visible = present.distinct()
        val visibleSet = visible.toSet()
        val result = saved.distinct().filter { it in visibleSet }.toMutableList()
        if (result.isEmpty()) return visible
        for ((index, id) in visible.withIndex()) {
            if (id in result) continue
            val predecessor = visible.subList(0, index).asReversed().firstOrNull { it in result }
            val successor = visible.subList(index + 1, visible.size).firstOrNull { it in result }
            val before = predecessor?.let(result::indexOf) ?: -1
            val after = successor?.let(result::indexOf) ?: -1
            when {
                before >= 0 && (after < 0 || before < after) -> result.add(before + 1, id)
                after >= 0 -> result.add(after, id)
                else -> result.add(id)
            }
        }
        return result
    }

    /** The folder names in a synced value, in its order; anything unreadable is no order at all. */
    fun names(synced: String?): List<String> = ids(synced).mapNotNull { it.takeIf { id -> id.startsWith(SECTION) }?.removePrefix(SECTION) }

    /**
     * The synced value with the named folders in [names]' order, written over [previous]: built-in groups stay where they
     * were, and named folders take the slots named folders held, in the new order. Folders [previous] lacked go after the
     * last named one.
     */
    fun synced(previous: String?, names: List<String>): String {
        val before = ids(previous)
        val wanted = names.distinct().map { SECTION + it }
        // each slot a named folder held takes the next folder in the new order; built-in groups stay put
        var placed = 0
        val result = mutableListOf<String>()
        for (id in before) {
            if (!id.startsWith(SECTION)) result += id
            else if (placed < wanted.size) result += wanted[placed++]
        }
        while (placed < wanted.size) {
            val last = result.indexOfLast { it.startsWith(SECTION) }
            result.add(if (last < 0) result.size else last + 1, wanted[placed++])
        }
        return JsonArray(result.map(::JsonPrimitive)).toString()
    }

    private fun ids(synced: String?): List<String> = runCatching {
        (WireJson.parseToJsonElement(synced ?: return emptyList()) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
    }.getOrNull().orEmpty()

    /** The value and change time `GET /api/settings-sync/ui` holds for the folder order, if the workspace keeps one. */
    fun fromPrefs(prefs: JsonObject?): Pair<String?, Long>? {
        val entry = prefs?.obj(PREF) ?: return null
        return entry.str("value") to (entry.long("at") ?: 0L)
    }
}

/**
 * Bots and rooms moved among folders on the home: a flat list of keys in which a folder's header (`folder:<name>`, or
 * `folder:` for chats in no folder) is followed by its chats. What the list now says each chat's folder is.
 */
object FolderMoves {
    const val HEADER = "folder:"

    fun header(name: String?) = HEADER + name.orEmpty()

    fun isHeader(key: String) = key.startsWith(HEADER)

    /** Each chat key with the folder above it; a chat before every header is in no folder. */
    fun folders(flat: List<String>): Map<String, String?> {
        var current: String? = null
        val out = LinkedHashMap<String, String?>()
        for (key in flat) {
            if (isHeader(key)) current = key.removePrefix(HEADER).ifEmpty { null }
            else out[key] = current
        }
        return out
    }

    /** The chats whose folder differs between [before] and [after], with their new folder (null: none). */
    fun changed(before: List<String>, after: List<String>): Map<String, String?> {
        val was = folders(before)
        return folders(after).filter { (key, folder) -> was[key] != folder }
    }

    /**
     * Where [key] may go when dragged [by] places in [flat]: a chat [fixed] in its folder (a room, which the workspace
     * keeps in its folder) never crosses a header, and nothing goes above the first header.
     */
    fun clamp(flat: List<String>, key: String, by: Int, fixed: Boolean): Int {
        val from = flat.indexOf(key)
        if (from < 0 || by == 0) return 0
        var to = (from + by).coerceIn(0, flat.lastIndex)
        if (flat.isNotEmpty() && isHeader(flat[0])) to = to.coerceAtLeast(1)
        if (fixed) {
            val top = (from downTo 0).firstOrNull { isHeader(flat[it]) }?.plus(1) ?: 0
            val bottom = (from until flat.size).firstOrNull { isHeader(flat[it]) }?.minus(1) ?: flat.lastIndex
            to = to.coerceIn(top, bottom)
        }
        return to - from
    }
}

/** `GET /api/settings-sync/ui`: the person's synced app preferences. The workspace answers 403 or 404 where it keeps none for this session. */
suspend fun WorkspaceClient.syncedPrefs(): JsonObject? = (request("GET", "/api/settings-sync/ui") as? JsonObject)?.obj("prefs")

/** `PUT /api/settings-sync/ui`: one synced preference, changed at [at]. False when a newer change was kept. */
suspend fun WorkspaceClient.putSyncedPref(name: String, value: String?, at: Long): Boolean {
    val body = buildJsonObject {
        put("name", name)
        if (value == null) put("value", kotlinx.serialization.json.JsonNull) else put("value", value)
        put("at", at)
    }
    return (request("PUT", "/api/settings-sync/ui", body) as? JsonObject)?.bool("ok") != false
}
