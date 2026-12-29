package bot.openbot.nativeapp.ui.home

import bot.openbot.nativeapp.ui.theme.tint
import bot.openbot.nativeapp.ui.common.chatBounds
import bot.openbot.nativeapp.ui.common.chatBoundsKey
import bot.openbot.nativeapp.ui.common.rowAnchor
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.FlingBehavior
import androidx.compose.foundation.gestures.ScrollScope
import androidx.compose.foundation.gestures.ScrollableDefaults
import androidx.compose.animation.core.animate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.util.lerp
import kotlin.math.abs
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.ui.common.dot
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.Room
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.avatar.Mood
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import bot.openbot.nativeapp.ui.common.TeamFace
import bot.openbot.nativeapp.ui.avatar.RoomAvatar
import bot.openbot.nativeapp.ui.chat.TypingDots
import bot.openbot.nativeapp.ui.chat.preview
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.pressScale
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.common.whenText
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.motion
import bot.openbot.nativeapp.ui.theme.glass
import bot.openbot.nativeapp.ui.theme.mix

/** How the AMOLED Pixel and Ink homes differ while sharing one list. */
enum class FlatStyle { Pixel, Ink }

@Composable
private fun accent(style: FlatStyle): Color =
    if (style == FlatStyle.Ink) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.tertiary

@Composable
fun FlatHeader(
    style: FlatStyle,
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
        HomeTopRow(
            if (style == FlatStyle.Ink) HeaderLook.Glass else HeaderLook.Solid,
            label, link, places, active, photo, Icons.Rounded.Person, switchTo, addPlace, openSettings, createBot,
        )
        if (title != null) title() else if (style == FlatStyle.Pixel) {
            Text("Your bots", style = MaterialTheme.typography.displaySmall, modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 4.dp))
        }
    }
}

fun LazyListScope.flatHome(
    style: FlatStyle,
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
        if (style == FlatStyle.Pixel) item(key = "pinned") { PixelCarousel(pinned, state, open, openRoom) }
        else {
            item(key = "pinned-label") { Label("Pinned") }
            item(key = "pinned") {
                PinnedRow(pinned) { entry, _, _, _ ->
                    when (entry) {
                        is ChatEntry.OfBot -> BareTile(entry.bot, state) { open(entry.bot) }
                        is ChatEntry.OfRoom -> BareRoomTile(entry.room, state) { openRoom(entry.room) }
                    }
                }
            }
        }
    }
    val bots = state.bots.count { !it.hidden }
    item(key = "chats-label") {
        Row(Modifier.fillMaxWidth().padding(end = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) { Label("Chats") }
            if (style == FlatStyle.Pixel) {
                val rooms = state.rooms.size
                val text = listOfNotNull(
                    if (bots == 1) "1 bot" else "$bots bots",
                    if (rooms == 0) null else if (rooms == 1) "1 room" else "$rooms rooms",
                ).joinToString(" · ")
                Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 14.dp))
            }
        }
    }
    val (loose, grouped) = byFolder(entries, folders)
    loose.forEach { entry ->
        item(key = entry.boundsKey, contentType = "chat") { FlatRow(entry, state, style, open, openRoom, homeItem()) }
    }
    grouped.forEach { (name, list) ->
        val expanded = name !in collapsed
        item(key = "folder-$name", contentType = "folder") { FlatFolder(name, list, expanded, style, homeItem()) { toggle(name) } }
        if (expanded) list.forEach { entry ->
            item(key = "group/$name/${entry.key}", contentType = "chat") { FlatRow(entry, state, style, open, openRoom, homeItem()) }
        }
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 6.dp))
}

@Composable
internal fun PinnedRow(
    pinned: List<ChatEntry>,
    wide: Boolean = false,
    content: @Composable (ChatEntry, Modifier, Modifier, Modifier) -> Unit,
) {
    val list = rememberLazyListState()
    val decay = ScrollableDefaults.flingBehavior()
    val settle = motion.spatial<Float>()
    val still = LocalOpenBot.current.reducedMotion
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val bg = MaterialTheme.colorScheme.background
    val density = LocalDensity.current.density
    val fling = remember(list, decay, still, density) {
        if (still) decay else object : FlingBehavior {
            override suspend fun ScrollScope.performFling(initialVelocity: Float): Float {
                val remaining = with(decay) { performFling(initialVelocity) }
                if (!list.canScrollBackward || !list.canScrollForward) return remaining
                val item = list.layoutInfo.visibleItemsInfo.minByOrNull { abs(it.offset) } ?: return remaining
                // Only attract nearby cards after natural deceleration. A slow drag stays where released.
                if (shouldSettle(initialVelocity / density, item.offset, item.size)) {
                    var previous = 0f
                    animate(0f, item.offset.toFloat(), animationSpec = settle) { value, _ ->
                        scrollBy(value - previous)
                        previous = value
                    }
                }
                return remaining
            }
        }
    }
    LazyRow(
        state = list,
        flingBehavior = fling,
        contentPadding = PaddingValues(horizontal = if (wide) 16.dp else 12.dp),
        horizontalArrangement = Arrangement.spacedBy(if (wide) 12.dp else 4.dp),
        modifier = Modifier.fillMaxWidth().padding(top = if (wide) 12.dp else 0.dp)
            .testTag(if (wide) "home.carousel" else "home.pinned")
            .drawWithCache {
                val width = 16.dp.toPx()
                val edge = Size(width, size.height)
                val x = size.width - width
                val left = Brush.horizontalGradient(listOf(bg, Color.Transparent), 0f, width)
                val right = Brush.horizontalGradient(listOf(Color.Transparent, bg), x, size.width)
                onDrawWithContent {
                    drawContent()
                    val backward = list.canScrollBackward
                    val forward = list.canScrollForward
                    if (if (rtl) forward else backward) drawRect(left, size = edge)
                    if (if (rtl) backward else forward) drawRect(right, Offset(x, 0f), edge)
                }
            },
    ) {
        itemsIndexed(pinned, key = { _, entry -> entry.key }) { index, entry ->
            fun offset(): Float {
                val layout = list.layoutInfo
                val item = layout.visibleItemsInfo.firstOrNull { it.index == index } ?: return 1f
                return carouselOffset(item.offset, item.size, layout.mainAxisItemSpacing)
            }
            val layer = homeItem().graphicsLayer {
                val distance = if (still) 0f else abs(offset())
                scaleX = lerp(1f, if (wide) .95f else .97f, distance)
                scaleY = scaleX
                alpha = lerp(1f, .9f, distance)
                translationY = distance * 3.dp.toPx()
                if (wide) {
                    shape = RoundedCornerShape(32.dp)
                    clip = true
                }
            }
            fun parallax(amount: Int) = if (still) Modifier else Modifier.graphicsLayer {
                translationX = offset() * amount.dp.toPx() * (if (rtl) -1 else 1)
            }
            if (wide) content(entry, layer, parallax(9), parallax(-5))
            else Box(layer.rowAnchor(entry.boundsKey, 20.dp, bg)) { content(entry, Modifier, Modifier, Modifier) }
        }
    }
}

@Composable
private fun PixelCarousel(pinned: List<ChatEntry>, state: WorkspaceState, open: (Bot) -> Unit, openRoom: (Room) -> Unit) {
    val extra = (LocalDensity.current.fontScale - 1f).coerceAtLeast(0f)
    PinnedRow(pinned, wide = true) { entry, layer, avatar, text ->
        val card = layer.width(228.dp).height((188 + 72 * extra).dp).chatBounds(entry.boundsKey)
        when (entry) {
            is ChatEntry.OfBot -> PixelTile(entry.bot, state, card, avatar, text) { open(entry.bot) }
            is ChatEntry.OfRoom -> PixelRoomTile(entry.room, state, card, avatar, text) { openRoom(entry.room) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PixelTile(bot: Bot, state: WorkspaceState, modifier: Modifier, avatarModifier: Modifier, textModifier: Modifier, onClick: () -> Unit) {
    val tint = BotColors.of(bot.tint)
    val theme = LocalOpenBot.current
    val ground = if (theme.dark) mix(tint, Color(0xFF0B0B0C), 0.30f) else mix(tint, Color.White, 0.22f)
    val borderColor = if (theme.dark) tint.copy(alpha = 0.28f) else tint.copy(alpha = 0.18f)
    val ink = if (theme.dark) Color.White else MaterialTheme.colorScheme.onSurface
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    val point = pressPoint(press)
    var menuPoint by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    Box(
        modifier.rowAnchor(chatBoundsKey(bot.id, null), 32.dp, ground).pressScale(press, 0.96f).background(ground).border(1.dp, borderColor, RoundedCornerShape(32.dp))
            .combinedClickable(press, LocalIndication.current, role = Role.Button, onLongClickLabel = "More options", onClick = { haptic(Haptic.TAP); onClick() }, onLongClick = { haptic(Haptic.LONG); run { menuPoint = point; menu = true } })
            .padding(horizontal = 20.dp, vertical = 18.dp).testTag("tile.${bot.name}"),
    ) {
        TeamFace(bot, avatarModifier.size(PinnedCardFace).align(Alignment.TopStart)) {
            PixelSprite(bot.body, tint, avatarModifier.size(PinnedCardFace).align(Alignment.TopStart), bot.mood(state), eyes = Color.White, smooth = true, identity = bot.id, followTouch = true)
        }
        if (bot.mood(state) == Mood.Working) CircularProgressIndicator(Modifier.align(Alignment.TopEnd).size(18.dp), color = ink, strokeWidth = 2.dp)
        Column(textModifier.align(Alignment.BottomStart).fillMaxWidth()) {
            Text(bot.name, style = MaterialTheme.typography.headlineMedium, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val unread = bot.unreadChats()
            val sub = when {
                bot.waitingOnYou -> "Needs you"
                bot.mood(state) == Mood.Working -> "Working…"
                unread > 0 -> "$unread new"
                else -> bot.title.ifBlank { bot.description }
            }
            if (sub.isNotBlank()) {
                val subColor = if (theme.dark) mix(tint, Color.White, 0.55f) else mix(tint, Color.Black, 0.45f)
                Text(sub, style = MaterialTheme.typography.bodyLarge, color = subColor, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        BotMenu(bot, menu, menuPoint) { menu = false }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PixelRoomTile(room: Room, state: WorkspaceState, modifier: Modifier, avatarModifier: Modifier, textModifier: Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    val point = pressPoint(press)
    var menuPoint by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val members = room.members(state)
    val working = room.working || room.threadId in state.working
    Box(
        modifier.rowAnchor(chatBoundsKey(null, room.id), 32.dp, scheme.surfaceContainerHigh)
            .pressScale(press, 0.96f).background(scheme.surfaceContainerHigh)
            .border(1.dp, scheme.outlineVariant.copy(alpha = 0.35f), RoundedCornerShape(32.dp))
            .combinedClickable(press, LocalIndication.current, role = Role.Button, onLongClickLabel = "More options", onClick = { haptic(Haptic.TAP); onClick() }, onLongClick = { haptic(Haptic.LONG); menuPoint = point; menu = true })
            .padding(horizontal = 20.dp, vertical = 18.dp).testTag("tile.room.${room.name}"),
    ) {
        RoomAvatar(members, PinnedCardFace, avatarModifier.align(Alignment.TopStart), working = room.working, room = room)
        if (working) CircularProgressIndicator(Modifier.align(Alignment.TopEnd).size(18.dp), color = scheme.onSurface, strokeWidth = 2.dp)
        Column(textModifier.align(Alignment.BottomStart).fillMaxWidth()) {
            Text(room.title(members), style = MaterialTheme.typography.headlineMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = when {
                working -> "Working…"
                room.unread -> "New messages"
                else -> members.joinToString { it.name }
            }
            Text(sub, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        RoomMenu(room, menu, menuPoint) { menu = false }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BareRoomTile(room: Room, state: WorkspaceState, onClick: () -> Unit) {
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    val point = pressPoint(press)
    var menuPoint by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val members = room.members(state)
    Column(
        Modifier.width(86.dp).pressScale(press, 0.9f).clip(RoundedCornerShape(20.dp))
            .combinedClickable(press, LocalIndication.current, role = Role.Button, onClick = { haptic(Haptic.TAP); onClick() }, onLongClick = { haptic(Haptic.LONG); menuPoint = point; menu = true })
            .padding(vertical = 8.dp).testTag("tile.room.${room.name}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(PinnedBotFace + 8.dp), contentAlignment = Alignment.Center) {
            RoomAvatar(members, PinnedBotFace, working = room.working, room = room)
            if (room.unread) Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(11.dp).background(MaterialTheme.colorScheme.onSurface, CircleShape))
        }
        Spacer(Modifier.height(8.dp))
        Text(
            room.title(members), style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            fontWeight = if (room.unread) FontWeight.Bold else FontWeight.Normal,
        )
        RoomMenu(room, menu, menuPoint) { menu = false }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BareTile(bot: Bot, state: WorkspaceState, onClick: () -> Unit) {
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    val point = pressPoint(press)
    var menuPoint by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val unread = bot.unreadChats() > 0
    Column(
        Modifier.width(86.dp).pressScale(press, 0.9f).clip(RoundedCornerShape(20.dp))
            .combinedClickable(press, LocalIndication.current, role = Role.Button, onClick = { haptic(Haptic.TAP); onClick() }, onLongClick = { haptic(Haptic.LONG); run { menuPoint = point; menu = true } })
            .padding(vertical = 8.dp).testTag("tile.${bot.name}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(PinnedBotFace + 8.dp), contentAlignment = Alignment.Center) {
            TeamFace(bot, Modifier.size(PinnedBotFace)) {
                PixelSprite(bot.body, BotColors.of(bot.tint), Modifier.size(PinnedBotFace), bot.mood(state), identity = bot.id)
            }
            when {
                bot.mood(state) == Mood.Working -> CircularProgressIndicator(Modifier.align(Alignment.TopEnd).size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onSurface)
                unread -> Box(Modifier.align(Alignment.TopEnd).offset(x = 4.dp, y = (-4).dp).size(11.dp).background(MaterialTheme.colorScheme.onSurface, CircleShape))
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            bot.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
            fontWeight = if (unread) FontWeight.Bold else FontWeight.Normal,
        )
        BotMenu(bot, menu, menuPoint) { menu = false }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FlatRow(entry: ChatEntry, state: WorkspaceState, style: FlatStyle, open: (Bot) -> Unit, openRoom: (Room) -> Unit, modifier: Modifier = Modifier) {
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val press = remember { MutableInteractionSource() }
    val point = pressPoint(press)
    var menuPoint by remember { mutableStateOf<androidx.compose.ui.geometry.Offset?>(null) }
    val home = LocalHome.current
    val picked = entry.key in home.selected
    val pick = animateFloatAsState(if (picked) 1f else 0f, motion.effects(), label = "picked")
    val ground = MaterialTheme.colorScheme.background
    val pickColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f)
    SwipeBotRow((entry as? ChatEntry.OfBot)?.bot) {
    Box(modifier.chatBounds(entry.boundsKey)
        .rowAnchor(entry.boundsKey, 0.dp, MaterialTheme.colorScheme.background)
        .background(ground).pressScale(press, 0.98f).drawBehind { if (pick.value > 0f) drawRect(pickColor.copy(alpha = pickColor.alpha * pick.value)) }) {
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
                .padding(horizontal = 20.dp, vertical = 12.dp)
                .testTag(when (entry) { is ChatEntry.OfBot -> "row.${entry.bot.name}"; is ChatEntry.OfRoom -> "room.${entry.room.name}" }),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (entry) {
                is ChatEntry.OfBot -> BotLine(entry.bot, state, style)
                is ChatEntry.OfRoom -> RoomLine(entry.room, state, style)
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
private fun Face(bot: Bot, state: WorkspaceState, style: FlatStyle) {
    TeamFace(bot, Modifier.size(RowBotFace)) {
        if (style == FlatStyle.Pixel) BotAvatar(bot.name, bot.body, bot.tint, RowBotFace, mood = bot.mood(state), identity = bot.id)
        else Box(Modifier.size(RowBotFace), contentAlignment = Alignment.Center) {
            PixelSprite(bot.body, BotColors.of(bot.tint),
                Modifier.size(RowBotFace), bot.mood(state), identity = bot.id)
        }
    }
}

@Composable
private fun RowScope.BotLine(bot: Bot, state: WorkspaceState, style: FlatStyle) {
    val scheme = MaterialTheme.colorScheme
    val mood = bot.mood(state)
    val unread = bot.unreadChats()
    Face(bot, state, style)
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1f)) {
        Title(bot.name, whenText(bot.updatedAt))
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val last = bot.messages?.lastOrNull { !it.hidden && it.kind != "activity" }?.let(::preview) ?: bot.description.ifBlank { "Say hello" }
            when (mood) {
                Mood.Waiting -> Text(
                    buildAnnotatedString {
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold, color = scheme.onSurface)) { append("Needs you") }
                        append(" · ")
                        append(last)
                    },
                    style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                )
                Mood.Working -> {
                    TypingDots(scheme.onSurfaceVariant, dot = 5)
                    Spacer(Modifier.width(8.dp))
                    Text(
                        bot.task?.title?.takeIf { it.isNotBlank() } ?: "working…", style = MaterialTheme.typography.bodyLarge,
                        color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                }
                else -> Text(last, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Unread(unread, style)
        }
    }
}

@Composable
private fun RowScope.RoomLine(room: Room, state: WorkspaceState, style: FlatStyle) {
    val scheme = MaterialTheme.colorScheme
    val members = room.memberIds.mapNotNull { id -> state.bots.firstOrNull { it.id == id } }
    RoomAvatar(members, RowBotFace, working = room.working, room = room)
    Spacer(Modifier.width(16.dp))
    Column(Modifier.weight(1f)) {
        val at = room.messages?.lastOrNull { !it.hidden }?.at ?: room.createdAt
        Title(room.name.ifBlank { members.joinToString { it.name } }, whenText(at))
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            val last = room.messages?.lastOrNull { !it.hidden && it.kind != "activity" }
            val speaker = last?.from?.let { id -> state.bots.firstOrNull { it.id == id }?.name }
            val working = room.working || room.threadId in state.working
            if (working) {
                TypingDots(scheme.onSurfaceVariant, dot = 5)
                Spacer(Modifier.width(8.dp))
            }
            val text = when {
                working -> "working…"
                last == null -> members.joinToString { it.name }
                speaker != null && !last.isUser -> "$speaker: ${preview(last)}"
                else -> preview(last)
            }
            Text(text, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Unread(if (room.unread) 1 else 0, style)
        }
    }
}

@Composable
private fun Title(name: String, time: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Spacer(Modifier.width(8.dp))
        Text(time, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun Unread(count: Int, style: FlatStyle) {
    if (count <= 0) return
    val color = accent(style)
    val on = if (style == FlatStyle.Ink) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.onTertiary
    if (count == 1) Box(Modifier.padding(start = 10.dp).size(12.dp).background(color, CircleShape))
    else Box(
        Modifier.padding(start = 10.dp).height(26.dp).widthIn(min = 26.dp).background(color, CircleShape).padding(horizontal = 7.dp),
        contentAlignment = Alignment.Center,
    ) { Text(if (count > 99) "99+" else "$count", style = MaterialTheme.typography.labelLarge, color = on) }
}

@Composable
private fun FlatFolder(name: String, entries: List<ChatEntry>, expanded: Boolean, style: FlatStyle, modifier: Modifier = Modifier, onToggle: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val haptic = rememberHaptic()
    val turn by animateFloatAsState(if (expanded) 90f else 0f, motion.spatialFast(), label = "folder")
    val unread = entries.count { (it is ChatEntry.OfBot && it.bot.unread) || (it is ChatEntry.OfRoom && it.room.unread) }
    var menu by remember { mutableStateOf(false) }
    FolderMenu(name, menu) { menu = false }
    Row(
        modifier.fillMaxWidth().combinedClickable(
            role = Role.Button,
            onClickLabel = if (expanded) "Collapse $name" else "Expand $name",
            onLongClickLabel = "Folder actions",
            onLongClick = { haptic(Haptic.LONG); menu = true },
            onClick = { haptic(Haptic.TAP); onToggle() },
        )
            .padding(start = 22.dp, end = 16.dp, top = 16.dp, bottom = 16.dp).testTag("folder.$name"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Folder, null, tint = scheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(
            if (unread > 0) "$unread unread" else if (entries.size == 1) "1 chat" else "${entries.size} chats",
            style = MaterialTheme.typography.labelLarge, color = if (unread > 0) scheme.onSurface else scheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(8.dp))
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.graphicsLayer { rotationZ = turn }, tint = scheme.onSurfaceVariant)
    }
}
