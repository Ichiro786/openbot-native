package bot.openbot.nativeapp.ui.home

import bot.openbot.nativeapp.ui.theme.tint
import bot.openbot.nativeapp.ui.common.chatBounds
import bot.openbot.nativeapp.ui.common.rowAnchor
import bot.openbot.nativeapp.ui.common.chatBoundsKey
import androidx.compose.animation.animateColorAsState
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import bot.openbot.nativeapp.ui.avatar.RoomAvatar
import bot.openbot.nativeapp.ui.avatar.BloubTileFill
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BackHand
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import bot.openbot.nativeapp.ui.common.pressScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.ui.common.dot
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.HomeLayout
import bot.openbot.nativeapp.protocol.Room
import bot.openbot.nativeapp.ui.avatar.Mood
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import bot.openbot.nativeapp.ui.common.TeamFace
import bot.openbot.nativeapp.ui.chat.TypingDots
import bot.openbot.nativeapp.ui.chat.preview
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.common.whenText
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.Cookie9
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.motion
import bot.openbot.nativeapp.ui.theme.mix

/** One line of the Tonal chats list: a bot's current conversation or a room. */
sealed interface ChatEntry {
    val key: String
    val at: Long
    val section: String?

    data class OfBot(val bot: Bot) : ChatEntry {
        override val key get() = HomeLayout.botKey(bot.id)
        override val at get() = bot.updatedAt
        override val section get() = bot.section?.takeIf { it.isNotBlank() }
    }

    data class OfRoom(val room: Room) : ChatEntry {
        override val key get() = "room-${room.id}"
        override val at get() = room.messages?.lastOrNull { !it.hidden }?.at ?: room.createdAt
        override val section get() = room.section?.takeIf { it.isNotBlank() }
    }
}

/** The key the row shares with its chat screen for the Home → Chat container transform. */
val ChatEntry.boundsKey: String get() = when (this) {
    is ChatEntry.OfBot -> chatBoundsKey(bot.id, null)
    is ChatEntry.OfRoom -> chatBoundsKey(null, room.id)
}

fun Bot.unreadChats(): Int = tasks.count { it.unread && !it.hidden && !it.archived }.coerceAtLeast(if (unread) 1 else 0)

/** The home's two groups as this phone arranges them: pinned bots and rooms, then every other chat once. */
data class HomeLists(val pinned: List<ChatEntry>, val chats: List<ChatEntry>) {
    val keys get() = (pinned + chats).map { it.key }
}

/** By default bots keep the fleet's saved order and rooms come after them, newest first; a saved [layout] overrides both. */
fun homeLists(state: WorkspaceState, layout: HomeLayout): HomeLists {
    val bots = state.bots.filter { !it.hidden }
    val rooms = state.rooms.map { ChatEntry.OfRoom(it) }.sortedByDescending { it.at }
    val (pinnedRooms, otherRooms) = rooms.partition { it.room.id in layout.pinnedRooms || it.room.raw["pinned"] == kotlinx.serialization.json.JsonPrimitive(true) }
    fun arranged(list: List<ChatEntry>): List<ChatEntry> {
        val byKey = list.associateBy { it.key }
        return layout.arranged(list.map { it.key }).map(byKey::getValue)
    }
    return HomeLists(
        arranged(bots.filter { it.pinned }.map { ChatEntry.OfBot(it) } + pinnedRooms),
        arranged(bots.filter { !it.pinned }.map { ChatEntry.OfBot(it) } + otherRooms),
    )
}

@Composable
fun TonalHeader(
    label: String,
    link: Link,
    places: List<Pair<String, String>>,
    active: String,
    photo: androidx.compose.ui.graphics.ImageBitmap?,
    switchTo: (String) -> Unit,
    addPlace: () -> Unit,
    openSettings: () -> Unit,
    createBot: () -> Unit,
    title: (@Composable () -> Unit)? = null,
) {
    Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 8.dp)) {
        HomeTopRow(HeaderLook.Tonal, label, link, places, active, photo, Icons.Rounded.Settings, switchTo, addPlace, openSettings, createBot)
        if (title != null) title() else Text("Chats", style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 6.dp))
    }
}

fun LazyListScope.tonalHome(
    state: WorkspaceState,
    pinned: List<ChatEntry>,
    entries: List<ChatEntry>,
    folders: List<String>,
    collapsed: Set<String>,
    toggle: (String) -> Unit,
    open: (Bot) -> Unit,
    openRoom: (Room) -> Unit,
) {
    if (pinned.isNotEmpty()) {
        item(key = "pinned-label") { Label("Pinned") }
        item(key = "pinned") {
            PinnedRow(pinned) { entry, _, _, _ ->
                when (entry) {
                    is ChatEntry.OfBot -> PinnedCookie(entry.bot, state) { open(entry.bot) }
                    is ChatEntry.OfRoom -> PinnedRoomCookie(entry.room, state) { openRoom(entry.room) }
                }
            }
        }
    }
    val (loose, sections) = byFolder(entries, folders)
    val rows = buildList<@Composable (top: Boolean, bottom: Boolean) -> Unit> {
        loose.forEach { entry -> add { top, bottom -> EntryRow(entry, state, top, bottom, open, openRoom) } }
        sections.forEach { (name, list) ->
            val expanded = name !in collapsed
            add { top, bottom -> FolderRow(name, list, expanded, top, bottom) { toggle(name) } }
            if (expanded) list.forEach { entry -> add { top, bottom -> EntryRow(entry, state, top, bottom, open, openRoom, indent = true) } }
        }
    }
    val keys = buildList {
        loose.forEach { add(it.boundsKey) }
        sections.forEach { (name, list) ->
            add("folder-$name")
            if (name !in collapsed) list.forEach { add("group/$name/${it.key}") }
        }
    }
    if (rows.isNotEmpty()) item(key = "chats-gap") { Spacer(Modifier.height(10.dp)) }
    rows.forEachIndexed { index, row ->
        item(key = keys[index], contentType = if (keys[index].startsWith("folder-")) "folder" else "chat") {
            Box(homeItem().padding(horizontal = 12.dp, vertical = 1.dp)) { row(index == 0, index == rows.lastIndex) }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 20.dp, top = 10.dp, bottom = 8.dp))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinnedCookie(bot: Bot, state: WorkspaceState, onClick: () -> Unit) {
    val haptic = rememberHaptic()
    val theme = LocalOpenBot.current
    val scheme = MaterialTheme.colorScheme
    val tint = BotColors.of(bot.tint)
    val ground = if (theme.dark) mix(tint, scheme.surface, 0.30f) else mix(tint, Color.White, 0.20f)
    var menu by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    val point = pressPoint(press)
    var menuPoint by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    Column(
        Modifier.width(84.dp).pressScale(press, 0.9f).clip(RoundedCornerShape(20.dp))
            .combinedClickable(press, LocalIndication.current, role = Role.Button, onClick = { haptic(Haptic.TAP); onClick() }, onLongClick = { haptic(Haptic.LONG); run { menuPoint = point; menu = true } })
            .padding(vertical = 6.dp).testTag("tile.${bot.name}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(78.dp)) {
            Box(Modifier.size(78.dp).clip(Cookie9).background(ground), contentAlignment = Alignment.Center) {
                TeamFace(bot, Modifier.size(PinnedBotFace)) {
                    PixelSprite(bot.body, tint, Modifier.size(PinnedBotFace), bot.mood(state), eyes = Color.White, identity = bot.id)
                }
            }
            val ring = scheme.surfaceContainer
            when {
                bot.mood(state) == Mood.Working -> Box(
                    Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp).size(22.dp).background(ring, CircleShape).padding(3.dp),
                ) { CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp)) }
                bot.unread -> Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 1.dp, y = (-1).dp).size(15.dp).background(ring, CircleShape).padding(2.5.dp).background(scheme.primary, CircleShape),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(bot.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        BotMenu(bot, menu, menuPoint) { menu = false }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PinnedRoomCookie(room: Room, state: WorkspaceState, onClick: () -> Unit) {
    val haptic = rememberHaptic()
    val scheme = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    val point = pressPoint(press)
    var menuPoint by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val members = room.members(state)
    Column(
        Modifier.width(84.dp).pressScale(press, 0.9f).clip(RoundedCornerShape(20.dp))
            .combinedClickable(press, LocalIndication.current, role = Role.Button, onClick = { haptic(Haptic.TAP); onClick() }, onLongClick = { haptic(Haptic.LONG); menuPoint = point; menu = true })
            .padding(vertical = 6.dp).testTag("tile.room.${room.name}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(78.dp)) {
            Box(Modifier.size(78.dp).clip(Cookie9).background(scheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                RoomAvatar(members, PinnedBotFace, working = room.working, room = room)
            }
            val ring = scheme.surfaceContainer
            when {
                room.working || room.threadId in state.working -> Box(
                    Modifier.align(Alignment.BottomEnd).offset(x = 2.dp, y = 2.dp).size(22.dp).background(ring, CircleShape).padding(3.dp),
                ) { CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(16.dp)) }
                room.unread -> Box(
                    Modifier.align(Alignment.TopEnd).offset(x = 1.dp, y = (-1).dp).size(15.dp).background(ring, CircleShape).padding(2.5.dp).background(scheme.primary, CircleShape),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(room.title(members), style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
        RoomMenu(room, menu, menuPoint) { menu = false }
    }
}

@Composable
private fun segmentColor() = if (LocalOpenBot.current.dark) MaterialTheme.colorScheme.surfaceContainerHigh
    else MaterialTheme.colorScheme.surfaceContainerLowest

@Composable
private fun Segment(top: Boolean, bottom: Boolean, modifier: Modifier = Modifier, picked: Boolean = false, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(topStart = if (top) 26.dp else 6.dp, topEnd = if (top) 26.dp else 6.dp, bottomStart = if (bottom) 26.dp else 6.dp, bottomEnd = if (bottom) 26.dp else 6.dp)
    val ground = animateColorAsState(
        if (picked) scheme.secondaryContainer else segmentColor(),
        motion.effects(), label = "segment",
    )
    Box(modifier.fillMaxWidth().clip(shape).drawBehind { drawRect(ground.value) }) { content() }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EntryRow(
    entry: ChatEntry,
    state: WorkspaceState,
    top: Boolean,
    bottom: Boolean,
    open: (Bot) -> Unit,
    openRoom: (Room) -> Unit,
    indent: Boolean = false,
) {
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    val point = pressPoint(press)
    var menuPoint by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val home = LocalHome.current
    val picked = entry.key in home.selected
    val row = Modifier.chatBounds(entry.boundsKey)
        .rowAnchor(entry.boundsKey, if (top && bottom) 26.dp else 6.dp, segmentColor())
        .pressScale(press, 0.97f)
    SwipeBotRow((entry as? ChatEntry.OfBot)?.bot) {
    Segment(top, bottom, row, picked) {
        Row(
            Modifier.fillMaxWidth()
                .combinedClickable(
                    interactionSource = press,
                    indication = LocalIndication.current,
                    role = Role.Button,
                    onClick = {
                        haptic(Haptic.TAP)
                        if (home.selecting) home.toggle(entry.key)
                        else when (entry) { is ChatEntry.OfBot -> open(entry.bot); is ChatEntry.OfRoom -> openRoom(entry.room) }
                    },
                    onLongClick = {
                        haptic(Haptic.LONG)
                        if (home.selecting) home.toggle(entry.key) else run { menuPoint = point; menu = true }
                    },
                )
                .semantics { if (home.selecting) selected = picked }
                .padding(start = if (indent) 24.dp else 14.dp, end = 14.dp, top = 12.dp, bottom = 12.dp)
                .testTag(when (entry) { is ChatEntry.OfBot -> "row.${entry.bot.name}"; is ChatEntry.OfRoom -> "room.${entry.room.name}" }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (entry) {
                is ChatEntry.OfBot -> BotRowBody(entry.bot, state)
                is ChatEntry.OfRoom -> RoomRowBody(entry.room, state)
            }
            if (home.selecting) SelectMark(picked)
        }
        when (entry) {
            is ChatEntry.OfBot -> BotMenu(entry.bot, menu, menuPoint) { menu = false }
            is ChatEntry.OfRoom -> RoomMenu(entry.room, menu, menuPoint) { menu = false }
        }
    }
    }
}

@Composable
private fun RoundSprite(body: String?, color: String?, size: androidx.compose.ui.unit.Dp, mood: Mood, identity: String) {
    val theme = LocalOpenBot.current
    val tint = BotColors.of(color)
    val ground = if (theme.dark) mix(tint, MaterialTheme.colorScheme.surface, 0.28f) else mix(tint, Color.White, 0.16f)
    Box(Modifier.size(size).background(ground, CircleShape), contentAlignment = Alignment.Center) {
        PixelSprite(body, tint, Modifier.size(size * BloubTileFill), mood, identity = identity)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.BotRowBody(bot: Bot, state: WorkspaceState) {
    val scheme = MaterialTheme.colorScheme
    val mood = bot.mood(state)
    val unread = bot.unreadChats()
    TeamFace(bot, Modifier.size(RowBotFace)) {
        RoundSprite(bot.body, bot.tint, RowBotFace, mood, bot.id)
    }
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(bot.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(
                whenText(bot.updatedAt), style = MaterialTheme.typography.labelSmall,
                color = if (unread > 0) scheme.primary else scheme.onSurfaceVariant,
                fontWeight = if (unread > 0) FontWeight.Bold else null,
            )
        }
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val last = bot.messages?.lastOrNull { !it.hidden && it.kind != "activity" }?.let(::preview) ?: bot.raw.str("preview")?.ifBlank { null } ?: bot.description.ifBlank { "Say hello" }
            when (mood) {
                Mood.Waiting -> {
                    NeedsYou()
                    Spacer(Modifier.width(6.dp))
                    Text(last, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                Mood.Working -> {
                    TypingDots(scheme.primary, dot = 5)
                    Spacer(Modifier.width(6.dp))
                    Text(bot.task?.title?.takeIf { it.isNotBlank() } ?: "Working…", style = MaterialTheme.typography.bodyMedium, color = scheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                }
                else -> Text(last, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            if (unread > 0) UnreadBadge(unread)
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.RoomRowBody(room: Room, state: WorkspaceState) {
    val scheme = MaterialTheme.colorScheme
    val members = room.memberIds.mapNotNull { id -> state.bots.firstOrNull { it.id == id } }
    RoomAvatar(members, RowBotFace, working = room.working, room = room)
    Spacer(Modifier.width(14.dp))
    Column(Modifier.weight(1f)) {
        val at = room.messages?.lastOrNull { !it.hidden }?.at ?: room.createdAt
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(room.name.ifBlank { members.joinToString { it.name } }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Text(whenText(at), style = MaterialTheme.typography.labelSmall, color = if (room.unread) scheme.primary else scheme.onSurfaceVariant, fontWeight = if (room.unread) FontWeight.Bold else null)
        }
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val last = room.messages?.lastOrNull { !it.hidden && it.kind != "activity" }
            val speaker = last?.from?.let { id -> state.bots.firstOrNull { it.id == id }?.name }
            val text = when {
                room.working || room.threadId in state.working -> "Working…"
                last == null -> members.joinToString { it.name }
                speaker != null && !last.isUser -> "$speaker: ${preview(last)}"
                else -> preview(last)
            }
            Text(text, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            if (room.unread) UnreadBadge(1)
        }
    }
}

@Composable
private fun FolderRow(name: String, entries: List<ChatEntry>, expanded: Boolean, top: Boolean, bottom: Boolean, onToggle: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptic = rememberHaptic()
    val turn by animateFloatAsState(if (expanded) 180f else 0f, motion.spatialFast(), label = "folder")
    val unread = entries.count { (it is ChatEntry.OfBot && it.bot.unread) || (it is ChatEntry.OfRoom && it.room.unread) }
    var menu by remember { mutableStateOf(false) }
    FolderMenu(name, menu) { menu = false }
    Segment(top, bottom) {
        Row(
            Modifier.fillMaxWidth().combinedClickable(
                role = Role.Button,
                onClickLabel = if (expanded) "Collapse $name" else "Expand $name",
                onLongClickLabel = "Folder actions",
                onLongClick = { haptic(Haptic.LONG); menu = true },
                onClick = { haptic(Haptic.TAP); onToggle() },
            )
                .padding(horizontal = 14.dp, vertical = 12.dp).testTag("folder.$name"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(46.dp).background(scheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Folder, null, tint = scheme.onSecondaryContainer)
            }
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val chats = if (entries.size == 1) "1 chat" else "${entries.size} chats"
                Text(if (unread > 0) "$chats · $unread unread" else chats, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
            Icon(Icons.Rounded.ExpandMore, null, Modifier.graphicsLayer { rotationZ = turn }, tint = scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NeedsYou() {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.background(scheme.tertiaryContainer, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Rounded.BackHand, null, Modifier.size(12.dp), tint = scheme.onTertiaryContainer)
        Spacer(Modifier.width(4.dp))
        Text("Needs you", style = MaterialTheme.typography.labelMedium, color = scheme.onTertiaryContainer)
    }
}

@Composable
private fun UnreadBadge(count: Int) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier.padding(start = 8.dp).height(20.dp).widthIn(min = 20.dp).background(scheme.primary, CircleShape).padding(horizontal = 6.dp),
        contentAlignment = Alignment.Center,
    ) { Text(if (count > 99) "99+" else "$count", style = MaterialTheme.typography.labelSmall, color = scheme.onPrimary) }
}
