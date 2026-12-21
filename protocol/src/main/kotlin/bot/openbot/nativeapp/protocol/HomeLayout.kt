package bot.openbot.nativeapp.protocol

/**
 * How one workspace's home is arranged on this phone: the rooms pinned beside the pinned bots, and the order of every
 * home entry by key (a bot's id, or `room-` and a room's id). Bots' pins and order also live in the workspace; rooms'
 * only here.
 */
data class HomeLayout(val pinnedRooms: Set<String> = emptySet(), val order: List<String> = emptyList()) {
    /** [keys] in the saved order. Keys never placed keep their own order and come first, so something new shows on top. */
    fun arranged(keys: List<String>): List<String> {
        if (order.isEmpty()) return keys
        val rank = order.withIndex().associate { it.value to it.index }
        val (placed, fresh) = keys.partition { it in rank }
        return fresh + placed.sortedBy { rank.getValue(it) }
    }

    /** [moved] put in this order among [all], the shown keys; ids no longer shown are dropped. */
    fun moved(all: List<String>, moved: List<String>): HomeLayout =
        copy(order = reordered(arranged(all), moved), pinnedRooms = pinnedRooms.filterTo(mutableSetOf()) { "$ROOM$it" in all })

    fun pin(roomId: String, on: Boolean) = copy(pinnedRooms = if (on) pinnedRooms + roomId else pinnedRooms - roomId)

    companion object {
        const val ROOM = "room-"
        private const val ESCAPE = "bot:"

        // Preserve existing orders while keeping arbitrary server IDs distinct from room keys.
        fun botKey(id: String) = if (id.startsWith(ROOM) || id.startsWith(ESCAPE)) ESCAPE + id else id
        fun botId(key: String) = key.takeUnless { it.startsWith(ROOM) }?.removePrefix(ESCAPE)
    }
}
