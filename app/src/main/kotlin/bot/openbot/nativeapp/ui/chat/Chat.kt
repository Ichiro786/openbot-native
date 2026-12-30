package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.data.Option
import bot.openbot.nativeapp.ui.theme.LocalCustom
import bot.openbot.nativeapp.shareId
import bot.openbot.nativeapp.data.Phase3Prefs
import bot.openbot.nativeapp.protocol.ScrollAnchor
import androidx.lifecycle.compose.currentStateAsState
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.data.forChat
import bot.openbot.nativeapp.data.AsyncTrace
import bot.openbot.nativeapp.ui.theme.tint
import bot.openbot.nativeapp.ui.theme.LocalBackdrop
import bot.openbot.nativeapp.ui.theme.recede
import bot.openbot.nativeapp.ui.common.chatBounds
import bot.openbot.nativeapp.ui.common.chatBoundsKey
import androidx.core.content.FileProvider
import bot.openbot.nativeapp.ui.rooms.RoomSheet
import java.io.File
import bot.openbot.nativeapp.ui.common.DialogField
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import android.content.Intent
import android.net.Uri
import bot.openbot.nativeapp.ui.common.OverlayBack
import bot.openbot.nativeapp.ui.common.predictivePage
import bot.openbot.nativeapp.ui.common.behindDetail
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.rememberTransformableState
import androidx.compose.foundation.gestures.transformable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.MarkChatUnread
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import bot.openbot.nativeapp.ui.common.LocalTeam
import bot.openbot.nativeapp.ui.common.SaveDocument
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.unit.IntOffset
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.Alignment
import bot.openbot.nativeapp.ui.computer.ComputerSheet
import bot.openbot.nativeapp.ui.computer.opensBrowserDirectly
import androidx.compose.ui.geometry.Rect
import androidx.compose.material.icons.rounded.Image
import bot.openbot.nativeapp.protocol.pinnedMessageId
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.data.takesMessages
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.ArtifactDraft
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.Instance
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.protocol.ChatSearch
import bot.openbot.nativeapp.protocol.MessageRef
import bot.openbot.nativeapp.protocol.SlashCommands
import bot.openbot.nativeapp.protocol.Task
import bot.openbot.nativeapp.protocol.WorkspaceConfig
import bot.openbot.nativeapp.protocol.documentExportBytes
import bot.openbot.nativeapp.protocol.documentFileName
import bot.openbot.nativeapp.protocol.safeArtifactUrl
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.long
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.DataUsage
import androidx.compose.material.icons.rounded.HourglassEmpty
import androidx.compose.material.icons.rounded.QuestionAnswer
import bot.openbot.nativeapp.ui.common.MenuAction
import io.github.ichiro786.openbotnative.data.openbot.AgentTask
import io.github.ichiro786.openbotnative.data.openbot.ChannelThread
import io.github.ichiro786.openbotnative.data.openbot.branchFrom
import io.github.ichiro786.openbotnative.data.openbot.can
import io.github.ichiro786.openbotnative.data.openbot.targetId
import io.github.ichiro786.openbotnative.data.openbot.tasks
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.computer.requestedTakeover
import io.github.ichiro786.openbotnative.data.openbot.MessagePin
import io.github.ichiro786.openbotnative.data.openbot.messagePins
import io.github.ichiro786.openbotnative.data.openbot.integrationError
import bot.openbot.nativeapp.ui.common.ConnectionBanner
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.common.whenText
import bot.openbot.nativeapp.ui.home.mood
import bot.openbot.nativeapp.ui.home.status
import bot.openbot.nativeapp.ui.theme.LocalHaze
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.Motion
import bot.openbot.nativeapp.ui.theme.TrackScrolling
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.ui.theme.glass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.CompositionLocalProvider
import bot.openbot.nativeapp.ui.rooms.BulletinBar
import bot.openbot.nativeapp.ui.rooms.PinsDrawer
import bot.openbot.nativeapp.ui.rooms.pinAuthor
import bot.openbot.nativeapp.protocol.bulletin
import bot.openbot.nativeapp.protocol.speakers
import bot.openbot.nativeapp.protocol.waits
import bot.openbot.nativeapp.protocol.held
import bot.openbot.nativeapp.protocol.responder
import bot.openbot.nativeapp.protocol.direct
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface PendingSave {
    data class Attachment(val message: Message, val file: FileRef) : PendingSave
    data class Document(val botId: String, val docId: String, val title: String, val kind: String, val content: String? = null) : PendingSave
}

@Composable
fun ChatScreen(
    model: AppModel,
    botId: String?,
    roomId: String?,
    thread: String?,
    focusMessage: String?,
    onBack: () -> Unit,
    openProfile: () -> Unit,
    openBrowser: (thread: String?, url: String?, take: Boolean) -> Unit = { _, _, _ -> },
    openPlugin: (String) -> Unit = {},
    openMcp: () -> Unit = {},
    openDesktop: () -> Unit = {},
    openCall: (String?) -> Unit = {},
    openProviders: () -> Unit = {},
    openBotChat: (String) -> Unit = {},
    openComputer: (botId: String, thread: String?, browser: Boolean) -> Unit = { _, _, _ -> },
    openArtifact: (url: String, title: String) -> Unit = { _, _ -> },
    openThread: (botId: String?, roomId: String?, threadId: String) -> Unit = { _, _, _ -> },
) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return Loading(Modifier.fillMaxSize())
    // Only this chat's slice: other bots' changes (frequent while the workspace connects) don't recompose it.
    val slice = remember(ws, botId, roomId) { ws.state.map { it.forChat(botId, roomId) }.distinctUntilChanged() }
    val state by slice.collectAsStateWithLifecycle(remember(ws, botId, roomId) { ws.state.value.forChat(botId, roomId) })
    val bot = botId?.let { id -> state.bots.firstOrNull { it.id == id } }
    val room = roomId?.let { id -> state.rooms.firstOrNull { it.id == id } }
    if (bot == null && room == null) {
        if (!state.loaded) return Loading(Modifier.fillMaxSize())
        return Box(Modifier.fillMaxSize().statusBarsPadding()) {
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, Modifier.padding(12.dp))
            Empty(if (botId != null) "This bot is gone" else "This room is gone", "It was removed on the computer.", Modifier.align(Alignment.Center))
        }
    }
    val threadId = bot?.threadId ?: room!!.threadId
    val messages = bot?.messages ?: room?.messages
    // `theme.chat.open`: from this screen's first composition to the first frame that draws its transcript.
    val opening = remember { AsyncTrace("theme.chat.open").apply { begin() } }
    if (messages != null) LaunchedEffect(opening) { androidx.compose.runtime.withFrameNanos { }; opening.end() }
    androidx.compose.runtime.DisposableEffect(opening) { onDispose { opening.end() } }
    val online = state.link is Link.Online
    val composer = remember(ws, botId, roomId, threadId) { model.composer(ws.saved.place.id, botId, roomId, threadId) }

    LaunchedEffect(bot?.id, ws.saved.place.id) {
        bot?.id?.let { model.settings.recordRecentBot(ws.saved.place.id, it) }
        val target = bot?.id?.let { "bot:$it" } ?: room?.id?.let { "room:$it" }
        if (target != null) model.settings.saveLastChat(ws.saved.place.id, target)
    }

    var asked by remember { mutableStateOf(false) }
    LaunchedEffect(thread, bot?.id, online) {
        if (!asked && online && bot != null && thread != null && bot.threadId != thread && bot.tasks.any { it.threadId == thread }) {
            asked = true
            ws.loadThread(bot.id, thread)
        }
    }
    LaunchedEffect(threadId, messages == null, online) {
        if (messages == null && online) {
            if (bot != null) ws.loadThread(bot.id, threadId) else if (room != null) ws.loadRoom(room.id, threadId)
        }
    }
    val unread = bot?.unread ?: room?.unread ?: false
    androidx.compose.runtime.DisposableEffect(ws, threadId) {
        val leave = ws.viewChat(threadId)
        onDispose { leave() }
    }
    LaunchedEffect(ws, threadId, online) { ws.present(threadId) }
    val through = if (ws.isOpenBot) messages?.lastOrNull {
        it.card == null && it.kind != "activity" && !it.id.startsWith(Workspace.LOCAL)
    } else null
    LaunchedEffect(ws, threadId, unread, online, through?.id) {
        if (unread && online && (!ws.isOpenBot || through != null))
            ws.markRead(bot?.id, room?.id, threadId, through?.id, through?.raw?.long("sequence"))
    }

    Conversation(model, ws, state, bot, room?.name, room?.memberIds.orEmpty(), threadId, messages, composer, focusMessage, onBack, openProfile, openBrowser, openPlugin, openMcp, openDesktop, openCall, openProviders, openBotChat, openComputer, openArtifact, openThread)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Conversation(
    model: AppModel,
    ws: Workspace,
    state: WorkspaceState,
    bot: Bot?,
    roomName: String?,
    members: List<String>,
    threadId: String,
    messages: List<Message>?,
    composer: ComposerState,
    focusMessage: String?,
    onBack: () -> Unit,
    openProfile: () -> Unit,
    openBrowser: (thread: String?, url: String?, take: Boolean) -> Unit,
    openPlugin: (String) -> Unit,
    openMcp: () -> Unit,
    openDesktop: () -> Unit,
    openCall: (String?) -> Unit,
    openProviders: () -> Unit,
    openBotChat: (String) -> Unit,
    openComputer: (botId: String, thread: String?, browser: Boolean) -> Unit,
    openArtifact: (url: String, title: String) -> Unit,
    openThread: (botId: String?, roomId: String?, threadId: String) -> Unit,
) {
    val voiceCall by model.voiceCall.collectAsStateWithLifecycle()
    val voiceReady = voiceCall != null
    val placesState by model.places.collectAsStateWithLifecycle()
    val haze = remember { HazeState() }
    val backdrop = LocalBackdrop.current
    val snackbar = LocalSnackbar.current
    val context = LocalContext.current
    @Suppress("DEPRECATION") // LocalClipboard is suspend-only; these copies happen in click handlers.
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val list = rememberLazyListState()
    TrackScrolling(list)
    val online = state.link is Link.Online
    val working = threadId in state.working || (!ws.isOpenBot && bot?.busy == true)
    val hasLiveText by remember(ws, threadId) { ws.streaming.map { threadId in it }.distinctUntilChanged() }.collectAsStateWithLifecycle(remember(ws, threadId) { threadId in ws.streaming.value })
    val clean = LocalOpenBot.current.hideTools
    val hideFooter = LocalOpenBot.current.hideMessageFooter
    // Clean mode drops the tool steps between messages; a running turn still shows its live bubble and thinking.
    val hiddenWork = hiddenWork()
    val entries = remember(messages, clean, hiddenWork) { (messages?.visible(hiddenWork)?.let(ChatWarmup::timeline) ?: emptyList()).let { all -> if (clean) all.filterNot { it is Entry.Steps } else all }.asReversed() }
    // Each turn's digest shows under the last reply of that turn.
    val digestAt = remember(messages) {
        val all = messages.orEmpty()
        val digests = all.mapNotNull { it.digest }.associateBy { it.turnId }
        if (digests.isEmpty()) emptyMap()
        else all.filter { !it.isUser && it.kind == "text" && it.turnId in digests }.associate { it.turnId!! to it.id }.entries.associate { (turn, id) -> id to digests.getValue(turn) }
    }
    val prefs by model.settings.phase3.collectAsStateWithLifecycle(Phase3Prefs())
    val speech by model.speech.collectAsStateWithLifecycle()
    val reader = rememberReader(speech, prefs.voiceSpeed) { words -> scope.launch { snackbar.showSnackbar(words) } }
    val roomId = if (bot == null) roomIdOf(state, threadId) else null
    val room = roomId?.let { id -> state.rooms.firstOrNull { it.id == id } }
    val hasMore = when {
        bot != null -> bot.hasMore && threadId !in state.noOlder
        room != null -> room.hasMore && threadId !in state.noOlder
        else -> false
    }
    val loadingOlder = threadId in state.olderLoading
    val showLive = hasLiveText || (bot != null && working)
    val speakers = remember(state.bots, members) {
        state.bots.filter { bot == null && it.id in members }.associate { it.id to Triple(it.name, it.body, it.tint) }
    }

    var composerHeight by remember { mutableIntStateOf(0) }
    val still = LocalOpenBot.current.reducedMotion
    // Follow new, live and typing items only while pinned to latest. Scrolling up to read or reply unpins (even one
    // message); insertions shifting indices do not. Sending, or the jump button, pins again.
    var pinnedToLatest by remember(threadId) { mutableStateOf(true) }
    // The list also reports the app's own scrolls as scrolling. Count them, so they are never taken for a finger.
    val ownScrolls = remember(threadId) { IntArray(1) }
    suspend fun scrollToLatest(animate: Boolean) {
        ownScrolls[0]++
        try { if (animate && !still) list.animateScrollToItem(0) else list.scrollToItem(0) }
        finally { ownScrolls[0]-- }
    }
    fun followLatest() {
        pinnedToLatest = true
        if (list.firstVisibleItemIndex > 0 || list.firstVisibleItemScrollOffset > 0) scope.launch { scrollToLatest(animate = true) }
    }
    val openedAt = remember(threadId) { System.currentTimeMillis() }
    val initial = remember(threadId, messages == null) { messages?.mapTo(HashSet()) { it.id } }
    val handoff = remember(threadId) { ReplyHandoff() }
    val played = remember(threadId) { HashSet<String>() }
    val arrived = remember(threadId, messages, initial) { arrivals(messages, initial, openedAt) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val incoming by model.shared.collectAsStateWithLifecycle()
    incoming?.takeIf { it.destination == null ||
        (bot != null && bot.threadId == threadId && it.destination == shareId(ws.saved.place.id, bot.id))
    }?.let { draft ->
        val lifecycleState by lifecycle.currentStateAsState()
        if (lifecycleState == Lifecycle.State.RESUMED && composer.restored && composer.editing == null) {
            fun accept() {
                if (!model.takeShared(draft)) return
                if (draft.text.isNotEmpty()) composer.insert(draft.text)
                draft.files.forEach { model.viewModelScope.attach(context.applicationContext, ws, composer, it, snackbar) }
            }
            if (draft.files.isEmpty()) LaunchedEffect(draft) { accept() }
            else GlassDialog(
                title = "Attach to ${bot?.name ?: roomName ?: "this room"}?",
                message = "Upload ${if (draft.files.size == 1) "1 file" else "${draft.files.size} files"} to ${ws.saved.shown}? You can review the draft before sending.",
                onDismiss = { model.takeShared(draft) },
                confirm = DialogAction("Attach", "share.attach") { accept() },
                dismiss = DialogAction("Cancel") { model.takeShared(draft) },
            )
        }
    }
    val completed = remember(showLive, entries) { if (showLive) null else latestReply(entries) }
    val spoken = remember(threadId) { mutableSetOf<String>() }
    LaunchedEffect(completed?.id) {
        val reply = completed ?: return@LaunchedEffect
        if (reply.id in arrived && spoken.add(reply.id) && prefs.voiceAutoRead &&
            lifecycle.currentState == Lifecycle.State.RESUMED && reader.speaking != reply.id) reader.toggle(reply)
    }
    var held by remember { mutableStateOf<Pair<Message, Rect>?>(null) }
    var selecting by remember { mutableStateOf<String?>(null) }
    var deleting by remember(ws, threadId) { mutableStateOf<Message?>(null) }
    var focus by remember(threadId) { mutableStateOf<Pair<String, Int>?>(null) }
    LaunchedEffect(threadId, focusMessage) {
        if (focusMessage != null) focus = focusMessage to ((focus?.second ?: 0) + 1)
    }
    val places = remember(threadId) { HashMap<String, LayoutCoordinates>() }
    val peer by ws.integrations.collectAsStateWithLifecycle()
    val revision by ws.integrationRevision.collectAsStateWithLifecycle()
    var pins by remember(peer, threadId) { mutableStateOf<List<MessagePin>?>(null) }
    var showPins by remember(peer, threadId) { mutableStateOf(false) }
    LaunchedEffect(peer, revision, threadId) {
        val session = peer ?: return@LaunchedEffect
        if (bot == null || "message-pins-v1" in session.absent) return@LaunchedEffect
        try { pins = session.messagePins(bot.id) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (e: Exception) { pins = null; snackbar.showSnackbar(integrationError(e)) }
    }
    val pinnedId = pins?.firstOrNull()?.id ?: bot?.pinnedMessageId ?: room?.pinnedMessageId
    fun unpin(id: String?) {
        if (ws.isOpenBot && bot != null && id != null) ws.pinMessage(bot.id, id, false)
        else if (!ws.isOpenBot) ws.pin(bot?.id, roomId, threadId, null)
    }
    val canReact = online && (!ws.isOpenBot || bot != null)
    // LazyColumn reads padding during measurement, so composer resizing needn't recompose the chat.
    var headerHeight by remember { mutableIntStateOf(0) }
    val topPad = ChatInsets.top(with(density) { headerHeight.toDp() }, WindowInsets.statusBars.asPaddingValues().calculateTopPadding())
    val transcriptPadding = remember(topPad, density) {
        object : PaddingValues by PaddingValues(top = topPad) {
            override fun calculateBottomPadding() = ChatInsets.bottom(with(density) { composerHeight.toDp() })
        }
    }
    val pinned = pinnedId?.let { id -> messages?.firstOrNull { it.id == id } }
    var pinsOpen by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<String?>(null) }
    var openDoc by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    var tasksOpen by remember { mutableStateOf(false) }
    var forward by remember(threadId) { mutableStateOf<String?>(null) }
    var threadOpen by remember(threadId) { mutableStateOf<AgentTask?>(null) }
    var channelThread by remember(threadId) { mutableStateOf<ChannelThread?>(null) }
    /** One of the sheets that only an OpenBot server fills. */
    var teamSheet by remember(threadId) { mutableStateOf<String?>(null) }
    val asked by model.openTask.collectAsStateWithLifecycle()
    LaunchedEffect(asked, peer, bot?.id) {
        val (thread, target) = asked ?: return@LaunchedEffect
        val session = peer?.takeIf { !it.offline } ?: return@LaunchedEffect
        if (thread != threadId || bot == null) return@LaunchedEffect
        model.openTask.value = null
        try {
            session.tasks(bot.id).find { it.id == target || targetId(ws.saved.place.id, it.thread) == target }?.let { threadOpen = it } ?: run { tasksOpen = true }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
        catch (_: Exception) { tasksOpen = true }
    }
    var modelOpen by remember { mutableStateOf(false) }
    var roomOpen by remember { mutableStateOf(false) }
    val memberBots = remember(state.bots, members) { members.mapNotNull { id -> state.bots.firstOrNull { it.id == id } } }
    var computerOpen by remember { mutableStateOf(false) }
    var findOpen by remember { mutableStateOf(false) }
    var findQuery by remember { mutableStateOf("") }
    var findIndex by remember { mutableIntStateOf(0) }
    val findMatches = remember(messages, findQuery) { ChatSearch.findMatches(messages.orEmpty(), findQuery) }
    val unreadDividerId = remember(messages, bot?.raw) { ChatSearch.unreadDividerId(messages.orEmpty(), bot?.raw?.str("lastReadMessageId")) }
    val wsConfig by produceState(WorkspaceConfig(), ws.client) { value = ws.config() }
    val cloudHome = wsConfig.cloudHome
    val liveArtifact by remember(ws, threadId) { ws.liveArtifacts.map { it[threadId] }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(remember(ws, threadId) { ws.liveArtifacts.value[threadId] })
    val instances by produceState<List<Instance>?>(null, ws.client, bot?.model?.instanceId) {
        value = if (bot != null) ws.instances() else null
    }
    val openComputer: (() -> Unit)? = bot?.takeIf { it.hasBrowser || it.computer != "off" }?.let { b ->
        { if (opensBrowserDirectly(b, cloudHome, wsConfig.vpsConfigured)) openBrowser(threadId, null, false) else computerOpen = true }
    }
    var highlighted by remember { mutableStateOf<String?>(null) }
    var pendingSave by remember { mutableStateOf<PendingSave?>(null) }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri: Uri? ->
        val target = pendingSave ?: return@rememberLauncherForActivityResult
        pendingSave = null
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val displayName = when (target) {
                is PendingSave.Attachment -> target.file.name
                is PendingSave.Document -> documentFileName(target.title, target.kind)
            }
            try {
                val client = ws.client ?: throw IllegalStateException("Not connected")
                val bytes = when (target) {
                    is PendingSave.Attachment -> client.fileBytes(threadId, target.message.id, target.file.path)
                    is PendingSave.Document -> {
                        val content = target.content ?: client.document(target.botId, target.docId)?.content
                            ?: throw IllegalStateException("Document unavailable")
                        documentExportBytes(target.kind, content)
                    }
                }
                withContext(Dispatchers.IO) { context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } }
                snackbar.showSnackbar("Saved $displayName")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                snackbar.showSnackbar("Couldn't save $displayName")
            }
        }
    }

    val canPage by rememberUpdatedState(hasMore && !loadingOlder)
    LaunchedEffect(list, threadId) {
        snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index to list.layoutInfo.totalItemsCount }
            .distinctUntilChanged()
            .collect { (last, total) -> if (last != null && total > 0 && last >= total - 4 && canPage) ws.loadOlder(threadId) }
    }
    LaunchedEffect(focus, entries.size, hasMore, loadingOlder) {
        val target = focus?.first ?: return@LaunchedEffect
        val at = entries.indexOfFirst { entry -> entry.first.id == target || entry is Entry.Steps && entry.steps.any { it.id == target } }
        if (at >= 0) {
            // Going to an older message is reading history: the next message must not pull the view back down.
            pinnedToLatest = at == 0
            list.scrollToItem(at + if (showLive) 1 else 0)
            highlighted = target
            focus = null
        } else if (hasMore && !loadingOlder && entries.isNotEmpty()) {
            ws.loadOlder(threadId)
        } else if (!hasMore && entries.isNotEmpty()) {
            focus = null
        }
    }
    LaunchedEffect(highlighted) {
        if (highlighted != null) {
            delay(2_500)
            highlighted = null
        }
    }
    LaunchedEffect(list, threadId) {
        snapshotFlow { Triple(list.isScrollInProgress, list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset) }
            .collect { (scrolling, index, offset) ->
                pinnedToLatest = ScrollAnchor.nextPinned(pinnedToLatest, scrolling && ownScrolls[0] == 0, index, offset)
            }
    }
    val newest = messages?.lastOrNull()?.id
    LaunchedEffect(newest, showLive) {
        if (ScrollAnchor.shouldFollow(pinnedToLatest)) scrollToLatest(animate = false)
    }
    val slide = messagesSlide(messages?.lastOrNull { !it.hidden }?.isUser == true, hasLiveText)
    val scrolledUnder by remember { derivedStateOf { list.canScrollForward } }
    val memberNameMap = remember(memberBots) { memberBots.associate { it.id to it.name } }
    val messageById = remember(messages) { messages?.associateBy { it.id }.orEmpty() }
    val quotedCache by ws.quotedMessages.collectAsStateWithLifecycle()
    val effectiveById = remember(messageById, quotedCache, threadId) {
        val prefix = "$threadId\u0000"
        buildMap {
            for ((k, v) in quotedCache) {
                if (k.startsWith(prefix)) put(k.removePrefix(prefix), v)
            }
            putAll(messageById)
        }
    }

    val openRef: (MessageRef) -> Unit = { ref ->
        when (ref.kind) {
            "thread" -> ref.threadId?.let { targetThread ->
                val snap = ws.state.value
                val targetBot = snap.bots.firstOrNull { b -> b.threadId == targetThread || b.tasks.any { it.threadId == targetThread } }
                val targetRoom = if (targetBot == null) snap.rooms.firstOrNull { it.threadId == targetThread } else null
                openThread(targetBot?.id, targetRoom?.id, targetThread)
            }
            "document" -> ref.id?.let { id ->
                val targetBot = ref.botId ?: bot?.id
                if (targetBot != null) openDoc = Triple(targetBot, id, ref.label)
            }
            "artifact" -> ref.id?.let { id ->
                val inChat = messages?.lastOrNull { it.artifact?.id == id }?.artifact
                val directUrl = safeArtifactUrl(inChat?.url)
                if (directUrl != null) {
                    openArtifact(directUrl, inChat?.title ?: ref.label)
                } else {
                    scope.launch {
                        val listed = runCatching { ws.client?.artifacts()?.artifacts?.firstOrNull { it.id == id } }.getOrNull()
                        val url = safeArtifactUrl(listed?.url)
                        if (url != null) openArtifact(url, listed?.title ?: ref.label)
                        else snackbar.showSnackbar("Artifact preview unavailable")
                    }
                }
            }
            "file" -> scope.launch { snackbar.showSnackbar(ref.path ?: ref.label) }
        }
    }

    val gallery = remember(messages) {
        messages.orEmpty().flatMap { it.attachments }.filter { it.kind == "openbot" && mediaKind(it.name, it.mime) in setOf(MediaKind.IMAGE, MediaKind.VIDEO) }.distinctBy { it.path }
    }
    CompositionLocalProvider(LocalHaze provides haze, LocalTeam provides peer, LocalGallery provides gallery) {
    Box(Modifier.fillMaxSize().chatBounds(chatBoundsKey(bot?.id, roomId), screen = true).background(MaterialTheme.colorScheme.background).imePadding().testTag("chat")) {
    Box(Modifier.fillMaxSize().behindDetail(viewing != null || selecting != null || openDoc != null)) {
        when {
            messages == null -> Loading(Modifier.fillMaxSize())
            else -> LazyColumn(
                Modifier.fillMaxSize().hazeSource(haze).recede(backdrop).testTag("transcript"),
                state = list,
                reverseLayout = true,
                contentPadding = transcriptPadding,
            ) {
                if (showLive) item(key = "live/$threadId", contentType = "live") {
                    val live by remember(ws, threadId) { ws.streaming.map { it[threadId] }.distinctUntilChanged() }.collectAsStateWithLifecycle(remember(ws, threadId) { ws.streaming.value[threadId] })
                    LiveBubble(live, bot?.body, bot?.tint, onShown = handoff::shown, modifier = Modifier.listMotion(this, still, slide))
                }
                if (working && liveArtifact != null) item(key = "artifact-live/$threadId", contentType = "artifactLive") {
                    ArtifactLiveRow(liveArtifact!!, messages, modifier = Modifier.listMotion(this, still, slide))
                }
                if (bot != null && working) item(key = "thinking/$threadId", contentType = "thinking") {
                    val thought by remember(ws, threadId) { ws.thinking.map { it[threadId] }.distinctUntilChanged() }.collectAsStateWithLifecycle(remember(ws, threadId) { ws.thinking.value[threadId] })
                    thought?.takeIf { it.isNotBlank() && !hiddenWork.thinking }?.let { ThinkingBlock(it, Modifier.listMotion(this, still, slide), LocalCustom.current[Option.Thinking] == "Show") }
                }
                val session = peer?.takeIf { bot != null && !it.offline }
                if (session != null && bot != null) item(key = "notices/$threadId", contentType = "notices") {
                    TurnNoticeCards(session, bot.id, working, pickModel = { modelOpen = true }) { text -> haptic(Haptic.CONFIRM); ws.send(bot.id, null, threadId, text) }
                }
                val latestReply = completed
                // The bot that asked for help on its computer here, and the message its pill sits under.
                val helpEntry = state.control.entries.firstOrNull { it.value.help?.threadId == threadId && (it.value.needsYou || it.value.held) }?.toPair()
                    ?: bot?.let { b -> state.control[b.id]?.takeIf { it.needsYou || it.held }?.let { b.id to it } }
                val helpAnchor = helpEntry?.second?.help?.messageId?.takeIf { id -> messages?.any { it.id == id } == true } ?: latestReply?.id
                // contentType lets the list reuse a bubble's layout for the next bubble of its kind while scrolling.
                items(entries, key = { it.key }, contentType = { e -> when { e is Entry.Steps -> 0; e.first.kind == "compaction" -> 4; e.first.card != null -> 1; e.first.isUser -> 2; else -> 3 } }) { entry ->
                    val message = entry.first
                    val isNew = remember(entry.key) { message.id in arrived && played.add(entry.key) }
                    val takesOver = remember(entry.key) {
                        if (isNew && !message.isUser && entry is Entry.One && !message.isRichCard && message.kind == "text")
                            handoff.take(message.text)
                        else 0
                    }
                    Column(
                        Modifier.listMotion(this, still, slide)
                            .arrive(isNew && takesOver == 0, rise = if (message.isUser) 18.dp else 10.dp, origin = if (message.isUser) TransformOrigin(1f, 1f) else TransformOrigin(0f, 1f)),
                    ) {
                    entry.opensAt?.let { SessionLabel(it) }
                    if (unreadDividerId != null && message.id == unreadDividerId) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                            Text("  NEW  ", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                        }
                    }
                    val replyId = message.replyToId
                    val targetMsg = replyId?.let { effectiveById[it] }
                    if (replyId != null && targetMsg == null && online) {
                        LaunchedEffect(threadId, replyId, online) { ws.requestQuotedMessage(threadId, replyId) }
                    }
                    val quoted = remember(message.id, replyId, targetMsg, bot?.name, memberNameMap) { quotedReply(message, messages, bot?.name, memberNameMap, effectiveById) }
                    when {
                        entry is Entry.Steps -> {
                            val activeArtifactStep = working && liveArtifact != null && entry === entries.firstOrNull() &&
                                ArtifactDraft.writeAction(entry.steps.lastOrNull()?.tool?.str("name")) != null
                            if (activeArtifactStep) {
                                val priorSteps = entry.steps.dropLast(1)
                                if (priorSteps.isNotEmpty()) StepsChip(priorSteps, running = false)
                            } else {
                                StepsChip(entry.steps, running = if (ws.isOpenBot) online && entry.steps.any {
                                    it.tool?.str("status") == "running"
                                } else working && entry === entries.firstOrNull())
                            }
                        }
                        message.kind == "compaction" -> CompactionLine(message)
                        message.card != null -> CardView(message, ws, bot?.id, threadId, openPlugin)
                        message.signIn != null -> SignInCardView(
                            message = message,
                            card = message.signIn!!,
                            workspace = ws,
                            botId = bot?.id ?: message.from,
                            threadId = threadId,
                            onOpenBrowser = if (bot != null || message.from != null) ({ url -> openBrowser(threadId, url, false) }) else null,
                        )
                        message.secret != null -> SecretCardView(message, message.secret!!, ws, bot?.id ?: message.from, threadId)
                        message.connector != null -> ConnectorCardView(message, message.connector!!, ws, bot?.id ?: message.from, threadId, onManageApp = openPlugin, openMcp = openMcp)
                        message.widget != null -> WidgetCardView(message, message.widget!!, ws, bot?.id, threadId, onOpenThread = openThread)
                        message.app != null -> AppCardView(message, message.app!!, ws, bot?.id, threadId)
                        message.artifact != null -> ArtifactCardView(
                            card = message.artifact!!,
                            onOpen = openArtifact,
                            onMention = if (wsConfig.referencesOffered) ({ ref -> composer.insertRef(ref) }) else null,
                        )
                        message.document != null -> DocumentCardView(
                            card = message.document!!,
                            onOpen = { doc -> openDoc = Triple(doc.botId, doc.id, doc.title) },
                            onDownload = { doc ->
                                pendingSave = PendingSave.Document(doc.botId, doc.id, doc.title, doc.kind)
                                save.launch(documentFileName(doc.title, doc.kind))
                            },
                            onMention = if (wsConfig.referencesOffered) ({ ref -> composer.insertRef(ref) }) else null,
                        )
                        message.failedReply != null -> FailedReplyCardView(
                            info = message.failedReply!!,
                            onRetry = if (bot != null && !working) ({
                                lastUserBefore(messages.orEmpty(), message)?.let { ws.regenerate(bot.id, threadId, it) }
                            }) else null,
                            onPickModel = if (bot != null) ({ modelOpen = true }) else null,
                        )
                        else -> SwipeToReply(
                            enabled = online && !message.id.startsWith(Workspace.LOCAL),
                            mine = message.isUser,
                            timestamp = if (prefs.dragTimestamps) message.at else null,
                            onReply = { composer.cancelEdit(); composer.replyTo = message },
                        ) { Bubble(
                            message, ws, bot?.id, threadId,
                            speaker = message.from?.let { speakers[it] },
                            failed = message.sendId != null && message.sendId in state.failedSends,
                            onLong = { m, at -> haptic(Haptic.LONG); held = m to at },
                            onOpenImage = { viewing = it },
                            onDownload = { m, file -> pendingSave = PendingSave.Attachment(m, file); save.launch(file.name) },
                            onRetry = { m -> ws.retryFailed(bot?.id, if (bot == null) roomIdOf(state, threadId) else null, threadId, m) },
                            onDiscard = { m -> m.sendId?.let { ws.discardFailed(threadId, it) } },
                            highlighted = highlighted == message.id,
                            revealFrom = when {
                                isNew && !message.isUser && takesOver > 0 -> takesOver
                                isNew && !message.isUser && ws.isOpenBot && message.kind == "text" && !message.isRichCard -> 0
                                else -> null
                            },
                            held = held?.first?.id == message.id,
                            onReact = if (canReact && !message.id.startsWith(Workspace.LOCAL)) { emoji -> haptic(Haptic.CONFIRM); ws.react(threadId, message, emoji) } else null,
                            places = places,
                            quoted = quoted,
                            onJumpToQuote = { id -> focus = id to (focus?.second ?: 0) + 1 },
                            onOpenRef = openRef,
                        ) }
                    }
                    if (!hideFooter) digestAt[message.id]?.let { DigestLine(it) }
                    if (helpEntry != null && message.id == helpAnchor) {
                        val (helpBotId, control) = helpEntry
                        val helpBot = state.bots.firstOrNull { it.id == helpBotId }
                        ControlPill(
                            helpBot?.name ?: "The bot", control, enabled = online,
                            onTake = {
                                haptic(Haptic.CONFIRM)
                                // The computer of the bot that asked: in a room, or when a helper asked in this chat, that
                                // isn't this chat's bot. Its browser is the one this conversation's work runs in.
                                val inBrowser = control.help?.inBrowser != false
                                when {
                                    bot != null && helpBotId == bot.id -> if (inBrowser && bot.hasBrowser) openBrowser(threadId, null, false) else openDesktop()
                                    else -> openComputer(helpBotId, threadId, inBrowser && helpBot?.hasBrowser == true)
                                }
                            },
                            onHandBack = { haptic(Haptic.CONFIRM); ws.handBackComputer(helpBotId) },
                        )
                    }
                    AnimatedVisibility(
                        (!hideFooter && message == latestReply) || reader.speaking == message.id,
                        enter = if (still) EnterTransition.None else fadeIn(tween(280, delayMillis = 120)) + expandVertically(),
                        exit = if (still) ExitTransition.None else fadeOut(tween(120)) + shrinkVertically(),
                    ) {
                        ReplyActions(
                            message, reader,
                            onCopy = { clipboard.setText(AnnotatedString(splitAttachments(message.text).text)); scope.launch { snackbar.showSnackbar("Copied") } },
                            onShare = { shareText(context, splitAttachments(message.text).text) },
                            onMore = { held = message to boundsOf(places[message.id]) },
                        )
                    }
                    if (message == latestReply && !message.isUser && message.card == null && message.widget == null && online) {
                        val chips = remember(message.id, message.text) { GenUi.chips(Markdown.blocks(splitAttachments(message.text).text)) }
                        ReplyChips(chips, onSend = { reply -> haptic(Haptic.CONFIRM); ws.send(bot?.id, roomId, threadId, reply) })
                    }
                    }
                }
                if (loadingOlder) item(key = "older", contentType = "older") { Box(Modifier.listMotion(this, still, slide).fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { LoadingIndicator(Modifier.size(32.dp)) } }
                if (entries.isEmpty() && !showLive) item(key = "empty", contentType = "empty") {
                    Column {
                        Empty(bot?.let { "Say hello to ${it.name}" } ?: "Say hello", bot?.description?.ifBlank { null } ?: "Messages you send here go to the computer this phone is paired with.", Modifier.fillMaxWidth())
                        PromptCards { prompt -> haptic(Haptic.CONFIRM); ws.send(bot?.id, roomId, threadId, prompt) }
                    }
                }
            }
        }

        // Messages fade out on their way under the header instead of being cut by its edge.
        val ground = MaterialTheme.colorScheme.background
        if (headerHeight > 0) Box(Modifier.fillMaxWidth().align(Alignment.TopCenter).height(with(density) { headerHeight.toDp() } + ChatInsets.Fade).drawBehind {
            if (!scrolledUnder) return@drawBehind
            val solid = size.height - (ChatInsets.HeaderCorner / 2 + ChatInsets.Fade).toPx()
            drawRect(Brush.verticalGradient(0f to ground, 1f to ground.copy(alpha = 0f), startY = solid.coerceAtLeast(0f), endY = size.height))
        }.testTag("chat.headerFade"))
        Column(Modifier.fillMaxWidth().align(Alignment.TopCenter).onSizeChanged { headerHeight = it.height }) {
            androidx.compose.runtime.CompositionLocalProvider(LocalTeam provides peer) {
                ChatBar(
                    LocalOpenBot.current.chat, state, bot, roomName, memberBots, onBack, if (bot != null || ws.isOpenBot) openProfile else { { roomOpen = true } }, room = room,
                    openTasks = { tasksOpen = true }, newTask = { bot?.let { ws.newTask(it.id) } }, openComputer = if (ws.isOpenBot && bot != null) ({ openBrowser(threadId, null, false) }) else openComputer,
                    openBot = ws.isOpenBot,
                    shareChat = messages?.takeIf { list -> list.any { !it.hidden && it.text.isNotBlank() } }?.let { list -> { shareText(context, transcript(list, bot?.name, memberBots)) } },
                    scrolledUnder = { scrolledUnder },
                    activeSpeakers = room?.speakers.orEmpty().distinct().mapNotNull { id -> memberBots.find { it.id == id } },
                    roomWorking = room != null && working && !hasLiveText,
                    listening = { composer.text.text.isNotBlank() },
                    more = peer?.takeIf { !it.offline && (bot != null || roomId != null) }?.let { session ->
                        if (bot != null) listOfNotNull(
                            MenuAction("Context", Icons.Rounded.DataUsage, "chat.menu.context") { teamSheet = "context" }.takeIf { session.can("context-usage-v1") },
                            MenuAction("Ask on the side", Icons.Rounded.QuestionAnswer, "chat.menu.side") { teamSheet = "side" }.takeIf { session.can("side-question-v1") },
                        ) else listOfNotNull(
                            MenuAction("Threads", Icons.Rounded.Forum, "chat.menu.threads") { teamSheet = "threads" }.takeIf { session.can("channel-threads-v1") },
                            MenuAction("Work and waits", Icons.Rounded.HourglassEmpty, "chat.menu.work") { teamSheet = "work" },
                            MenuAction("Context", Icons.Rounded.DataUsage, "chat.menu.context") { teamSheet = "context" }.takeIf { session.can("chat-history-v1") },
                        )
                    }.orEmpty(),
                )
            }
            if (!ws.isOpenBot || !state.loaded) ConnectionBanner(state.link, ws.saved.shown, ws::retry, ws::wake)
            AnimatedVisibility(pinnedId != null, enter = if (still) EnterTransition.None else fadeIn() + expandVertically(), exit = if (still) ExitTransition.None else fadeOut() + shrinkVertically()) {
                PinnedBar(
                    pins?.firstOrNull()?.text ?: pinned?.let { splitAttachments(it.text).text } ?: "Pinned message",
                    onOpen = { if (ws.isOpenBot) showPins = true else pinnedId?.let { id -> focus = id to (focus?.second ?: 0) + 1 } },
                    onUnpin = if (online) { { haptic(Haptic.TAP); unpin(pinnedId) } } else null,
                )
            }
            room?.let { BulletinBar(it.id, it.bulletin) }
            AnimatedVisibility(
                findOpen,
                enter = if (still) EnterTransition.None else fadeIn() + expandVertically(),
                exit = if (still) ExitTransition.None else fadeOut() + shrinkVertically(),
            ) {
                val shown = remember { Animatable(1f) }
                LaunchedEffect(findOpen) { if (findOpen) shown.snapTo(1f) }
                OverlayBack(shown, closing = !findOpen) { findOpen = false; findQuery = "" }
                Row(
                    Modifier.fillMaxWidth().graphicsLayer { alpha = shown.value }.padding(horizontal = 12.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(horizontal = 12.dp, vertical = 4.dp)
                        .testTag("chat.findBar"),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Search, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    OutlinedTextField(
                        value = findQuery,
                        onValueChange = { findQuery = it; findIndex = 0; ChatSearch.findMatches(messages.orEmpty(), it).firstOrNull()?.let { id -> focus = id to (focus?.second ?: 0) + 1 } },
                        modifier = Modifier.weight(1f).testTag("chat.findField"),
                        placeholder = { Text("Find in chat") },
                        singleLine = true,
                    )
                    if (findMatches.isNotEmpty()) {
                        Text("${findIndex + 1}/${findMatches.size}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(horizontal = 6.dp))
                        IconButton(onClick = {
                            findIndex = (findIndex - 1 + findMatches.size) % findMatches.size
                            focus = findMatches[findIndex] to (focus?.second ?: 0) + 1
                        }) { Icon(Icons.Rounded.KeyboardArrowUp, "Previous match") }
                        IconButton(onClick = {
                            findIndex = (findIndex + 1) % findMatches.size
                            focus = findMatches[findIndex] to (focus?.second ?: 0) + 1
                        }) { Icon(Icons.Rounded.KeyboardArrowDown, "Next match") }
                    }
                    IconButton(onClick = { findOpen = false; findQuery = "" }) { Icon(Icons.Rounded.Close, "Close find") }
                }
            }
        }

        val away by remember { derivedStateOf { list.firstVisibleItemIndex > 3 || (showLive && list.firstVisibleItemIndex > 0) } }
        AnimatedVisibility(
            away || unreadDividerId != null, Modifier.align(Alignment.BottomCenter).padding(bottom = with(density) { composerHeight.toDp() } + 8.dp),
            enter = if (still) EnterTransition.None else fadeIn() + scaleIn(initialScale = 0.6f), exit = if (still) ExitTransition.None else fadeOut() + scaleOut(targetScale = 0.6f),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                unreadDividerId?.let { id ->
                    AssistChip(onClick = { focus = id to (focus?.second ?: 0) + 1 },
                        label = { Text("NEW") }, modifier = Modifier.testTag("chat.jumpUnread"))
                }
                if (away) GlassIconButton(Icons.Rounded.KeyboardArrowDown, "Jump to latest", ::followLatest, size = 48)
            }
        }
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { composerHeight = it.height }.navigationBarsPadding()) {
            val requested = requestedTakeover(peer, bot?.id)
            if (ws.isOpenBot && bot != null && online && requested != null) {
                Box(Modifier.fillMaxWidth().padding(bottom = 6.dp), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Button(onClick = { haptic(Haptic.CONFIRM); openBrowser(threadId, null, true) },
                        Modifier.height(48.dp).testTag("chat.takeControl"), shape = CircleShape,
                        enabled = peer?.let { "browser-user-control" !in it.absent && "browser-view" !in it.absent } == true) {
                        Text("Take control", maxLines = 1)
                    }
                }
            }
            SlashCommandPopup(
                composer = composer, openBot = ws.isOpenBot,
                onCommand = { name ->
                    when (name) {
                        "/new" -> if (ws.isOpenBot) tasksOpen = true else bot?.let { ws.newTask(it.id) }
                        "/model" -> if (bot != null) modelOpen = true
                        "/find" -> findOpen = true
                        "/copy" -> {
                            val md = ChatSearch.toMarkdown(messages.orEmpty(), bot?.name)
                            clipboard.setText(AnnotatedString(md))
                            scope.launch { snackbar.showSnackbar("Copied chat as Markdown") }
                        }
                        "/call" -> if (bot != null) openCall(threadId)
                        "/profile" -> if (bot != null) openProfile()
                        "/threads" -> if (bot != null) tasksOpen = true else teamSheet = "threads"
                        "/context" -> teamSheet = "context"
                        "/side" -> if (bot != null) teamSheet = "side"
                    }
                },
            )
            Composer(
                composer, ws, model.settings, model.viewModelScope, placesState?.places?.size == 1,
                bot?.id, if (bot == null) roomIdOf(state, threadId) else null, threadId,
                working = working, online = state.link.takesMessages,
                placeholder = bot?.let { "Message ${it.name}" } ?: "Message ${roomName ?: "the room"}",
                onSent = ::followLatest,
                members = memberBots,
                model = bot?.model,
                instances = instances,
                onModel = if (bot != null) ({ modelOpen = true }) else null,
                onCall = if (bot != null && (ws.isOpenBot || voiceReady)) ({ openCall(threadId) }) else null,
                messages = messages,
                referencesOffered = wsConfig.referencesOffered,
                referencesFiles = wsConfig.referencesFiles,
                speech = speech,
            )
        }

        forward?.let { text ->
            GlassSheet({ forward = null }, tag = "message.forward") { sheet ->
                Text("Send to a channel", Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.titleLarge)
                state.rooms.filterNot { it.raw["archived"] == kotlinx.serialization.json.JsonPrimitive(true) }.forEach { target ->
                    SettingRow(target.name, "Opens with the text ready to send", Icons.Rounded.Forum, onClick = {
                        sheet.close {
                            model.composer(ws.saved.place.id, null, target.id, target.threadId).insert(text)
                            openThread(null, target.id, target.threadId)
                        }
                    })
                }
            }
        }
        held?.let { (message, at) ->
            val split = remember(message.id, message.text, message.attachments) { messageMedia(message) }
            val full = split.text + split.pastes.joinToString("") { "\n\n```\n$it\n```" }
            val local = message.id.startsWith(Workspace.LOCAL)
            val lastBotText = remember(messages) { messages?.lastOrNull { !it.isUser && it.kind == "text" && it.text.isNotBlank() }?.id }
            val pin = if (ws.isOpenBot) pins?.find { it.id == message.id }?.id else pinnedId
            val acts = actsFor(message, split.text, botChat = bot != null, lastBotText = lastBotText,
                busy = working, pinnedId = pin, online = online).toMutableList()
            if (ws.isOpenBot) {
                acts.removeAll(listOf(Act.Edit, Act.Regenerate, Act.Branch, Act.DeleteDown, Act.Report))
                if (online && !local && bot != null && peer?.can("agent-thread-branches-v1") == true) acts.add(Act.Branch)
                if (pins == null) acts.remove(Act.Pin)
                if (online && !local && peer?.absent?.contains("message-delete-v1") == false) acts.add(Act.DeleteDown)
            }
            fun copy(text: String, what: String) { clipboard.setText(AnnotatedString(text)); scope.launch { snackbar.showSnackbar("$what copied") } }
            fun run(act: Act) {
                when (act) {
                    Act.Reply -> { composer.cancelEdit(); composer.replyTo = message }
                    Act.Copy -> copy(split.text, "Message")
                    Act.Select -> selecting = full
                    Act.Share -> shareText(context, split.text)
                    Act.ReadAloud -> reader.toggle(message)
                    Act.Regenerate -> if (bot != null) lastUserBefore(messages.orEmpty(), message)?.let { ws.regenerate(bot.id, threadId, it) }
                    Act.Edit -> composer.startEdit(message)
                    Act.DeleteDown -> deleting = message
                    Act.Pin -> if (ws.isOpenBot && bot != null) ws.pinMessage(bot.id, message.id, true)
                        else ws.pin(bot?.id, roomId, threadId, message.id)
                    Act.Unpin -> unpin(message.id)
                    Act.Branch -> if (ws.isOpenBot) scope.launch {
                        try {
                            val session = checkNotNull(peer)
                            val id = session.branchFrom(checkNotNull(bot).id, null, message.id)
                            threadOpen = session.tasks(bot.id).find { it.id == id }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { snackbar.showSnackbar(integrationError(e)) }
                    } else {
                        val target = bot?.id ?: message.from ?: composer.replyTo?.from
                        if (target != null) scope.launch {
                            val thread = ws.branch(target)
                            if (thread == null) { snackbar.showSnackbar("Couldn't start a new chat"); return@launch }
                            model.composer(ws.saved.place.id, target, null, thread).insert(branchQuote(split.text))
                            if (bot == null) openBotChat(target) else snackbar.showSnackbar("New chat started with the quote ready to send")
                        }
                    }
                    Act.Report -> {
                        val (to, subject, body) = reportMail(message, split.text)
                        val uri = Uri.parse("mailto:$to?subject=${Uri.encode(subject)}&body=${Uri.encode(body)}")
                        runCatching { context.startActivity(Intent(Intent.ACTION_SENDTO, uri)) }.onFailure { scope.launch { snackbar.showSnackbar("No email app to send the report") } }
                    }
                }
            }
            val links = remember(full) { linksIn(full) }
            val code = remember(full) { codeIn(full) }
            val contextual = buildList {
                val channels = if (ws.isOpenBot && bot != null && !local && split.text.isNotBlank()) state.rooms.filterNot { it.raw["archived"] == kotlinx.serialization.json.JsonPrimitive(true) } else emptyList()
                if (channels.isNotEmpty()) add(MenuItem("Send to a channel", Icons.Rounded.Forum, "message.channel") { forward = split.text })
                if (online && !local && bot != null && !message.isUser &&
                    peer?.absent?.contains("conversation-unread-from-v1") == false) {
                    add(MenuItem("Mark unread from here", Icons.Rounded.MarkChatUnread, "message.unread") {
                        onBack()
                        ws.markUnreadFrom(bot.id, message.id)
                    })
                }
                links.take(3).forEach { link ->
                    val host = Uri.parse(link).host?.removePrefix("www.") ?: "link"
                    add(MenuItem("Open $host", MenuIcons.open, "link.open") { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } })
                }
                if (links.size == 1) {
                    add(MenuItem("Copy link", MenuIcons.link, "link.copy") { copy(links[0], "Link") })
                    add(MenuItem("Share link", Icons.Rounded.Share, "link.share") { shareText(context, links[0]) })
                } else if (links.size > 1) add(MenuItem("Copy links", MenuIcons.link, "link.copy") { copy(links.joinToString("\n"), "Links") })
                if (code.isNotEmpty()) add(MenuItem(if (code.size == 1) "Copy code" else "Copy all code", MenuIcons.code, "code.copy") { copy(code.joinToString("\n\n"), "Code") })
                if (!ws.isOpenBot) split.images.take(2).forEach { image -> add(MenuItem("Open image", Icons.Rounded.Image, "image.open") { viewing = image.path }) }
                if (!ws.isOpenBot && !local) split.files.take(3).forEach { file -> add(MenuItem("Save ${file.name}", MenuIcons.save, "file.save") { pendingSave = PendingSave.Attachment(message, file); save.launch(file.name) }) }
            }
            val reading = reader.speaking == message.id
            fun item(act: Act) = MenuItem(if (act == Act.DeleteDown && ws.isOpenBot) "Delete message" else if (act == Act.ReadAloud && reading) "Stop reading" else act.label, act.icon(reading), act.name, act == Act.DeleteDown || act == Act.Report) { run(act) }
            MessageMenu(
                Held(message.id, at),
                mine = message.isUser,
                reactions = if (canReact && !local) message.mine else null,
                groups = listOf(contextual, acts.filter { it != Act.DeleteDown && it != Act.Report }.map(::item), acts.filter { it == Act.DeleteDown || it == Act.Report }.map(::item)),
                onReact = { emoji -> ws.react(threadId, message, emoji) },
                onDismiss = { held = null },
            ) {
                if (full.isNotBlank()) BubbleBody(full, message.isUser, false, refs = message.refs)
                else FileChip(split.files.firstOrNull()?.name ?: split.images.firstOrNull()?.name ?: "Attachment", null)
            }
        }
    }

        viewing?.let { path -> ImageViewer(ws, path) { viewing = null } }
        openDoc?.let { (docBotId, docId, docTitle) ->
            DocumentViewerPage(
                workspace = ws,
                botId = docBotId,
                docId = docId,
                initialTitle = docTitle,
                onDownload = { doc ->
                    pendingSave = PendingSave.Document(doc.botId, doc.id, doc.title, doc.kind, doc.content)
                    save.launch(documentFileName(doc.title, doc.kind))
                },
                onBack = { openDoc = null },
            )
        }
        selecting?.let { text -> SelectTextPage(text) { selecting = null } }
        if (computerOpen && bot != null) ComputerSheet(bot, cloudHome, onDismiss = { computerOpen = false }, watchBrowser = { openBrowser(threadId, null, false) }, watchDesktop = openDesktop)
        if (tasksOpen && bot != null) {
            if (ws.isOpenBot) androidx.compose.runtime.key(peer, bot.id) {
                ThreadsSheet(peer, bot.id, bot.name, { tasksOpen = false }) { tasksOpen = false; threadOpen = it }
            } else TasksSheet(ws, bot, onDismiss = { tasksOpen = false })
        }
        val teamPeer = peer?.takeIf { !it.offline }
        if (teamPeer != null) teamSheet?.let { sheet ->
            GlassSheet({ teamSheet = null }, tag = "chat.$sheet") {
                if (bot != null) when (sheet) {
                    "context" -> ContextDetails(teamPeer, bot.id, busy = working)
                    "side" -> SideQuestions(teamPeer, bot.id, bot.name)
                } else if (roomId != null) when (sheet) {
                    "threads" -> ChannelThreads(teamPeer, roomId, revision) { teamSheet = null; channelThread = it }
                    "work" -> ChannelQueue(teamPeer, roomId, revision, memberBots.associate { it.id to it.name })
                    "context" -> ChannelContext(teamPeer, roomId)
                }
            }
        }
        threadOpen?.let { task -> if (bot != null) androidx.compose.runtime.key(task.id) {
            ThreadPage(ws, model.settings, model.viewModelScope, bot, task, { threadOpen = null }) { threadOpen = it }
        } }
        channelThread?.let { thread -> ChannelThreadPage(ws, model.settings, model.viewModelScope, thread, memberBots) { channelThread = null } }
        if (modelOpen && bot != null) ModelSheet(ws, bot, threadId, onDismiss = { modelOpen = false }, settings = model.settings, onManageProviders = openProviders)
        if (showPins) GlassSheet({ showPins = false }, tag = "chat.messagePins") { sheet ->
            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
                items(pins.orEmpty()) { pin ->
                    SettingRow(pin.text.ifBlank { "Pinned message" }, onClick = {
                        sheet.close { focus = pin.id to ((focus?.second ?: 0) + 1) }
                    }) {
                        TextButton({ unpin(pin.id) }, enabled = online) { Text("Unpin") }
                    }
                }
            }
        }
        if (!ws.isOpenBot) PinsDrawer(
            open = pinsOpen, onOpen = { haptic(Haptic.TAP); pinsOpen = true }, onClose = { pinsOpen = false },
            pinned = pinned, pinnedAuthor = pinAuthor(pinned, memberNameMap, bot?.name), bulletin = room?.bulletin.orEmpty(),
            onJump = { id -> focus = id to (focus?.second ?: 0) + 1 },
            onUnpin = if (online && pinnedId != null) { { haptic(Haptic.TAP); unpin(pinnedId) } } else null,
        )
        if (roomOpen && room != null) {
            val full by ws.state.collectAsStateWithLifecycle()
            RoomSheet(ws, room, memberBots, canEdit = !ws.isOpenBot && ws.saved.place.admin, onDismiss = { roomOpen = false },
                allBots = full.bots.filterNot { it.hidden }, onDeleted = { roomOpen = false; onBack() })
        }
    }
    }

    deleting?.let { message ->
        GlassDialog(
            if (ws.isOpenBot) "Delete this message?" else "Delete from here down?",
            if (ws.isOpenBot) "Only this message will be deleted from the server." else "This message and everything after it leave the chat, and the bot won't see them when it next replies.",
            onDismiss = { deleting = null },
            confirm = DialogAction("Delete", "delete.confirm", destructive = true) {
                if (ws.isOpenBot) ws.removeMessage(bot?.id, roomId, message.id)
                else bot?.let { ws.truncate(it.id, threadId, message) }
                haptic(Haptic.CONFIRM)
                deleting = null
            },
            dismiss = DialogAction("Cancel") { deleting = null },
            tag = "delete",
        )
    }

}

@Composable
private fun SlashCommandPopup(composer: ComposerState, openBot: Boolean, onCommand: (String) -> Unit) {
    val slashMatches = remember(composer.text.text, openBot) { SlashCommands.match(composer.text.text).filterNot { it.name == "/call" && openBot || it.name in setOf("/threads", "/context", "/side") && !openBot } }
    if (slashMatches.isEmpty()) return
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
            .clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(vertical = 4.dp)
            .testTag("chat.slashPopup"),
    ) {
        slashMatches.forEach { cmd ->
            Row(
                Modifier.fillMaxWidth().clickable {
                    composer.text = androidx.compose.ui.text.input.TextFieldValue("")
                    onCommand(cmd.name)
                }.padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(cmd.name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                Spacer(Modifier.width(12.dp))
                Text(cmd.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.listMotion(scope: LazyItemScope, still: Boolean, slide: Boolean): Modifier = with(scope) {
    if (still) this@listMotion
    else animateItem(
        fadeInSpec = Motion.effects(false),
        placementSpec = if (slide) Motion.offset(false) else null,
        fadeOutSpec = Motion.effectsFast(false),
    )
}

/**
 * Messages that arrived live while the chat is open: after the last one it opened with, and sent within the last minute.
 * Older history that loads later, or a backlog fetched after a reconnect, is shown as it is.
 */
internal fun arrivals(messages: List<Message>?, initial: Set<String>?, openedAt: Long, now: Long = System.currentTimeMillis()): Set<String> {
    if (messages == null || initial == null) return emptySet()
    val last = messages.indexOfLast { it.id in initial }
    val since = minOf(openedAt, now) - 60_000
    return messages.subList(last + 1, messages.size).filter { it.id !in initial && (it.at <= 0L || it.at >= since) }.mapTo(HashSet()) { it.id }
}

/** The conversation as plain text, each message under its speaker's name; tool steps and hidden runs are left out. */
internal fun transcript(messages: List<Message>, botName: String?, members: List<Bot>): String =
    messages.filter { !it.hidden && it.kind != "activity" && it.tool == null && it.text.isNotBlank() }.joinToString("\n\n") { m ->
        val who = when {
            m.isUser -> "You"
            else -> members.firstOrNull { it.id == m.from }?.name ?: botName ?: "Bot"
        }
        "$who:\n${m.text.trim()}"
    }

private fun shareText(context: android.content.Context, text: String) {
    context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
}

private fun roomIdOf(state: WorkspaceState, threadId: String) = state.rooms.firstOrNull { it.threadId == threadId }?.id

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun TasksSheet(ws: Workspace, bot: Bot, onDismiss: () -> Unit) {
    var renaming by remember { mutableStateOf<Task?>(null) }
    var deleting by remember { mutableStateOf<Task?>(null) }
    val tasks = remember(bot.tasks) { bot.tasks.filter { !it.hidden }.sortedWith(compareBy<Task> { it.archived }.thenByDescending { it.pinned }.thenByDescending { it.updatedAt }) }
    GlassSheet(onDismiss, tag = "tasks") { sheet ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Conversations", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = { sheet.close { ws.newTask(bot.id) } }) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(6.dp)); Text("New") }
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).padding(bottom = 16.dp)) {
            items(tasks, key = { it.threadId }) { task ->
                val current = task.threadId == bot.threadId
                ListItem(
                    headlineContent = { Text(task.title.ifBlank { "Untitled conversation" }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(listOfNotNull(if (task.archived) "Archived" else null, if (task.busy) "Working" else null, if (task.unread) "Unread" else null, whenText(task.updatedAt)).joinToString(" · ")) },
                    trailingContent = {
                        Row {
                            Icon(Icons.Rounded.Edit, "Rename", Modifier.clip(CircleShape).clickable { renaming = task }.padding(8.dp))
                            Icon(Icons.Rounded.Delete, "Delete", Modifier.clip(CircleShape).clickable { deleting = task }.padding(8.dp))
                        }
                    },
                    colors = ListItemDefaults.colors(containerColor = if (current) MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f) else Color.Transparent),
                    modifier = Modifier.padding(horizontal = 8.dp).clip(RoundedCornerShape(20.dp)).clickable { sheet.close { if (!current) ws.loadThread(bot.id, task.threadId) } }.testTag("task"),
                )
            }
        }
    }
    renaming?.let { task ->
        var title by remember(task.threadId) { mutableStateOf(task.title) }
        val rename = {
            val name = title.trim()
            if (name.isNotEmpty()) {
                ws.act { it.renameTask(bot.id, task.threadId, name) }
                renaming = null
            }
        }
        GlassDialog(
            "Rename conversation",
            onDismiss = { renaming = null },
            confirm = DialogAction("Rename", "task.rename.confirm", enabled = title.isNotBlank()) { rename() },
            dismiss = DialogAction("Cancel") { renaming = null },
            tag = "task.rename",
        ) {
            DialogField(title, { title = it }, "Conversation name", onDone = rename)
        }
    }
    deleting?.let { task ->
        GlassDialog(
            "Delete this conversation?",
            "“${task.title.ifBlank { "Untitled conversation" }}” and its messages are removed from ${bot.name} on the computer too.",
            onDismiss = { deleting = null },
            confirm = DialogAction("Delete", "task.delete.confirm", destructive = true) { ws.act { it.deleteTask(bot.id, task.threadId) }; deleting = null },
            dismiss = DialogAction("Cancel") { deleting = null },
            tag = "task.delete",
        )
    }
}

@Composable
private fun ImageViewer(ws: Workspace, path: String, onClose: () -> Unit) {
    val image by produceState<ImageBitmap?>(null, path) { value = runCatching { Images.load(ws, path, maxSide = 2880) }.getOrNull() }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val transform = rememberTransformableState { zoom, pan, _ ->
        scale = (scale * zoom).coerceIn(1f, 6f)
        offset = if (scale == 1f) androidx.compose.ui.geometry.Offset.Zero else offset + pan
    }
    Box(
        Modifier.fillMaxSize().predictivePage(onClose).background(Color.Black).transformable(transform)
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = if (scale > 1f) 1f else 2.5f; offset = androidx.compose.ui.geometry.Offset.Zero }) }
            .testTag("image.viewer"),
        contentAlignment = Alignment.Center,
    ) {
        val loaded = image
        if (loaded == null) LoadingIndicator()
        else Image(
            loaded, null, contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize().graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
        )
        val ctx = LocalContext.current
        val snackbar = LocalSnackbar.current
        val scope = rememberCoroutineScope()
        Row(Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).clickable(role = Role.Button, onClickLabel = "Share image") {
                    scope.launch {
                        val name = path.substringAfterLast('/').ifBlank { "image.png" }
                        val uri = withContext(Dispatchers.IO) {
                            runCatching {
                                val bytes = ws.client?.attachmentBytes(path) ?: return@runCatching null
                                val dir = File(ctx.cacheDir, "shared").apply { mkdirs() }
                                val file = File(dir, name)
                                file.writeBytes(bytes)
                                FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
                            }.getOrElse {
                                if (it is kotlinx.coroutines.CancellationException) throw it
                                null
                            }
                        }
                        if (uri == null) {
                            snackbar.showSnackbar("Couldn't share image")
                            return@launch
                        }
                        val intent = Intent(Intent.ACTION_SEND).apply {
                            type = "image/*"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { ctx.startActivity(Intent.createChooser(intent, "Share image")) }
                            .onFailure { snackbar.showSnackbar("Couldn't share image") }
                    }
                }.testTag("image.viewer.share"),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Rounded.Share, "Share image", tint = Color.White)
            }
            Box(Modifier.size(48.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)).clickable(role = Role.Button, onClickLabel = "Close", onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Close, "Close", tint = Color.White)
            }
        }
    }
}

