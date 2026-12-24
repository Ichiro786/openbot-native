package bot.openbot.nativeapp.data

import bot.openbot.nativeapp.protocol.Outgoing
import bot.openbot.nativeapp.protocol.Snapshot
import kotlin.random.Random

internal fun reconnectDelay(base: Long) =
    Random.nextLong(base * 8 / 10, base * 12 / 10 + 1).coerceAtMost(30_000L)

internal fun Outgoing.deliverable(home: WorkspaceState) = !failed && when {
    botId != null && roomId == null -> home.bots.any { it.id == botId && it.threadId == threadId }
    roomId != null && botId == null -> home.rooms.any { it.id == roomId && it.threadId == threadId }
    else -> false
}

// Only a live request can grant permission. Never restore approval cards from disk.
internal fun WorkspaceState.cacheSnapshot() = Snapshot(
    bots.map { bot -> bot.copy(messages = bot.messages?.filter { it.card == null }) },
    rooms, sections, null,
)

internal fun Snapshot.cachedHome() = WorkspaceState(loaded = true,
    bots = bots.map { bot -> bot.copy(messages = bot.messages?.filter { it.card == null }) },
    rooms = rooms.map { it.copy(working = false) }, sections = sections)

// A missing log has not been subscribed yet. An empty log authoritatively clears its history.
internal fun WorkspaceState.revalidated(next: WorkspaceState, denied: Set<String> = emptySet()): WorkspaceState {
    if (!loaded) return next
    if (next.link is Link.Syncing) return copy(
        link = next.link, working = emptySet(), steerQueue = emptyMap(),
        bots = bots.map { bot -> bot.copy(messages = bot.messages
            ?.takeUnless { bot.threadId in denied }?.filter { it.card == null }) },
        rooms = rooms.map { room -> room.copy(working = false,
            messages = room.messages?.takeUnless { room.threadId in denied }) },
    )
    if (next.link !is Link.Online) return next
    val previousBots = bots.associateBy { it.threadId }
    val previousRooms = rooms.associateBy { it.threadId }
    return next.copy(
        bots = next.bots.map { bot ->
            if (bot.messages != null || bot.threadId in denied) bot else
                bot.copy(messages = previousBots[bot.threadId]?.messages?.filter { it.card == null })
        },
        rooms = next.rooms.map { room ->
            if (room.messages != null || room.threadId in denied) room else
                room.copy(messages = previousRooms[room.threadId]?.messages)
        },
    )
}
