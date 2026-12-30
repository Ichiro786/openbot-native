package bot.openbot.nativeapp.ui.computer

import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.automirrored.rounded.Backspace
import androidx.compose.material.icons.automirrored.rounded.KeyboardReturn
import androidx.compose.material.icons.automirrored.rounded.KeyboardTab
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Mouse
import androidx.compose.material.icons.rounded.SelectAll
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.automirrored.rounded.HelpOutline
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.typedEdit
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.LocalMenus
import bot.openbot.nativeapp.ui.common.MenuAction
import bot.openbot.nativeapp.ui.common.MenuDivider
import bot.openbot.nativeapp.ui.common.MenuEntry
import bot.openbot.nativeapp.ui.common.menuAnchor
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.LocalHaze
import bot.openbot.nativeapp.ui.theme.LocalLiveBackdrop
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.theme.glass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

@Composable
internal fun requestedTakeover(session: IntegrationSession?, bot: String?): JsonObject? {
    val requests = session?.browserRequests?.collectAsStateWithLifecycle()?.value.orEmpty()
    if (bot == null || requests.isEmpty() || session?.offline != false) return null
    var now by remember(requests) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(requests, now) {
        val next = requests.map { it.text("expiresAt").millis() }.filter { it > now }.minOrNull()
        if (next != null) {
            kotlinx.coroutines.delay((next - System.currentTimeMillis()).coerceAtLeast(1))
            now = System.currentTimeMillis()
        }
    }
    return requests.firstOrNull { it.takeoverTab(bot, now) != null }
}

/** A failed action and how to run it again. */
private class BrowserIssue(val text: String, val retry: (() -> Unit)?)

@Composable
internal fun OpenBotBrowser(ws: Workspace, botId: String, name: String, threadId: String?, startUrl: String?, takeControl: Boolean, back: () -> Unit) {
    val session by ws.integrations.collectAsStateWithLifecycle()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val focus = LocalFocusManager.current
    val haptic = rememberHaptic()
    val snackbar = LocalSnackbar.current
    val still = LocalOpenBot.current.reducedMotion
    val context = LocalContext.current
    val request = requestedTakeover(session, botId)
    val requested = request?.text("tabId")
    val requestId = request?.get("requestId") as? JsonPrimitive
    var owner by remember(session, botId) { mutableStateOf<JsonPrimitive?>(null) }
    var tabs by remember(ws, botId, session) { mutableStateOf<List<BrowserTab>?>(null) }
    var selected by remember(ws, botId) { mutableStateOf<String?>(null) }
    var autoTake by remember(ws, botId) { mutableStateOf(takeControl) }
    val tab = tabs.orEmpty().find { it.id == (selected ?: requested) } ?: tabs?.firstOrNull()
    var page by remember(session, tab?.id) { mutableStateOf<BrowserPage?>(null) }
    var issue by remember(session, botId) { mutableStateOf<BrowserIssue?>(null) }
    var pageError by remember(session, tab?.id) { mutableStateOf<String?>(null) }
    var listError by remember(session, botId) { mutableStateOf<String?>(null) }
    // What the running command is doing, for the status line. Null when idle.
    var doing by remember(session, botId) { mutableStateOf<String?>(null) }
    val busy = doing != null
    var taking by remember(session, botId) { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var reconnect by remember { mutableIntStateOf(0) }
    var input by remember(session, tab?.id) { mutableStateOf<(suspend (JsonObject) -> Unit)?>(null) }
    var previewOnly by remember(session, tab?.id) { mutableStateOf(false) }
    var held by remember(session, botId) { mutableStateOf<String?>(null) }
    val holds = session?.browserHolds?.collectAsStateWithLifecycle()?.value.orEmpty()
    // Control taken for an agent's request lasts as long as the request. Control the person took for themselves lasts until they let go.
    val controlling = held != null && held == tab?.id && held in holds && (owner == null || owner == requestId && held == requested)
    val inUse = !controlling && tab?.id in holds
    LaunchedEffect(holds) { if (held !in holds) held = null }
    val ready = session != null && !busy && tabs != null && listError == null
    val canTake = tab != null && ready && !inUse && input != null && page != null && session?.absent?.contains("browser-user-control") == false
    var typing by remember(session, tab?.id, controlling) { mutableStateOf(false) }
    val showKeyboard = typing && controlling
    var editing by remember(ws, botId) { mutableStateOf(!startUrl.isNullOrBlank()) }
    var prefill by remember(ws, botId) { mutableStateOf(startUrl?.takeIf { it.isNotBlank() }) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var landscape by rememberSaveable { mutableStateOf(false) }
    var help by remember { mutableStateOf(false) }
    var clearing by remember { mutableStateOf<BrowserTab?>(null) }
    val scope = key(session) { rememberCoroutineScope() }
    val queue = remember(session, botId) { Mutex() }
    fun send(values: List<JsonObject>) {
        val live = input ?: return
        if (!controlling || busy) return
        scope.launch {
            try {
                queue.withLock {
                    val peer = session ?: return@withLock
                    val id = held ?: return@withLock
                    for (value in values) {
                        if (input !== live || id != tab?.id || id !in peer.browserHolds.value ||
                            owner?.let { peer.takeover(botId, id, it) == null } == true) break
                        live(value)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { issue = BrowserIssue("Your touch did not reach the page. Check the connection and try again.", null) }
        }
    }

    fun runCommand(what: String, retry: (() -> Unit)? = null, block: suspend IntegrationSession.() -> Unit) {
        val peer = session
        if (peer == null) {
            issue = BrowserIssue("The browser is offline. Reconnect to the server, then try again.", { ws.retry() })
            return
        }
        if (busy) {
            issue = BrowserIssue("The browser is still busy with your last request. Try again in a moment.", retry)
            return
        }
        doing = what
        issue = null
        scope.launch {
            try { queue.withLock { peer.block() } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                issue = BrowserIssue(browserError(e), retry)
                // A slow page can still have opened. The list tells.
                refresh++
            }
            finally { doing = null }
        }
    }

    suspend fun IntegrationSession.release() {
        val id = held ?: return
        browserControl(id, false)
        held = null
    }

    fun take() {
        val id = tab?.id ?: return
        if (!canTake) return
        val asked = requestId?.takeIf { requested == id }
        autoTake = false
        taking = true
        haptic(Haptic.CONFIRM)
        runCommand("Taking control…", ::take) {
            try {
                if (asked != null && takeover(botId, id, asked) == null) return@runCommand
                browserControl(id, true)
                if (asked != null && takeover(botId, id, asked) == null) {
                    browserControl(id, false)
                    return@runCommand
                }
                owner = asked
                selected = id
                held = id
            } finally { taking = false }
        }
    }

    fun leave(complete: Boolean) {
        if (taking) return
        val id = held
        if (id == null) back() else if (!busy) runCommand(if (complete) "Handing back…" else "Letting go…", { leave(complete) }) {
            release()
            owner?.takeIf { complete }?.let { completeBrowserRequest(botId, id, it) }
            if (!complete || owner != null) back()
        }
    }
    Immersive(fullscreen)
    Landscape(landscape)
    BackHandler(held != null || taking) { leave(false) }
    // Registered later, so these close first.
    BackHandler(typing || fullscreen || editing) {
        if (editing) { editing = false; prefill = null } else if (typing) typing = false else fullscreen = false
    }
    LaunchedEffect(held, requestId, requested, busy) {
        if (!busy && held != null && owner != null && (owner != requestId || held != requested)) runCommand("Letting go…") { release() }
    }
    LaunchedEffect(canTake, tab?.id, requested) {
        if (autoTake && canTake && requested == tab?.id) take()
    }
    LaunchedEffect(session, held) {
        val peer = session ?: return@LaunchedEffect
        val id = held ?: return@LaunchedEffect
        try { kotlinx.coroutines.awaitCancellation() }
        finally {
            if (held == id) withContext(kotlinx.coroutines.NonCancellable) {
                try { peer.browserControl(id, false) } catch (_: Exception) { /* Peer close also releases the tab. */ }
            }
        }
    }

    fun open(url: String) {
        focus.clearFocus()
        runCommand("Opening ${browserHost(url) ?: "the page"}…", { open(url) }) {
            release()
            val opened = openBrowserTab(botId, threadId, url)
            tabs = tabs.with(opened)
            selected = opened.id
            refresh++
        }
    }

    fun act(action: String, url: String? = null) {
        val target = tab?.id ?: return
        focus.clearFocus()
        val what = when (action) {
            "back" -> "Going back…"
            "forward" -> "Going forward…"
            "reload" -> "Reloading…"
            else -> "Opening ${url?.let(::browserHost) ?: "the page"}…"
        }
        runCommand(what, { act(action, url) }) {
            val direction = action == "back" || action == "forward"
            call(Route("POST", "/v1/browser/" + if (direction) "navigate" else action), buildJsonObject {
                put("tabId", target)
                if (direction) put("direction", action)
                if (action == "load") put("url", url)
            }, write = true)
            refresh++
        }
    }

    fun close(id: String): Unit = runCommand("Closing the tab…", { close(id) }) {
        if (id == held) release()
        call(Route("POST", "/v1/browser/close"), ref("tabId", id), write = true)
        val next = tabs.orEmpty().neighbour(id)
        if (tab?.id == id) selected = next
        tabs = tabs.orEmpty().filterNot { it.id == id }
        refresh++
    }

    fun choose(id: String) {
        if (id == tab?.id) return
        autoTake = false
        editing = false
        if (held == null) selected = id else runCommand("Letting go…") { release(); selected = id }
    }

    /** Every way this cannot open a page says so. */
    fun go(typed: String) {
        val url = browserUrl(typed)
        when {
            url == null -> issue = BrowserIssue(
                if (typed.isBlank()) "Type a search or a web address first." else "That isn't a web address this browser can open. Try a search, or an address that starts with https://.", null)
            inUse -> issue = BrowserIssue("Someone else is using this tab. Open a new tab, or try again when they finish.", { open(url) })
            else -> {
                editing = false
                prefill = null
                if (tab == null || session?.absent?.contains("browser-navigation") == true) open(url) else act("load", url)
            }
        }
    }

    LaunchedEffect(session, refresh) {
        val peer = session ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var quick = if (refresh > 0) 5 else 0
            while (isActive) {
                try {
                    tabs = peer.browserTabs(botId, threadId)
                    listError = null
                    if (tabs.orEmpty().none { it.id == held }) held = null
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { listError = browserError(e); break }
                delay(if (quick-- > 0 || tabs.orEmpty().any { it.loading }) 1_000 else 4_000)
            }
        }
    }
    val notes = remember(session, tab?.id) { PageNotes() }
    var trackpad by rememberSaveable { mutableStateOf(false) }
    val clipboard = remember { context.getSystemService(android.content.ClipboardManager::class.java) }
    fun copy(text: String) { clipboard.setPrimaryClip(android.content.ClipData.newPlainText("From the page", text)); scope.launch { snackbar.showSnackbar("Copied to the phone") } }
    fun paste() {
        val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(context)?.toString().orEmpty()
        browserPaste(text)?.let { send(listOf(it)) } ?: scope.launch { snackbar.showSnackbar("The phone's clipboard is empty") }
    }
    fun copyFromPage() = send(listOf(buildJsonObject { put("type", "copy") }))
    notes.onCopied = { copied -> if (copied == null) scope.launch { snackbar.showSnackbar("That is too long to copy") } else {
        copy(copied)
        // Cut takes the text off the page only once the phone has it.
        if (notes.cutting) { notes.cutting = false; send(listOf(buildJsonObject { put("type", "cut"); put("text", copied) })) }
    } }
    val density = LocalDensity.current
    var stage by remember { mutableStateOf(IntSize.Zero) }
    var viewport by remember { mutableStateOf<BrowserViewport?>(null) }
    // The host lays the page out to fill this space. The keyboard only covers it for a while, and bars that slide in or
    // out settle first, so neither makes the page lay itself out again.
    LaunchedEffect(stage, showKeyboard, density) {
        if (showKeyboard || stage == IntSize.Zero) return@LaunchedEffect
        delay(if (viewport == null) 200 else 450)
        viewport = browserViewport(stage.width / density.density, stage.height / density.density)
    }
    LaunchedEffect(session, tab?.id, viewport, reconnect) {
        val peer = session ?: return@LaunchedEffect
        val id = tab?.id ?: return@LaunchedEffect
        val size = viewport ?: return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            var failures = 0
            while (isActive) {
                var ended: Exception? = null
                try {
                    peer.browserView(id, size, { input = it; previewOnly = false; pageError = null; failures = 0 }, { note -> scope.launch { notes.take(note) } }) { frame ->
                        withContext(Dispatchers.Default) { decodeBrowserBitmap(frame.image) }
                            ?.let { page = BrowserPage(it, frame.width, frame.height) }
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { ended = e }
                finally { input = null; notes.clear() }
                previewOnly = true
                failures++
                // Still pictures until the live view is worth another try. A host without live views stays on them.
                val pictures = if (ended is RpcFailure.Unsupported) Int.MAX_VALUE else minOf(2 * failures, 10)
                try {
                    var shown = 0
                    while (isActive && shown++ < pictures) {
                        page = peer.browserPicture(id)
                        pageError = null
                        delay(2_000)
                    }
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    pageError = browserError(ended?.takeUnless { it is RpcFailure.Unsupported } ?: e)
                    if (failures >= 3) break
                    delay(1_500L * failures)
                }
            }
        }
    }

    var topPx by remember { mutableIntStateOf(0) }
    var bottomPx by remember { mutableIntStateOf(0) }
    val haze = remember { HazeState() }
    val address = prefill ?: tab?.url.orEmpty()
    val status = browserStatus(name, session != null, doing, tab, controlling, inUse, requested != null && requested == tab?.id, previewOnly, page != null)
    val control: (@Composable () -> Unit)? = if (tab != null && (controlling || !inUse && session?.absent?.contains("browser-user-control") == false)) ({
        Pill(if (!controlling) "Take control" else if (owner == null) "Let go" else "Hand back", enabled = if (controlling) !busy else canTake, strong = true,
            onClick = { if (controlling) { haptic(Haptic.CONFIRM); leave(true) } else take() }, modifier = Modifier.testTag("browser.control"))
    }) else if (requested != null && tabs.orEmpty().any { it.id == requested }) ({
        Pill("Show request", enabled = !busy, strong = true, onClick = { choose(requested) }, modifier = Modifier.testTag("browser.request"))
    }) else null
    val shown = issue ?: listError?.let { text -> BrowserIssue(text) { listError = null; refresh++ } }
        ?: pageError?.takeIf { page != null }?.let { text -> BrowserIssue(text) { pageError = null; reconnect++ } }

    CompositionLocalProvider(LocalLiveBackdrop provides true, LocalHaze provides haze) {
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("browser")) {
            Box(
                Modifier.fillMaxSize().hazeSource(haze)
                    .padding(top = with(density) { (if (fullscreen) 0 else topPx).toDp() },
                        bottom = with(density) { (if (fullscreen && !showKeyboard) 0 else bottomPx).toDp() })
                    .onSizeChanged { stage = it },
                contentAlignment = Alignment.Center,
            ) {
                val current = page
                if (current != null && tab != null) BrowserStage(
                    current, controlling, dimmed = session == null || pageError != null,
                    description = "${tab.label}, the page in $name's browser", haptic = haptic, send = ::send,
                    onViewOnlyTap = {
                        if (snackbar.currentSnackbarData == null) scope.launch {
                            snackbar.showSnackbar(if (inUse) "Someone else is using this tab" else "Take control to use the page")
                        }
                    },
                    trackpad = trackpad,
                )
            }
            if (page == null || tab == null) Box(Modifier.align(Alignment.Center).padding(24.dp)) {
                when {
                    session == null -> BrowserCover(Icons.Rounded.LinkOff, "Browser offline", "Reconnect to see the pages open on the server.", "Reconnect") { ws.retry() }
                    listError != null -> Unit
                    doing != null -> BrowserCover(null, doing.orEmpty())
                    tabs == null -> BrowserCover(null, "Looking for open pages…")
                    tab == null -> BrowserCover(Icons.Rounded.Language, "No page open",
                        "Search or type an address above, or ask $name to open a page.", "New tab", second = "$name can't open pages?", onSecond = { help = true }) { open(BROWSER_HOME) }
                    pageError != null -> BrowserCover(Icons.Rounded.LinkOff, "Can't show this page", pageError, "Try again") { pageError = null; reconnect++ }
                    else -> BrowserCover(null, "Loading ${tab.host ?: "the page"}…")
                }
            }

            AnimatedVisibility(!fullscreen, Modifier.align(Alignment.TopCenter).onSizeChanged { topPx = it.height },
                enter = if (still) EnterTransition.None else slideInVertically { -it } + fadeIn(), exit = if (still) ExitTransition.None else slideOutVertically { -it } + fadeOut()) {
                Column(Modifier.statusBarsPadding()) {
                    BrowserBar(tab, address, status, controlling, live = input != null && page != null, editing, onEdit = { editing = it }, onGo = ::go,
                        onBack = { if (editing) { editing = false; prefill = null } else leave(false) }, busy = busy || tab?.loading == true,
                        onReload = { if (tab == null) refresh++ else act("reload") }) {
                        add(MenuAction("New tab", Icons.Rounded.Add, "browser.menu.newtab", enabled = !busy) { open(BROWSER_HOME) })
                        if (tab != null) add(MenuAction("Close this tab", Icons.Rounded.Close, "browser.menu.closetab", enabled = !busy && !inUse) { close(tab.id) })
                        add(MenuDivider)
                        add(MenuAction("Trackpad", Icons.Rounded.Mouse, "browser.menu.trackpad", selected = trackpad) { trackpad = !trackpad })
                        if (controlling) {
                            add(MenuAction("Paste from the phone", Icons.Rounded.ContentPaste, "browser.menu.paste") { paste() })
                            add(MenuAction("Copy the selection", Icons.Rounded.ContentCopy, "browser.menu.copy") { copyFromPage() })
                            add(MenuAction("Select everything", Icons.Rounded.SelectAll, "browser.menu.all") { send(browserKey("a", true, META)) })
                        }
                        if (tab != null && session?.can("browser-site-data-v1") == true && tab.host != null) add(MenuAction("Clear this site's data", Icons.Rounded.DeleteSweep, "browser.menu.clear", enabled = !busy && !inUse) { clearing = tab })
                        add(MenuDivider)
                        add(MenuAction("Full screen", Icons.Rounded.Fullscreen, "browser.menu.fullscreen") { fullscreen = true })
                        add(MenuAction("Landscape", Icons.Rounded.ScreenRotation, "browser.menu.landscape", selected = landscape) { landscape = !landscape })
                        add(MenuAction("Restart the live view", Icons.Rounded.RestartAlt, "browser.menu.restart", enabled = tab != null) { pageError = null; reconnect++; refresh++ })
                        add(MenuDivider)
                        add(MenuAction("$name can't open pages?", Icons.AutoMirrored.Rounded.HelpOutline, "browser.menu.help") { help = true })
                    }
                    if (!tabs.isNullOrEmpty()) BrowserTabs(tabs.orEmpty(), tab?.id, enabled = !busy,
                        closable = { it !in holds || it == held }, onChoose = ::choose, onClose = ::close, onNew = { open(BROWSER_HOME) })
                }
            }

            Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth()) {
                AnimatedVisibility(shown != null, enter = if (still) EnterTransition.None else fadeIn(), exit = if (still) ExitTransition.None else fadeOut()) {
                    shown?.let { problem ->
                        BrowserProblem(problem.text, enabled = !busy, retry = problem.retry, dismiss = if (problem === issue) ({ issue = null }) else null)
                    }
                }
                // Measured without the message above it: a message lies over the page and never resizes it.
                Column(Modifier.fillMaxWidth().onSizeChanged { bottomPx = it.height }
                    .windowInsetsPadding(if (showKeyboard) WindowInsets.navigationBars.union(WindowInsets.ime) else WindowInsets.navigationBars)) {
                    AnimatedVisibility(!fullscreen && tab != null, enter = if (still) EnterTransition.None else slideInVertically { it } + fadeIn(), exit = if (still) ExitTransition.None else slideOutVertically { it } + fadeOut()) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).glass(RoundedCornerShape(30.dp)).padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            val steer = ready && !inUse && session?.absent?.contains("browser-navigation") == false
                            BarIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Previous page", { act("back") }, Modifier.testTag("browser.previous"), enabled = steer)
                            BarIcon(Icons.AutoMirrored.Rounded.ArrowForward, "Next page", { act("forward") }, Modifier.testTag("browser.next"), enabled = steer)
                            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) { control?.invoke() }
                            BarIcon(Icons.Rounded.Keyboard, "Type on the page", { typing = !typing }, Modifier.testTag("browser.keyboard"), enabled = controlling && input != null)
                            BarIcon(Icons.Rounded.Fullscreen, "Full screen", { fullscreen = true }, Modifier.testTag("browser.fullscreen"))
                        }
                    }
                    AnimatedVisibility(showKeyboard, enter = if (still) EnterTransition.None else slideInVertically { it } + fadeIn(), exit = if (still) ExitTransition.None else slideOutVertically { it } + fadeOut()) {
                        BrowserKeys(::send, ::paste, ::copyFromPage) { typing = false }
                    }
                }
            }
            AnimatedVisibility(fullscreen, Modifier.align(Alignment.TopEnd), enter = if (still) EnterTransition.None else fadeIn(), exit = if (still) ExitTransition.None else fadeOut()) {
                Row(Modifier.statusBarsPadding().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (controlling) FloatingIcon(Icons.Rounded.Keyboard, "Type on the page", { typing = !typing }, Modifier.testTag("browser.fullscreen.keyboard"))
                    FloatingIcon(Icons.Rounded.FullscreenExit, "Leave full screen", { fullscreen = false }, Modifier.testTag("browser.fullscreen.exit"))
                }
            }
            if (fullscreen && !showKeyboard && control != null)
                Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 16.dp)) { control() }
        }
    }
    clearing?.let { target -> GlassDialog("Clear ${target.host}'s data?", "Its cookies and saved data go from this browser profile, so you and the agents that share it are signed out there.", onDismiss = { clearing = null },
        confirm = DialogAction("Clear") { clearing = null; runCommand("Clearing…") { clearSite(target.id, target.url); call(Route("POST", "/v1/browser/reload"), ref("tabId", target.id), write = true); refresh++ } }) }
    if (controlling && tab != null) PageNotesView(notes, ws, tab, ::send, ::copy, ::paste, ::copyFromPage) { act(it) }
    session?.let { peer -> tab?.let { SiteQuestions(peer, it) } }
    if (help) GlassDialog("If $name can't open pages", browserHelp(name), onDismiss = { help = false },
        confirm = DialogAction("Got it", "browser.help.ok") { help = false }, tag = "browser.help")
}

/** The host gives bots their browser tools. The app has no switch for it, so say what the host does instead. */
internal fun browserHelp(name: String) =
    "OpenBot on your computer gives $name its browser tools. This app can't switch them on or off.\n\n" +
        "An older chat can keep the tools it started with. Start a new task with $name, then ask again.\n\n" +
        "In a room, the room's settings on the computer can turn the browser off or limit it to one bot.\n\n" +
        "You can always open a page here yourself. $name can then use that tab."

/** The one line under the title. Whoever or whatever has the page comes before its address. */
internal fun browserStatus(name: String, online: Boolean, doing: String?, tab: BrowserTab?, controlling: Boolean, inUse: Boolean,
    asked: Boolean, previewOnly: Boolean, shown: Boolean): String = when {
    !online -> "Offline"
    doing != null -> doing
    tab == null -> "No page open"
    controlling -> listOfNotNull("You're in control", tab.host).joinToString(" · ")
    inUse -> "Someone else is in control"
    asked -> "$name needs you"
    !shown -> "Connecting…"
    previewOnly -> listOfNotNull("Still pictures", tab.host).joinToString(" · ")
    else -> listOfNotNull("View only", tab.host).joinToString(" · ")
}

private suspend fun IntegrationSession.browserPicture(id: String): BrowserPage {
    val data = call(Route("POST", "/v1/browser/preview"), ref("tabId", id)).obj().string("dataUrl")
    return withContext(Dispatchers.Default) {
        val match = Regex("^data:image/(?:webp|png|jpeg);base64,").find(data)
        if (match == null || data.length > 2_800_000) malformed()
        val image = decodeBrowserBitmap(Base64.decode(data.substring(match.range.last + 1), Base64.DEFAULT)) ?: malformed()
        BrowserPage(image, image.width, image.height)
    }
}

@Composable
private fun BrowserBar(tab: BrowserTab?, address: String, status: String, controlling: Boolean, live: Boolean, editing: Boolean, onEdit: (Boolean) -> Unit,
    onGo: (String) -> Unit, onBack: () -> Unit, busy: Boolean, onReload: () -> Unit, menu: MutableList<MenuEntry>.() -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val menus = LocalMenus.current
    val haze = LocalHaze.current
    var menuAt by remember { mutableStateOf(Rect.Zero) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 6.dp).glass(RoundedCornerShape(28.dp)).padding(6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        BarIcon(Icons.AutoMirrored.Rounded.ArrowBack, if (editing) "Stop editing the address" else "Leave the browser", onBack, Modifier.testTag("browser.back"))
        Spacer(Modifier.width(4.dp))
        Box(Modifier.weight(1f)) {
            if (editing) AddressField(address, onOpen = onGo)
            else Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .clickable(role = Role.Button, onClickLabel = "Search or type an address") { onEdit(true) }
                    .semantics { stateDescription = address.ifBlank { "No address" } }
                    .padding(horizontal = 8.dp, vertical = 4.dp).testTag("browser.addressbar"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (address.startsWith("https://")) Icons.Rounded.Lock else Icons.Rounded.Language, null, Modifier.size(16.dp), tint = ink.copy(alpha = 0.6f))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(tab?.label ?: "Search or type an address", style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("browser.title"))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(7.dp).background(when {
                            controlling -> Color(0xFF34C759)
                            live -> ink.copy(alpha = 0.6f)
                            else -> ink.copy(alpha = 0.3f)
                        }, CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text(status, style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.7f), maxLines = 1,
                            overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.testTag("browser.status"))
                    }
                }
            }
        }
        if (!editing) {
            if (busy) Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(Modifier.size(20.dp).testTag("browser.busy"), color = ink, strokeWidth = 2.dp) }
            else BarIcon(Icons.Rounded.Refresh, if (tab == null) "Look for open pages" else "Reload page", onReload, Modifier.testTag("browser.reload"))
            BarIcon(Icons.Rounded.MoreVert, "Browser menu", { menus.show(menuAt, buildList(menu), tag = "browser.menu.sheet", haze = haze) },
                Modifier.menuAnchor { menuAt = it }.testTag("browser.menu"))
        }
    }
}

@Composable
private fun BrowserTabs(tabs: List<BrowserTab>, selected: String?, enabled: Boolean, closable: (String) -> Boolean,
    onChoose: (String) -> Unit, onClose: (String) -> Unit, onNew: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val strip = rememberLazyListState()
    LaunchedEffect(selected, tabs.size) {
        val index = tabs.indexOfFirst { it.id == selected }
        if (index >= 0) strip.animateScrollToItem(index)
    }
    LazyRow(Modifier.fillMaxWidth().padding(bottom = 6.dp).testTag("browser.tabs"), state = strip, contentPadding = PaddingValues(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        items(tabs, key = { it.id }) { entry ->
            val active = entry.id == selected
            val ink = if (active) scheme.onSecondaryContainer else scheme.onSurface
            Row(
                Modifier.height(48.dp).widthIn(max = 220.dp).glass(RoundedCornerShape(18.dp), elevated = false).clip(RoundedCornerShape(18.dp))
                    .background(if (active) scheme.secondaryContainer.copy(alpha = 0.85f) else Color.Transparent)
                    .clickable(enabled = enabled, role = Role.Tab) { onChoose(entry.id) }
                    .semantics { this.selected = active }.padding(start = 10.dp).testTag("browser.tab"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(24.dp).background(ink.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
                    if (entry.loading) CircularProgressIndicator(Modifier.size(14.dp), color = ink, strokeWidth = 2.dp)
                    else entry.host?.firstOrNull()?.let { Text(it.uppercase(), style = MaterialTheme.typography.labelMedium, color = ink) }
                        ?: Icon(Icons.Rounded.Language, null, Modifier.size(14.dp), tint = ink)
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f, fill = false)) {
                    Text(entry.label, style = MaterialTheme.typography.labelLarge, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    entry.host?.takeIf { it != entry.label }?.let {
                        Text(it, style = MaterialTheme.typography.labelSmall, color = ink.copy(alpha = 0.7f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (closable(entry.id)) BarIcon(Icons.Rounded.Close, "Close ${entry.label}", { onClose(entry.id) }, enabled = enabled, tint = ink)
                else Spacer(Modifier.width(12.dp))
            }
        }
        item(key = "new") {
            FloatingIcon(Icons.Rounded.Add, "New tab", { if (enabled) onNew() }, Modifier.testTag("browser.newtab"))
        }
    }
}

/** What stands where the page would be. No [icon] means it is still working. */
@Composable
private fun BrowserCover(icon: ImageVector?, title: String, body: String? = null, action: String? = null, second: String? = null,
    onSecond: () -> Unit = {}, onAction: () -> Unit = {}) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.widthIn(max = 360.dp).glass(RoundedCornerShape(32.dp)).padding(horizontal = 28.dp, vertical = 24.dp).testTag("browser.cover"),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (icon == null) LoadingIndicator(Modifier.size(40.dp)) else Icon(icon, null, Modifier.size(36.dp), tint = scheme.onSurface)
        Text(title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurface, textAlign = TextAlign.Center)
        if (body != null) Text(body, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
        if (action != null) Button(onAction, Modifier.testTag("browser.cover.action")) { Text(action) }
        if (second != null) TextButton(onSecond, Modifier.testTag("browser.cover.help")) { Text(second) }
    }
}

@Composable
private fun BrowserProblem(text: String, enabled: Boolean, retry: (() -> Unit)?, dismiss: (() -> Unit)?) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp).glass(RoundedCornerShape(24.dp)).padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp)
        .testTag("browser.issue"), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f).padding(vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
            style = MaterialTheme.typography.bodyMedium, color = scheme.onSurface, maxLines = 6, overflow = TextOverflow.Ellipsis)
        if (retry != null) TextButton(retry, Modifier.testTag("browser.issue.retry"), enabled = enabled) { Text("Try again") }
        if (dismiss != null) BarIcon(Icons.Rounded.Close, "Dismiss", dismiss)
    }
}

/** Types straight onto the page. The field stays out of sight and is a password field, so the keyboard learns nothing from it. */
@Composable
private fun BrowserKeys(send: (List<JsonObject>) -> Unit, paste: () -> Unit, copy: () -> Unit, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val haptic = rememberHaptic()
    val ink = MaterialTheme.colorScheme.onSurface
    val sentinel = " "
    var value by remember { mutableStateOf(TextFieldValue(sentinel, TextRange(1))) }
    // A held key counts for the next key only, as on a phone's own keyboard.
    var held by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    @Composable
    fun Key(label: String, code: String, icon: ImageVector? = null) = Box(
        Modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).background(ink.copy(alpha = 0.08f))
            .clickable(role = Role.Button, onClickLabel = label) { haptic(Haptic.TAP); send(browserKey(code, modifiers = held)); held = 0 }
            .padding(horizontal = 12.dp).testTag("browser.key.${code.lowercase()}"),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Icon(icon, label, Modifier.size(20.dp), tint = ink) else Text(label, style = MaterialTheme.typography.labelLarge, color = ink)
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).glass(RoundedCornerShape(24.dp)).padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((label, bit) in listOf("Ctrl" to CONTROL, "Alt" to ALT, "Shift" to SHIFT, "⌘" to META)) FilterChip(held and bit != 0, { haptic(Haptic.TAP); held = held xor bit }, { Text(label) }, Modifier.height(48.dp))
            Key("Esc", "Escape")
            Key("Tab", "Tab", Icons.AutoMirrored.Rounded.KeyboardTab)
            Key("←", "ArrowLeft")
            Key("↑", "ArrowUp")
            Key("↓", "ArrowDown")
            Key("→", "ArrowRight")
            Key("Home", "Home")
            Key("End", "End")
            Key("PgUp", "PageUp")
            Key("PgDn", "PageDown")
            Key("Del", "Delete")
            TextButton(copy) { Text("Copy") }
            TextButton(paste) { Text("Paste") }
        }
        Spacer(Modifier.width(6.dp))
        Key("Delete backwards", "Backspace", Icons.AutoMirrored.Rounded.Backspace)
        Spacer(Modifier.width(6.dp))
        Key("Return", "Enter", Icons.AutoMirrored.Rounded.KeyboardReturn)
        BasicTextField(value, onValueChange = { next ->
            val edit = typedEdit(value.text, next.text, sentinel)
            repeat(edit.erased) { send(browserKey("Backspace")) }
            if (edit.typed.isNotEmpty() && held != 0) { send(browserKey(edit.typed.takeLast(1).lowercase(), true, held)); held = 0 }
            else if (edit.typed.isNotEmpty()) send(browserEdit("", edit.typed))
            value = if (edit.restart || next.composition == null && next.text.length > 64) TextFieldValue(sentinel, TextRange(1)) else next
        }, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Send, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSend = { send(browserKey("Enter")) }),
            modifier = Modifier.size(1.dp).focusRequester(focus).testTag("browser.typing"))
        BarIcon(Icons.Rounded.Close, "Stop typing", { keyboard?.hide(); onClose() }, Modifier.testTag("browser.typing.close"))
    }
}

private fun decodeBrowserBitmap(bytes: ByteArray): ImageBitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth !in 1..4096 || options.outHeight !in 1..4096) return null
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}
