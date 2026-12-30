package bot.openbot.nativeapp.ui.home

import androidx.compose.material.icons.rounded.Delete
import bot.openbot.nativeapp.ui.theme.LocalBackdrop
import bot.openbot.nativeapp.ui.theme.recede
import bot.openbot.nativeapp.ui.rooms.NewRoomSheet
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.runtime.CompositionLocalProvider
import androidx.activity.compose.BackHandler
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.MarkChatRead
import androidx.compose.material.icons.rounded.PushPin
import bot.openbot.nativeapp.ui.common.MenuDivider
import bot.openbot.nativeapp.ui.common.MenuHeader
import bot.openbot.nativeapp.ui.common.MenuAction
import bot.openbot.nativeapp.ui.common.GlassDropdown
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.rememberCoroutineScope
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.protocol.moveBotsToSection
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.DialogField
import bot.openbot.nativeapp.ui.common.GlassDialog
import kotlinx.coroutines.launch
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.carousel.HorizontalMultiBrowseCarousel
import androidx.compose.material3.carousel.rememberCarouselState
import bot.openbot.nativeapp.ui.common.LocalRowAnchors
import bot.openbot.nativeapp.ui.common.LocalFloatingReveal
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.LocalContext
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.MutableInteractionSource
import bot.openbot.nativeapp.ui.common.pressScale
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.bool
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.HomeLayout
import bot.openbot.nativeapp.protocol.FolderMoves
import bot.openbot.nativeapp.protocol.FolderOrder
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import bot.openbot.nativeapp.protocol.Room
import bot.openbot.nativeapp.ui.LocalModel
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.avatar.Mood
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import bot.openbot.nativeapp.ui.chat.preview
import bot.openbot.nativeapp.ui.common.ConnectionBanner
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.common.whenText
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.LocalHaze
import bot.openbot.nativeapp.ui.theme.glass
import bot.openbot.nativeapp.ui.theme.mix
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource

fun Bot.mood(state: WorkspaceState): Mood {
    val activity = task?.activity
    return when {
        state.link is Link.Asleep || activity == "parked.computer" -> Mood.Sleeping
        activity == "dead" || activity == "no-signal" -> Mood.Error
        waitingOnYou -> Mood.Waiting
        busy || threadId in state.working -> Mood.Working
        else -> Mood.Idle
    }
}

fun Bot.status(state: WorkspaceState): String = when {
    waitingOnYou -> "Needs you"
    busy || threadId in state.working -> task?.title?.takeIf { it.isNotBlank() }?.let { "Working · $it" } ?: "Working…"
    else -> messages?.lastOrNull { !it.hidden && it.kind != "activity" }?.let(::preview) ?: raw.str("preview")?.ifBlank { null } ?: description.ifBlank { "Say hello" }
}

@Composable
fun HomeScreen(
    model: AppModel,
    openBot: (String) -> Unit,
    openRoom: (String) -> Unit,
    openSearch: () -> Unit,
    openSettings: () -> Unit,
    createBot: () -> Unit,
    addPlace: () -> Unit,
    openProfile: (String) -> Unit = {},
    createChannel: (String) -> Unit = {},
    browse: (String) -> Unit = {},
) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val places by model.places.collectAsStateWithLifecycle()
    val shared by model.shared.collectAsStateWithLifecycle()
    val account by model.account.collectAsStateWithLifecycle()
    val ws = workspace ?: return Empty("No workspace", "Pair this phone with a computer or server.", Modifier.fillMaxSize()) {
        TextButton(onClick = addPlace) { Text("Pair a workspace") }
    }
    val state by ws.state.collectAsStateWithLifecycle()
    // Startup is fully drawn once the home shows its chats (Macrobenchmark's time to full display).
    androidx.activity.compose.ReportDrawnWhen { state.loaded }
    val preset = LocalOpenBot.current.home
    val haze = remember { HazeState() }
    val backdrop = LocalBackdrop.current
    val placeId = ws.saved.place.id
    val savedLayout by remember(placeId) { model.homeLayout(placeId) }.collectAsStateWithLifecycle(HomeLayout())
    val layout = if (ws.isOpenBot) savedLayout.copy(pinnedRooms = state.rooms.filter {
        it.raw["pinned"] == JsonPrimitive(true)
    }.map { it.id }.toSet()) else savedLayout
    val lists = remember(state.bots, state.rooms, layout) { homeLists(state, layout) }
    val anchors = LocalRowAnchors.current
    if (anchors != null && state.loaded) {
        val keys = remember(lists) { (lists.pinned + lists.chats).map { it.boundsKey } }
        SideEffect { anchors.updateKeys(keys) }
    }
    val home = remember(ws) { HomeControl(ws.isOpenBot) }
    SideEffect {
        home.pinnedRooms = layout.pinnedRooms
        home.pinnedCount = lists.pinned.size
        home.chatCount = lists.chats.size
        home.pinRoom = { roomId, on ->
            if (ws.isOpenBot) ws.pinChat("channel", roomId, on) else model.saveHomeLayout(placeId, layout.pin(roomId, on))
        }
        home.openProfile = openProfile
        home.archiveBot = { bot, archived -> ws.setAgentHidden(bot.id, archived) }
    }
    val saveOrder = { order: List<String> ->
        model.saveHomeLayout(placeId, layout.moved(lists.keys, order))
        ws.reorder(order.mapNotNull { HomeLayout.botId(it) })
    }
    BackHandler(enabled = home.selecting || home.reordering != null) { home.clear(); home.reordering = null }
    val savedFolders by remember(placeId) { model.folderOrder(placeId) }.collectAsStateWithLifecycle(emptyList())
    val folders = remember(state.sections, lists.chats, savedFolders) { orderedFolders(state, lists.chats, savedFolders) }
    val allFolders = remember(state.sections, lists.chats, savedFolders) { orderedFolders(state, lists.chats, savedFolders, withEmpty = true) }
    val saveFolders = { names: List<String> -> model.saveFolderOrder(ws, FolderOrder.ordered(allFolders, names)) }
    val group = home.reordering?.takeIf {
        when (it) {
            Reorder.Pinned -> lists.pinned.size > 1
            Reorder.Chats -> lists.chats.size > 1 || (allFolders.isNotEmpty() && lists.chats.isNotEmpty())
            Reorder.Folders -> folders.size > 1
        }
    }
    val moving = if (group == Reorder.Pinned) lists.pinned else lists.chats
    val organizeKeys = remember(lists.chats, allFolders) { organizeKeys(lists.chats, allFolders) }
    val reorder = remember(group, moving.map { it.key }.toSet(), allFolders) {
        when (group) {
            Reorder.Chats -> ReorderState.organizing(organizeKeys)
            Reorder.Folders -> ReorderState(folders)
            else -> ReorderState(moving.map { it.key })
        }
    }
    val stop = { home.reordering = null }
    val organized = { before: List<String>, after: List<String> ->
        FolderMoves.changed(before, after)
            .filterKeys { !it.startsWith(HomeLayout.ROOM) }
            .entries.groupBy({ it.value }, { it.key })
            .forEach { (folder, botIds) -> ws.moveToFolder(botIds.mapNotNull { HomeLayout.botId(it) }, folder) }
        saveOrder(after.filterNot(FolderMoves::isHeader))
    }
    val context = LocalContext.current
    val open: (Bot) -> Unit = { bot -> openBot(bot.id) }
    val placeList = places?.places?.map { it.place.id to it.shown }.orEmpty()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    val collapsed by remember(placeId) { model.settings.collapsedFolders(placeId) }.collectAsStateWithLifecycle(emptySet())
    SideEffect {
        home.folderCount = folders.size
        home.allCollapsed = folders.isNotEmpty() && folders.all { it in collapsed }
        home.collapseAll = { shut -> scope.launch { folders.filter { (it in collapsed) != shut }.forEach { model.settings.toggleFolderCollapsed(placeId, it) } } }
    }
    val online = state.link is Link.Online
    LaunchedEffect(ws, online) { if (online) { ws.present(); model.pullFolderOrder(ws) } }
    var refreshing by remember { mutableStateOf(false) }
    var showingArchived by rememberSaveable(placeId) { mutableStateOf(false) }
    val archived = remember(ws, state.bots) { if (ws.isOpenBot) state.bots.filter { it.hidden } else emptyList() }
    home.deletingBot?.let { bot ->
        GlassDialog(
            title = "Delete ${bot.name}?",
            message = if (online) "This permanently removes the bot and its conversations from the server."
                else "Reconnect to the server to delete this bot.",
            onDismiss = { home.deletingBot = null },
            confirm = DialogAction("Delete", "home.delete.confirm", destructive = true, enabled = online) {
                home.deletingBot = null
                scope.launch {
                    try { ws.deleteBot(bot.id) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: Exception) {
                        snackbar.showSnackbar(io.github.ichiro786.openbotnative.data.openbot.integrationError(e))
                    }
                }
            },
            dismiss = DialogAction("Cancel") { home.deletingBot = null },
            tag = "home.delete",
        )
    }
    val pull = rememberPullToRefreshState()
    val tonal = preset == Preset.Tonal
    val ground = if (tonal && !LocalOpenBot.current.dark) MaterialTheme.colorScheme.surfaceContainer else MaterialTheme.colorScheme.background

    val pages = rememberHomePages(placeId)
    val header: @Composable (Int) -> Unit = { index ->
        val title: (@Composable () -> Unit)? = if (ws.isOpenBot && group == null && !home.selecting && shared == null)
            ({ PageTitle(pages, index) }) else null
        if (tonal) TonalHeader(ws.saved.shown, state.link, placeList, ws.saved.place.id, account.photo, model::switchTo, addPlace, openSettings, createBot, title)
        else FlatHeader(
            if (preset == Preset.Ink) FlatStyle.Ink else FlatStyle.Pixel,
            ws.saved.shown, state.link, placeList, ws.saved.place.id, account.photo, model::switchTo, addPlace, openSettings, createBot, title,
        )
    }
    val team by ws.integrations.collectAsStateWithLifecycle()
    val cache by ws.cachedIntegrations.collectAsStateWithLifecycle()
    val sections = remember(ws, (team ?: cache)?.apiUrl) { mutableStateMapOf<String, List<BrowseItem>>() }
    CompositionLocalProvider(LocalHome provides home, LocalHaze provides haze, bot.openbot.nativeapp.ui.common.LocalTeam provides team) {
    HomeLayers(pages) {
    Box(Modifier.fillMaxSize().background(ground).testTag("home")) {
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = {
                refreshing = true
                scope.launch {
                    val ok = ws.refresh()
                    if (ok) model.pullFolderOrder(ws)
                    refreshing = false
                }
            },
            state = pull,
            modifier = Modifier.fillMaxSize().testTag("home.refresh").pageMotion(pages, 0)
                .then(if (pages.page != 0) Modifier.clearAndSetSemantics {} else Modifier),
            indicator = {
                PullToRefreshDefaults.Indicator(
                    state = pull, isRefreshing = refreshing,
                    modifier = Modifier.align(Alignment.TopCenter).padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                    color = MaterialTheme.colorScheme.primary,
                )
            },
        ) {
        val scroll = androidx.compose.foundation.lazy.rememberLazyListState()
        bot.openbot.nativeapp.ui.theme.TrackScrolling(scroll)
        LazyColumn(
            Modifier.fillMaxSize().hazeSource(haze).recede(backdrop),
            state = scroll,
            contentPadding = PaddingValues(
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding(),
                bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 112.dp,
            ),
        ) {
            item(key = "header") {
                header(0)
            }
            if (!ws.isOpenBot || !state.loaded) item { ConnectionBanner(state.link, ws.saved.shown, ws::retry, ws::wake) }
            if (!(ws.isOpenBot && state.loaded) && (state.link is Link.Asleep || state.link is Link.Offline || state.link is Link.Limited || state.link is Link.Gone || state.link is Link.SignedOut)) item(key = "recovery") {
                val spec = recoverySpecFor(state.link, ws.saved.shown, ws::wake, ws::retry, addPlace)
                if (spec != null) Column(
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp)
                        .testTag("home.recovery"),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(spec.headline, style = MaterialTheme.typography.titleMedium)
                    Text(spec.detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    (state.link as? Link.SignedOut)?.waiting?.takeIf { it.isNotEmpty() }?.let { UnsentMessages(it) }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = spec.action) { Text(spec.actionLabel) }
                        if (placeList.size > 1) OutlinedButton(onClick = openSettings) { Text("Workspaces") }
                    }
                }
            }
            if (shared != null) item {
                Row(
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()
                        .background(MaterialTheme.colorScheme.tertiaryContainer, RoundedCornerShape(20.dp)).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Share, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                    Spacer(Modifier.width(10.dp))
                    Text("Pick a bot to send what you shared", Modifier.weight(1f), color = MaterialTheme.colorScheme.onTertiaryContainer)
                    TextButton(onClick = { model.takeShared() }) { Text("Cancel") }
                }
            }
            if (ws.isOpenBot && state.link is Link.Online && group == null && !home.selecting && shared == null) {
                val needs = state.bots.filter { !it.hidden && it.raw.bool("needsApproval") == true }
                if (needs.isNotEmpty()) item(key = "team.approvals") {
                    androidx.compose.foundation.lazy.LazyRow(contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (bot in needs) item(key = bot.id) {
                            androidx.compose.material3.FilledTonalButton({ open(bot) }) { Text("Review · ${bot.name}") }
                        }
                    }
                }
            }
            val warning = state.syncWarning
            if (warning != null) item(key = "sync.warning") {
                Empty("Incomplete sync", warning, Modifier.fillMaxWidth()) {
                    TextButton(onClick = ws::retry) { Text("Retry sync") }
                }
            }
            if (!state.loaded) {
                if (ws.isOpenBot && (state.link is Link.Connecting || state.link is Link.Syncing)) item {
                    Text(state.connectionDetail ?: "Loading saved chats…", Modifier.padding(20.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else if (state.link is Link.Connecting || state.link is Link.Syncing || state.link is Link.Waking || online) item { Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) { LoadingIndicator() } }
            } else {
                val toggle: (String) -> Unit = { name -> scope.launch { model.settings.toggleFolderCollapsed(placeId, name) } }
                val enter = { room: Room -> openRoom(room.id) }
                if (group == Reorder.Pinned) reorderRows("Drag to reorder pinned", moving, state, reorder, saveOrder, stop)
                val tiles = if (group == Reorder.Pinned) emptyList() else lists.pinned
                val chats = if (group == Reorder.Chats || group == Reorder.Folders) emptyList() else lists.chats
                when (preset) {
                    Preset.Tonal -> tonalHome(state, tiles, chats, folders, collapsed, toggle, open, enter)
                    Preset.Amoled -> flatHome(FlatStyle.Pixel, state, tiles, chats, folders, collapsed, toggle, open, enter)
                    Preset.Ink -> flatHome(FlatStyle.Ink, state, tiles, chats, folders, collapsed, toggle, open, enter)
                }
                if (ws.isOpenBot && state.bots.isEmpty() && state.rooms.isEmpty()) {
                    if (online && warning == null) item(key = "bots.empty") {
                        Empty("No bots yet", "Create your first bot on this server.", Modifier.fillMaxWidth()) {
                            TextButton(onClick = createBot) { Text("New bot") }
                        }
                    }
                } else if (state.rooms.isEmpty() && warning == null && !home.selecting && group == null) item(key = "rooms.empty") {
                    val enough = state.bots.count { !it.hidden } >= 2
                    Empty("No rooms yet", if (enough) "Bring bots together in a shared conversation." else "Create at least two bots to start a room.", Modifier.fillMaxWidth()) {
                        if (enough) TextButton(onClick = { home.newRoom = emptySet() }) { Text("New room") }
                        else TextButton(onClick = createBot) { Text("New bot") }
                    }
                }
                when (group) {
                    Reorder.Chats ->
                        if (allFolders.isEmpty()) reorderRows("Drag to reorder chats", moving, state, reorder, saveOrder, stop)
                        else organizeRows(lists.chats, state, reorder, organized, stop)
                    Reorder.Folders -> folderRows(folders.map { name -> name to lists.chats.count { it.section == name } }, reorder, saveFolders, stop)
                    else -> Unit
                }
                if (archived.isNotEmpty() && group == null && !home.selecting) {
                    item(key = "bots.archived") {
                        bot.openbot.nativeapp.ui.common.SettingRow(
                            "Archived", "${archived.size} bots", Icons.Rounded.Folder,
                            onClick = { showingArchived = !showingArchived },
                        )
                    }
                    if (showingArchived) items(archived, key = { "archived:${it.id}" }) { bot ->
                        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(bot.name, Modifier.weight(1f))
                            TextButton(onClick = { home.archiveBot(bot, false) }) { Text("Unarchive") }
                        }
                    }
                }
            }
        }
        }
        if (pages.position > 0f || pages.page != 0) {
            androidx.compose.runtime.key(ws) {
                BrowseHome(ws, state, pages, preset, sections, team, cache, header, browse, openBot)
            }
        }
        if (home.selecting) SelectionBar(ws, state, home, Modifier.align(Alignment.BottomCenter))
        else if (pages.page == 0) HomeSearchBar(preset, Modifier.align(Alignment.BottomCenter), openSearch)
    }
    }
    home.moving?.let { bots ->
        MoveToFolderDialog(ws, state, bots, allFolders) { home.moving = null }
    }
    home.renamingFolder?.let { name ->
        RenameFolderDialog(ws, name, allFolders, saveFolders) { home.renamingFolder = null }
    }
    home.deletingFolder?.let { name ->
        DeleteFolderDialog(ws, name) { home.deletingFolder = null }
    }
    home.newRoom?.let { chosen ->
        if (ws.isOpenBot) LaunchedEffect(ws, chosen) {
            home.newRoom = null
            createChannel(chosen.joinToString(","))
        } else NewRoomSheet(ws, state.bots.filter { !it.hidden }, chosen, onDismiss = { home.newRoom = null }) { room ->
            home.newRoom = null
            openRoom(room.id)
        }
    }
    }
}

@Composable
fun PlaceMenu(expanded: Boolean, places: List<Pair<String, String>>, active: String, switchTo: (String) -> Unit, addPlace: () -> Unit, onDismiss: () -> Unit) {
    GlassDropdown(expanded, onDismiss, tag = "home.places") {
        listOf(MenuHeader("Workspaces")) +
            places.map { (id, name) -> MenuAction(name, null, "home.place.$id", selected = id == active) { switchTo(id) } } +
            listOf(MenuDivider, MenuAction("Pair another workspace", Icons.Rounded.Add, "home.place.add") { addPlace() })
    }
}

@Composable
fun BotMenu(bot: Bot, expanded: Boolean, point: androidx.compose.ui.geometry.Offset? = null, onDismiss: () -> Unit) {
    val model = LocalModel.current
    val home = LocalHome.current
    val context = LocalContext.current
    GlassDropdown(expanded, onDismiss, tag = "home.bot.menu", point = point) {
        val ws = model.workspace.value ?: return@GlassDropdown emptyList()
        listOfNotNull(
            MenuAction(if (bot.pinned) "Unpin" else "Pin to the top", Icons.Rounded.PushPin, "home.bot.pin") {
                ws.patchBot(bot.id, buildJsonObject { put("pinned", JsonPrimitive(!bot.pinned)) })
            },
            MenuAction(if (bot.unread) "Mark as read" else "Mark as unread", if (bot.unread) Icons.Rounded.MarkChatRead else Icons.Rounded.MarkChatUnread, "home.bot.unread") {
                if (bot.unread) ws.markRead(bot.id, null, bot.threadId)
                else ws.patchBot(bot.id, buildJsonObject { put("unread", JsonPrimitive(true)) })
            },
            reorderAction(home, bot.pinned, "home.bot.reorder"),
            if (!bot.pinned) MenuAction("Select", Icons.Rounded.CheckCircle, "home.bot.select") { home.toggle(HomeLayout.botKey(bot.id)) } else null,
            MenuAction("Move to folder", Icons.Rounded.Folder, "home.bot.folder") { home.moving = listOf(bot) },
            if (ws.isOpenBot) MenuAction("Archive", Icons.Rounded.VisibilityOff, "home.bot.hide") { home.archiveBot(bot, true) } else null,
            if (ws.isOpenBot) MenuAction("Delete", Icons.Rounded.Delete, "home.bot.delete", destructive = true) { home.deletingBot = bot } else null,
            MenuAction("Open profile", Icons.Rounded.Person, "home.bot.profile") { home.openProfile(bot.id) },
            MenuAction("Copy desktop link", Icons.AutoMirrored.Rounded.OpenInNew, "home.bot.desktop") {
                val cm = context.getSystemService(ClipboardManager::class.java)
                cm?.setPrimaryClip(ClipData.newPlainText("OpenBot Native link", "openbot-native://bot/${bot.id}?thread=${bot.threadId}"))
            },
            MenuDivider,
            MenuAction("New room with ${bot.name}", Icons.Rounded.GroupAdd, "home.bot.room") { home.newRoom = setOf(bot.id) },
        )
    }
}

private fun reorderAction(home: HomeControl, pinned: Boolean, tag: String): MenuAction? = when {
    pinned && home.pinnedCount > 1 -> MenuAction("Reorder pinned", Icons.Rounded.SwapVert, tag) { home.reordering = Reorder.Pinned }
    !pinned && home.chatCount > 1 -> MenuAction("Reorder chats", Icons.Rounded.SwapVert, tag) { home.reordering = Reorder.Chats }
    else -> null
}

fun Room.members(state: WorkspaceState): List<Bot> = memberIds.mapNotNull { id -> state.bots.firstOrNull { it.id == id } }

fun Room.title(members: List<Bot>): String = name.ifBlank { members.joinToString { it.name }.ifBlank { "Room" } }

/** A room's hold menu. Its pin is this phone's own: the workspace keeps no pins for rooms. */
@Composable
fun RoomMenu(room: Room, expanded: Boolean, point: androidx.compose.ui.geometry.Offset? = null, onDismiss: () -> Unit) {
    val model = LocalModel.current
    val home = LocalHome.current
    val pinned = room.id in home.pinnedRooms
    GlassDropdown(expanded, onDismiss, tag = "home.room.menu", point = point) {
        val ws = model.workspace.value ?: return@GlassDropdown emptyList()
        listOfNotNull(
            MenuAction(if (pinned) "Unpin" else "Pin to the top", Icons.Rounded.PushPin, "home.room.pin") { home.pinRoom(room.id, !pinned) },
            if (room.unread) MenuAction("Mark as read", Icons.Rounded.MarkChatRead, "home.room.read") { ws.markRead(null, room.id, room.threadId) } else null,
            reorderAction(home, pinned, "home.room.reorder"),
            if (!pinned) MenuAction("Select", Icons.Rounded.CheckCircle, "home.room.select") { home.toggle("${HomeLayout.ROOM}${room.id}") } else null,
        )
    }
}

/**
 * The floating search bar, frosted over the list as it scrolls under: AMOLED Pixel's dark glass pill, Tonal Expressive's
 * taller tinted pill with its icon in a tonal well, Quiet Ink's slimmer outlined one.
 */
@Composable
internal fun HomeSearchBar(style: Preset, modifier: Modifier, onClick: (() -> Unit)? = null,
    field: (@Composable RowScope.() -> Unit)? = null) {
    val scheme = MaterialTheme.colorScheme
    val press = remember { MutableInteractionSource() }
    val height = when (style) { Preset.Tonal -> 64.dp; Preset.Ink -> 52.dp; Preset.Amoled -> 60.dp }
    val shape = RoundedCornerShape(height / 2)
    val reveal = LocalFloatingReveal.current
    val ground = scheme.background
    // The list fades out under the bar, so no row shows its other half below it.
    Box(modifier.fillMaxWidth().graphicsLayer { alpha = reveal() }
        .drawBehind { drawRect(Brush.verticalGradient(0f to ground.copy(alpha = 0f), 0.45f to ground.copy(alpha = 0.82f), 0.7f to ground, 1f to ground)) }
        .windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 16.dp, top = 28.dp, bottom = 18.dp)) {
        Row(
            Modifier.fillMaxWidth().height(height).pressScale(press, 0.98f).glass(shape, elevated = style != Preset.Ink, style = style)
                .then(if (onClick == null) Modifier else Modifier.clickable(press, LocalIndication.current, role = Role.Button, onClick = onClick))
                .padding(start = if (style == Preset.Tonal) 10.dp else 20.dp, end = if (field == null) 20.dp else 8.dp)
                .testTag("home.search"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (style == Preset.Tonal) Box(Modifier.size(44.dp).background(scheme.secondaryContainer.copy(alpha = 0.72f), CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Search, null, tint = scheme.onSecondaryContainer)
            } else Icon(Icons.Rounded.Search, null, Modifier.size(if (style == Preset.Ink) 20.dp else 24.dp), tint = scheme.onSurfaceVariant)
            Spacer(Modifier.width(12.dp))
            if (field != null) field() else Text(
                if (style == Preset.Ink) "Search" else "Search chats and messages",
                style = if (style == Preset.Ink) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge,
                color = scheme.onSurfaceVariant, maxLines = 1,
            )
        }
    }
}

/** What the person wrote before the session ended, so nothing has to be typed twice. */
@Composable
private fun UnsentMessages(texts: List<String>) {
    val context = androidx.compose.ui.platform.LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("home.unsent")) {
        for (text in texts.take(5)) Row(verticalAlignment = Alignment.CenterVertically) {
            Text(text.ifBlank { "Attachment only" }, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium)
            if (text.isNotBlank()) TextButton(onClick = {
                context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("OpenBot", text))
            }) { Text("Copy") }
        }
        if (texts.size > 5) Text("and ${texts.size - 5} more", style = MaterialTheme.typography.bodySmall)
    }
}

private data class RecoverySpec(val headline: String, val detail: String, val actionLabel: String, val action: () -> Unit)

private fun recoverySpecFor(link: Link, shown: String, wake: () -> Unit, retry: () -> Unit, addPlace: () -> Unit): RecoverySpec? = when (link) {
    Link.Asleep -> RecoverySpec("Workspace is paused", "$shown is asleep to save resources. Wake it now to resume chatting.", "Wake now", wake)
    is Link.Offline -> RecoverySpec("Workspace unreachable", link.reason, "Retry connection", retry)
    is Link.Limited -> RecoverySpec("Wake rate-limited", "This Cloud was woken too frequently recently. Try again shortly.", "Retry", retry)
    is Link.SignedOut -> RecoverySpec("Signed out of $shown", if (link.waiting.isEmpty()) "Your session ended. Sign in again to open your chats."
        else "Your session ended. Messages the server never got are kept here and go out when you sign in again.", "Sign in again", addPlace)
    Link.Gone -> RecoverySpec("Workspace unavailable", "$shown was deleted or removed.", "Switch workspace", addPlace)
    else -> null
}
