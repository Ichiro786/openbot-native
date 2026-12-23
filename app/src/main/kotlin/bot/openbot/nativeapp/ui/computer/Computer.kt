package bot.openbot.nativeapp.ui.computer

import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.rounded.Download
import bot.openbot.nativeapp.ui.theme.tint
import android.app.Activity
import android.content.pm.ActivityInfo
import androidx.activity.compose.BackHandler
import androidx.lifecycle.viewModelScope
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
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
import androidx.compose.material.icons.rounded.AspectRatio
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ContentPaste
import androidx.compose.material.icons.rounded.Fullscreen
import androidx.compose.material.icons.rounded.FullscreenExit
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Monitor
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.Tab
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.BrowserSession
import bot.openbot.nativeapp.data.LiveStatus
import bot.openbot.nativeapp.data.LiveView
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.BrowserInput
import bot.openbot.nativeapp.protocol.Controller
import bot.openbot.nativeapp.protocol.START_PAGE
import bot.openbot.nativeapp.protocol.typedEdit
import bot.openbot.nativeapp.protocol.addressTarget
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.DialogField
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.LocalMenus
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.MenuAction
import bot.openbot.nativeapp.ui.common.MenuDivider
import bot.openbot.nativeapp.ui.common.MenuEntry
import bot.openbot.nativeapp.ui.common.MenuHeader
import bot.openbot.nativeapp.ui.common.menuAnchor
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.LocalHaze
import bot.openbot.nativeapp.ui.theme.LocalLiveBackdrop
import bot.openbot.nativeapp.ui.theme.glass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

/** src/mobile/PhoneBrowserTakeover.tsx opensBrowserTakeoverDirectly: whether the computer button goes straight to the bot's browser. */
fun ownsCloudDesktop(bot: Bot, vpsConfigured: Boolean): Boolean =
    bot.computer == "cloud" && (vpsConfigured || bot.vpsAlias != null)

fun opensBrowserDirectly(bot: Bot, cloudHome: Boolean, vpsConfigured: Boolean = false): Boolean {
    if (!bot.hasBrowser) return false
    val computer = bot.computer
    if (computer == "off") return false
    val ownScreen = computer == "vm" || ownsCloudDesktop(bot, vpsConfigured) || (cloudHome && computer != "browser")
    return !ownScreen
}

/**
 * The bot's browser, live, in the shape of the phone. Tap clicks, a double tap double-clicks, one finger scrolls (with
 * momentum), a long press holds the mouse button and drags, two fingers zoom and pan the view. The phone takes control
 * when it opens and hands it back on leaving, as the phone app does.
 */
@Composable
fun BrowserScreen(model: AppModel, botId: String, threadId: String?, onBack: () -> Unit, startUrl: String? = null, takeControl: Boolean = false) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return Loading(Modifier.fillMaxSize())
    val state by ws.state.collectAsStateWithLifecycle()
    val bot = state.bots.firstOrNull { it.id == botId }
    if (ws.isOpenBot) return OpenBotBrowser(ws, botId, bot?.name ?: "OpenBot", threadId, startUrl, takeControl, onBack)
    val scope = rememberCoroutineScope()
    val session = remember(ws, botId, startUrl) { BrowserSession(scope, ws, botId, threadId, startUrl) }
    val still = LocalOpenBot.current.reducedMotion
    val view by session.view.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    @Suppress("DEPRECATION") // LocalClipboard is suspend-only; these copies happen in click handlers.
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptic()
    val lifecycle = LocalLifecycleOwner.current.lifecycle

    DisposableEffect(session, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> session.start()
                Lifecycle.Event.ON_STOP -> session.stop(model.viewModelScope)
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); session.stop(model.viewModelScope) }
    }
    LaunchedEffect(session) { session.notices.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(session) {
        session.clipboard.collect { text ->
            clipboard.setText(AnnotatedString(text))
            snackbar.showSnackbar("Copied from the page")
        }
    }

    var typing by remember { mutableStateOf(false) }
    var fullscreen by rememberSaveable { mutableStateOf(false) }
    var landscape by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = typing || fullscreen) {
        if (typing) typing = false else fullscreen = false
    }
    Immersive(fullscreen)
    Landscape(landscape)
    val busy = bot != null && (bot.busy || bot.threadId in state.working)
    val name = bot?.name ?: "The bot"
    val density = LocalDensity.current
    var topPx by remember { mutableIntStateOf(0) }
    var bottomPx by remember { mutableIntStateOf(0) }
    val haze = remember { HazeState() }

    CompositionLocalProvider(LocalLiveBackdrop provides true, LocalHaze provides haze) {
        Box(Modifier.fillMaxSize().background(Color.Black).testTag("browser")) {
            Box(Modifier.fillMaxSize().hazeSource(haze)) {
                val top = with(density) { (if (fullscreen) 0 else topPx).toDp() }
                val bottom = with(density) { (if (fullscreen && !typing) 0 else bottomPx).toDp() }
                Screen(view, session, haptic, Modifier.padding(top = top, bottom = bottom))
            }
            StatusCover(view, name, retry = { session.start() }, Modifier.align(Alignment.Center), install = { session.installBrowser() })
            AnimatedVisibility(
                !fullscreen, Modifier.align(Alignment.TopCenter).onSizeChanged { topPx = it.height },
                enter = if (still) EnterTransition.None else slideInVertically { -it } + fadeIn(), exit = if (still) ExitTransition.None else slideOutVertically { -it } + fadeOut(),
            ) {
                TopBar(name, view, session, onBack = onBack, fullscreen = { fullscreen = true }, landscape = landscape, rotate = { landscape = !landscape })
            }
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { bottomPx = it.height }
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.ime)),
            ) {
                AnimatedVisibility(!fullscreen, enter = if (still) EnterTransition.None else slideInVertically { it } + fadeIn(), exit = if (still) ExitTransition.None else slideOutVertically { it } + fadeOut()) {
                    ControlBar(
                        view, busy,
                        paste = {
                            val text = clipboard.getText()?.text
                            if (text.isNullOrEmpty()) scope.launch { snackbar.showSnackbar("Nothing to paste on this phone") }
                            else if (session.inputs(BrowserInput.text(text))) {
                                haptic(Haptic.CONFIRM)
                                scope.launch { snackbar.showSnackbar("Pasted into the page") }
                            }
                        },
                        keyboard = { typing = !typing },
                        take = { haptic(Haptic.CONFIRM); session.take() },
                        handBack = { haptic(Haptic.CONFIRM); typing = false; session.handBack() },
                        stop = { bot?.let { b -> haptic(Haptic.REJECT); ws.act { it.interrupt(b.id, null, b.threadId) } } },
                    )
                }
                AnimatedVisibility(typing && view.controller == Controller.You, enter = if (still) EnterTransition.None else slideInVertically { it } + fadeIn(), exit = if (still) ExitTransition.None else slideOutVertically { it } + fadeOut()) {
                    KeyLine(session, onClose = { typing = false })
                }
            }
            AnimatedVisibility(fullscreen, Modifier.align(Alignment.TopEnd), enter = if (still) EnterTransition.None else fadeIn(), exit = if (still) ExitTransition.None else fadeOut()) {
                Row(Modifier.statusBarsPadding().padding(10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (view.controller == Controller.You) FloatingIcon(Icons.Rounded.Keyboard, "Type on the page", { typing = !typing }, Modifier.testTag("browser.fullscreen.keyboard"))
                    FloatingIcon(Icons.Rounded.FullscreenExit, "Leave full screen", { fullscreen = false }, Modifier.testTag("browser.fullscreen.exit"))
                }
            }
        }
    }

    view.dialog?.let { dialog ->
        var answer by remember(dialog) { mutableStateOf(dialog.defaultValue) }
        GlassDialog(
            title = when (dialog.type) { "confirm" -> "The page asks"; "prompt" -> "The page asks for an answer"; "beforeunload" -> "Leave this page?"; else -> "The page says" },
            onDismiss = {},
            dismissible = false,
            confirm = DialogAction("OK", "browser.dialog.ok") { session.input(BrowserInput.dialog(true, if (dialog.type == "prompt") answer else null)) },
            dismiss = if (dialog.type != "alert") DialogAction("Cancel", "browser.dialog.cancel") { session.input(BrowserInput.dialog(false, null)) } else null,
            tag = "browser.dialog",
        ) {
            Text(dialog.message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (dialog.type == "prompt") DialogField(answer, { answer = it }, "Your answer")
        }
    }
}

/** Hides the status and navigation bars while on; a swipe from the edge shows them for a moment. */
@Composable
internal fun Immersive(on: Boolean) {
    val view = LocalView.current
    DisposableEffect(on, view) {
        val window = (view.context as? Activity)?.window ?: return@DisposableEffect onDispose {}
        val bars = WindowCompat.getInsetsController(window, view)
        if (on) {
            bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            bars.hide(WindowInsetsCompat.Type.systemBars())
        } else bars.show(WindowInsetsCompat.Type.systemBars())
        onDispose { bars.show(WindowInsetsCompat.Type.systemBars()) }
    }
}

/** Turns the screen sideways while on, whatever the rotation lock says; after, the app follows the phone again. */
@Composable
internal fun Landscape(on: Boolean) {
    val activity = LocalView.current.context as? Activity ?: return
    DisposableEffect(on, activity) {
        if (on) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { if (on) activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }
    }
}

internal fun hostOf(url: String): String? =
    runCatching { java.net.URI(url.trim()).host }.getOrNull()?.removePrefix("www.")?.takeIf { it.isNotBlank() }

@Composable
private fun TopBar(name: String, view: LiveView, session: BrowserSession, onBack: () -> Unit, fullscreen: () -> Unit, landscape: Boolean, rotate: () -> Unit) {
    val tab = view.activeTab
    val url = view.address
    val host = hostOf(url)
    var editing by remember { mutableStateOf(false) }
    BackHandler(enabled = editing) { editing = false }
    val menus = LocalMenus.current
    var menuAt by remember { mutableStateOf(Rect.Zero) }
    val ink = MaterialTheme.colorScheme.onSurface
    Row(
        Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp)
            .glass(RoundedCornerShape(28.dp)).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BarIcon(Icons.AutoMirrored.Rounded.ArrowBack, if (editing) "Stop editing the address" else "Leave the browser", { if (editing) editing = false else onBack() }, Modifier.testTag("browser.back"))
        Spacer(Modifier.width(4.dp))
        Box(Modifier.weight(1f)) {
            if (editing) AddressField(url, onOpen = { typed ->
                editing = false
                addressTarget(typed)?.let { session.input(BrowserInput.navigate(it)) }
            }) else Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                    .clickable(role = Role.Button, onClickLabel = "Edit the address") { editing = true }
                    .semantics { stateDescription = url.ifBlank { "No address" } }
                    .padding(horizontal = 8.dp, vertical = 4.dp)
                    .testTag("browser.addressbar"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(if (url.startsWith("https://")) Icons.Rounded.Lock else Icons.Rounded.Language, null, Modifier.size(16.dp), tint = ink.copy(alpha = 0.6f))
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        tab?.takeIf { it.url == url }?.title?.takeIf { it.isNotBlank() } ?: host ?: "New tab",
                        style = MaterialTheme.typography.titleSmall, color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("browser.title"),
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val live = view.status == LiveStatus.Live && view.hasFrame
                        val dot = when {
                            !live -> ink.copy(alpha = 0.35f)
                            view.controller == Controller.You -> Color(0xFF34C759)
                            view.controller == Controller.Agent -> Color(0xFFFFB020)
                            else -> ink.copy(alpha = 0.5f)
                        }
                        Box(Modifier.size(7.dp).background(dot, CircleShape))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            statusText(view, name, host), style = MaterialTheme.typography.labelMedium, color = ink.copy(alpha = 0.7f),
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.testTag("browser.status"),
                        )
                    }
                }
            }
        }
        if (!editing) {
            BarIcon(Icons.Rounded.Fullscreen, "Full screen", fullscreen, Modifier.testTag("browser.fullscreen"))
            val haze = LocalHaze.current
            BarIcon(Icons.Rounded.MoreVert, "Browser menu", {
                menus.show(menuAt, browserMenu(view, session, landscape, rotate), tag = "browser.menu.sheet", haze = haze)
            }, Modifier.menuAnchor { menuAt = it }.testTag("browser.menu"))
        }
    }
}

private fun statusText(view: LiveView, name: String, host: String?): String = when {
    view.status != LiveStatus.Live -> statusLine(view.status)
    !view.hasFrame -> "Loading the page…"
    view.controller == Controller.You -> listOfNotNull("You're in control", host).joinToString(" · ")
    view.controller == Controller.Agent -> listOfNotNull("$name is driving", host).joinToString(" · ")
    view.controller == Controller.AnotherViewer -> "Someone else is in control"
    else -> host ?: "Live"
}

private fun browserMenu(view: LiveView, session: BrowserSession, landscape: Boolean, rotate: () -> Unit): List<MenuEntry> = buildList {
    val mine = view.controller == Controller.You
    add(MenuAction("Back", Icons.AutoMirrored.Rounded.ArrowBack, "browser.menu.back", enabled = mine) { session.input(BrowserInput.simple("back")) })
    add(MenuAction("Forward", Icons.AutoMirrored.Rounded.ArrowForward, "browser.menu.forward", enabled = mine) { session.input(BrowserInput.simple("forward")) })
    add(MenuAction("Reload", Icons.Rounded.Refresh, "browser.menu.reload", enabled = mine) { session.input(BrowserInput.simple("reload")) })
    add(MenuAction("New tab", Icons.Rounded.Add, "browser.menu.newtab", enabled = mine) { session.input(BrowserInput.newTab(START_PAGE)) })
    add(MenuAction("Copy the page's selection", Icons.Rounded.ContentCopy, "browser.menu.copy", enabled = mine) { session.input(BrowserInput.simple("copy")) })
    if (view.tabs.size > 1) {
        add(MenuDivider)
        add(MenuHeader("Tabs"))
        view.tabs.forEach { tab ->
            add(MenuAction(tab.title.ifBlank { hostOf(tab.url) ?: tab.url }.ifBlank { "New tab" }, Icons.Rounded.Tab, "browser.menu.tab", enabled = mine, selected = tab.active) {
                session.input(BrowserInput.tab("tab-select", tab.id))
            })
        }
        view.activeTab?.let { active ->
            add(MenuAction("Close this tab", Icons.Rounded.Close, "browser.menu.closetab", enabled = mine) { session.input(BrowserInput.tab("tab-close", active.id)) })
        }
    }
    add(MenuDivider)
    add(MenuAction("Fill the screen", Icons.Rounded.AspectRatio, "browser.menu.fill", selected = view.fill) { session.fill(!view.fill) })
    add(MenuAction("Landscape", Icons.Rounded.ScreenRotation, "browser.menu.landscape", selected = landscape, onClick = rotate))
    add(MenuDivider)
    add(MenuAction("Restart the browser", Icons.Rounded.RestartAlt, "browser.menu.restart", destructive = true) { session.input(BrowserInput.simple("restart")) })
}

@Composable
internal fun AddressField(url: String, onOpen: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val ink = MaterialTheme.colorScheme.onSurface
    var value by remember { mutableStateOf(TextFieldValue(url, TextRange(0, url.length))) }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BasicTextField(
        value, { value = it }, singleLine = true,
        textStyle = MaterialTheme.typography.bodyLarge.copy(color = ink),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go, autoCorrectEnabled = false),
        keyboardActions = KeyboardActions(onGo = { onOpen(value.text) }),
        decorationBox = { field ->
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(ink.copy(alpha = 0.08f)).padding(horizontal = 14.dp, vertical = 12.dp)) {
                if (value.text.isEmpty()) Text("Search or type an address", style = MaterialTheme.typography.bodyLarge, color = ink.copy(alpha = 0.5f))
                field()
            }
        },
        modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag("browser.address"),
    )
}

private fun statusLine(status: LiveStatus) = when (status) {
    LiveStatus.Connecting -> "Connecting…"
    LiveStatus.Starting -> "Starting the browser…"
    LiveStatus.Live -> "Live"
    is LiveStatus.Retrying -> "Reconnecting in ${status.inSeconds} s"
    LiveStatus.Asleep -> "The computer is asleep"
    is LiveStatus.Stopped -> "Disconnected"
    is LiveStatus.NeedsBrowser -> if (status.installing) "Installing the browser…" else "No browser yet"
}

internal fun pastSlop(down: Offset, current: Offset, slop: Float): Offset {
    val displacement = current - down
    val distance = displacement.getDistance()
    return if (distance <= slop) Offset.Zero else displacement * ((distance - slop) / distance)
}

/**
 * The page, fitted and zoomable; touches map back to page pixels before they leave the phone. Without control, touches
 * only move the view, and a tap says how to take control.
 */
@Composable
private fun Screen(view: LiveView, session: BrowserSession, haptic: (Int) -> Unit, modifier: Modifier) {
    var zoomPercent by remember { mutableIntStateOf(100) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    var tap by remember { mutableStateOf<Offset?>(null) }
    var clearTap by remember { mutableStateOf<Job?>(null) }
    var fling by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val drives by rememberUpdatedState(view.controller == Controller.You && view.status == LiveStatus.Live)
    val live = view.status == LiveStatus.Live
    BoxWithConstraints(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        val boxW = constraints.maxWidth.toFloat()
        val boxH = constraints.maxHeight.toFloat()
        val panelW = maxWidth.value.roundToInt()
        val panelH = maxHeight.value.roundToInt()
        LaunchedEffect(panelW, panelH) { session.fit(panelW, panelH) }
        val (pageW, pageH) = view.page
        val fit = minOf(boxW / pageW, boxH / pageH)
        val shownW = pageW * fit
        val shownH = pageH * fit
        val left = (boxW - shownW) / 2f
        val top = (boxH - shownH) / 2f
        val center = Offset(boxW / 2f, boxH / 2f)
        fun bounded(p: Offset, z: Float): Offset {
            val maxX = ((shownW * z - boxW) / 2f).coerceAtLeast(0f)
            val maxY = ((shownH * z - boxH) / 2f).coerceAtLeast(0f)
            return Offset(p.x.coerceIn(-maxX, maxX), p.y.coerceIn(-maxY, maxY))
        }
        LaunchedEffect(view.page, boxW, boxH) { pan = bounded(pan, zoom) }
        fun toPage(at: Offset): Offset {
            val unzoomed = (at - center - pan) / zoom + center
            return Offset(((unzoomed.x - left) / fit).coerceIn(0f, pageW.toFloat()), ((unzoomed.y - top) / fit).coerceIn(0f, pageH.toFloat()))
        }
        fun scrollPage(at: Offset, delta: Offset) {
            if (delta == Offset.Zero) return
            val p = toPage(at)
            session.input(BrowserInput.wheel(p.x, p.y, -delta.x / fit / zoom, -delta.y / fit / zoom))
        }
        /** Moves the zoomed view first; what the view can't absorb scrolls the page. */
        fun drag(at: Offset, delta: Offset) {
            val next = bounded(pan + delta, zoom)
            val rest = delta - (next - pan)
            pan = next
            if (drives) scrollPage(at, rest)
        }
        Box(
            Modifier.fillMaxSize()
                .pointerInput(session, view.page, boxW, boxH) {
                    var lastTapAt = 0L
                    var lastTap = Offset.Zero
                    val slop = viewConfiguration.touchSlop
                    val hold = viewConfiguration.longPressTimeoutMillis
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        fling?.cancel()
                        val tracker = VelocityTracker()
                        tracker.addPosition(down.uptimeMillis, down.position)
                        var scrolling = false
                        var pinched = false
                        var holding = false
                        var last = down.position
                        try {
                            while (true) {
                                val event = if (!scrolling && !pinched && !holding && drives) {
                                    withTimeoutOrNull(hold) { awaitPointerEvent() }
                                } else awaitPointerEvent()
                                if (event == null) {
                                    haptic(Haptic.LONG)
                                    val at = toPage(last)
                                    holding = session.inputs(listOf(BrowserInput.mouse("mouseMoved", at.x, at.y), BrowserInput.mouse("mousePressed", at.x, at.y)))
                                    if (!holding) return@awaitEachGesture
                                    continue
                                }
                                val pressed = event.changes.filter { it.pressed }
                                if (event.changes.any { it.isConsumed }) return@awaitEachGesture
                                if (pressed.isEmpty()) {
                                    val up = event.changes.singleOrNull { it.id == down.id && it.changedToUp() }
                                    if (!pinched && up == null) return@awaitEachGesture
                                    if (up != null) {
                                        last = up.position
                                        if (!scrolling && !holding && pastSlop(down.position, last, slop) != Offset.Zero) return@awaitEachGesture
                                    }
                                    break
                                }
                                if (pressed.size > 1 && !holding) {
                                    pinched = true
                                    val centroid = event.calculateCentroid(useCurrent = true)
                                    val nextZoom = (zoom * event.calculateZoom()).coerceIn(1f, 5f)
                                    val anchored = centroid - center - (centroid - center - pan) * (nextZoom / zoom)
                                    pan = bounded(anchored + event.calculatePan(), nextZoom)
                                    zoom = nextZoom
                                    event.changes.forEach { it.consume() }
                                    continue
                                }
                                val change = pressed.first()
                                val delta = if (scrolling) change.positionChange() else pastSlop(down.position, change.position, slop)
                                tracker.addPosition(change.uptimeMillis, change.position)
                                if (holding) {
                                    val at = toPage(change.position)
                                    session.input(BrowserInput.drag(at.x, at.y))
                                    change.consume()
                                } else if (!pinched && (scrolling || delta != Offset.Zero)) {
                                    scrolling = true
                                    drag(change.position, delta)
                                    change.consume()
                                }
                                last = change.position
                            }
                        } finally {
                            if (holding) {
                                val at = toPage(last)
                                session.input(BrowserInput.mouse("mouseReleased", at.x, at.y))
                            } else if (pinched) {
                                if (zoom < 1.04f) { zoom = 1f; pan = Offset.Zero }
                                zoomPercent = (zoom * 100).roundToInt()
                            }
                        }
                        when {
                            holding || pinched -> Unit
                            scrolling -> if (drives) {
                                val velocity = tracker.calculateVelocity()
                                var vx = velocity.x
                                var vy = velocity.y
                                if (hypot(vx, vy) > 600f) fling = scope.launch {
                                    var then = withFrameNanos { it }
                                    while (isActive && hypot(vx, vy) > 80f) {
                                        val now = withFrameNanos { it }
                                        val dt = (now - then) / 1e9f
                                        then = now
                                        scrollPage(last, Offset(vx * dt, vy * dt))
                                        val decay = exp(-3.2f * dt)
                                        vx *= decay
                                        vy *= decay
                                    }
                                }
                            }
                            else -> {
                                val at = toPage(last)
                                val now = System.currentTimeMillis()
                                val double = now - lastTapAt < 400 && (last - lastTap).getDistance() < 16.dp.toPx()
                                val clicks = if (double) 2 else 1
                                if (session.inputs(listOf(
                                        BrowserInput.mouse("mouseMoved", at.x, at.y),
                                        BrowserInput.mouse("mousePressed", at.x, at.y, clicks),
                                        BrowserInput.mouse("mouseReleased", at.x, at.y, clicks),
                                    ))) {
                                    haptic(Haptic.TAP)
                                    tap = last
                                    clearTap?.cancel()
                                    clearTap = scope.launch { kotlinx.coroutines.delay(220); tap = null }
                                    lastTapAt = if (double) 0L else now
                                    lastTap = last
                                }
                            }
                        }
                    }
                }
                .testTag("browser.screen"),
        ) {
            BrowserFrame(session, Modifier.fillMaxSize().graphicsLayer {
                scaleX = zoom; scaleY = zoom; translationX = pan.x; translationY = pan.y
                alpha = if (live) 1f else 0.4f
            })
            tap?.let { point ->
                Canvas(Modifier.fillMaxSize()) {
                    drawCircle(Color.Black.copy(alpha = 0.6f), 14.dp.toPx(), point, style = Stroke(4.dp.toPx()))
                    drawCircle(Color.White, 14.dp.toPx(), point, style = Stroke(2.dp.toPx()))
                }
            }
        }
        if (zoomPercent > 100) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)) {
            Text(
                "$zoomPercent% · tap to fit", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.glass(CircleShape).clickable(role = Role.Button) { zoom = 1f; pan = Offset.Zero; zoomPercent = 100 }
                    .padding(horizontal = 16.dp, vertical = 8.dp).testTag("browser.zoom"),
            )
        }
    }
}

@Composable
private fun BrowserFrame(session: BrowserSession, modifier: Modifier) {
    val frame by session.frame.collectAsStateWithLifecycle()
    frame?.let { Image(it, "The page in the bot's browser", modifier, contentScale = ContentScale.Fit) }
}

@Composable
private fun StatusCover(view: LiveView, name: String, retry: () -> Unit, modifier: Modifier, install: () -> Unit = {}) {
    val status = view.status
    val still = LocalOpenBot.current.reducedMotion
    val shown = !view.hasFrame || status !is LiveStatus.Live && status !is LiveStatus.Connecting && status !is LiveStatus.Starting
    AnimatedVisibility(shown, modifier, enter = if (still) EnterTransition.None else fadeIn(), exit = if (still) ExitTransition.None else fadeOut()) {
        Column(
            Modifier.padding(24.dp).glass(RoundedCornerShape(32.dp)).padding(horizontal = 28.dp, vertical = 24.dp).testTag("browser.cover"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val ink = MaterialTheme.colorScheme.onSurface
            val statusContent: @Composable (LiveStatus) -> Unit = { current ->
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    when (current) {
                        LiveStatus.Connecting, LiveStatus.Starting, LiveStatus.Live, is LiveStatus.Retrying -> CircularProgressIndicator(color = MaterialTheme.colorScheme.primary, strokeWidth = 3.dp, modifier = Modifier.size(36.dp))
                        is LiveStatus.NeedsBrowser -> if (current.installing) LinearProgressIndicator(Modifier.width(180.dp).testTag("browser.installing"))
                            else Icon(Icons.Rounded.Download, null, tint = ink, modifier = Modifier.size(36.dp))
                        else -> Icon(Icons.Rounded.LinkOff, null, tint = ink, modifier = Modifier.size(36.dp))
                    }
                    Text(
                        when (current) {
                            LiveStatus.Connecting -> "Connecting to $name's browser…"
                            LiveStatus.Live -> "Waiting for the page…"
                            LiveStatus.Starting -> "Starting $name's browser…"
                            is LiveStatus.Retrying -> "${current.reason?.trimEnd('.') ?: "Lost the connection"}. Trying again in ${current.inSeconds} s"
                            LiveStatus.Asleep -> "The computer is asleep. Wake it, then try again."
                            is LiveStatus.Stopped -> current.reason
                            is LiveStatus.NeedsBrowser -> when {
                                current.installing -> "Installing on $name’s computer. You can return to chat while it finishes."
                                current.error != null -> "The install didn't finish: ${current.error.trimEnd('.')}."
                                !current.installable -> current.reason ?: "This computer can't install the browser by itself."
                                else -> "$name's computer has no browser yet."
                            }
                        },
                        style = MaterialTheme.typography.bodyLarge, color = ink,
                    )
                    if (current is LiveStatus.Stopped || current == LiveStatus.Asleep) Button(onClick = retry, Modifier.testTag("browser.retry")) { Text("Try again") }
                    if (current is LiveStatus.NeedsBrowser && !current.installing && current.installable) Button(onClick = install, Modifier.testTag("browser.install")) {
                        Text(if (current.error != null) "Try the install again" else "Install browser")
                    }
                }
            }
            if (still) statusContent(status)
            else AnimatedContent(status, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "status") { statusContent(it) }
        }
    }
}

@Composable
private fun ControlBar(view: LiveView, busy: Boolean, paste: () -> Unit, keyboard: () -> Unit, take: () -> Unit, handBack: () -> Unit, stop: () -> Unit) {
    val live = view.status == LiveStatus.Live
    val mine = view.controller == Controller.You
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp).glass(RoundedCornerShape(30.dp)).padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        BarIcon(Icons.Rounded.ContentPaste, "Paste from this phone", paste, Modifier.testTag("browser.paste"), enabled = live && mine)
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Pill(
                when { mine -> "Hand back"; view.controller == Controller.AnotherViewer -> "In use elsewhere"; else -> "Take control" },
                enabled = live && view.controller != Controller.AnotherViewer,
                strong = !mine,
                onClick = if (mine) handBack else take,
                modifier = Modifier.testTag("browser.control"),
            )
        }
        if (busy) BarIcon(Icons.Rounded.Stop, "Stop the bot", stop, Modifier.testTag("browser.stop"), tint = MaterialTheme.colorScheme.error)
        BarIcon(Icons.Rounded.Keyboard, "Type on the page", keyboard, Modifier.testTag("browser.keyboard"), enabled = live && mine)
    }
}

/** What the person types, sent as it is typed: letters as text, the delete and return keys as keys, and a row of the keys a phone keyboard lacks. */
@Composable
private fun KeyLine(session: BrowserSession, onClose: () -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    val sentinel = " "
    var value by remember { mutableStateOf(TextFieldValue(sentinel, TextRange(1))) }
    LaunchedEffect(Unit) { focus.requestFocus(); keyboard?.show() }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp).glass(RoundedCornerShape(24.dp)).padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            KeyChip("Esc", null, "Escape", BrowserInput.Key.Escape, session)
            KeyChip(null, Icons.AutoMirrored.Rounded.KeyboardTab, "Tab", BrowserInput.Key.Tab, session)
            KeyChip("←", null, "Left", BrowserInput.Key.Left, session)
            KeyChip(null, Icons.Rounded.KeyboardArrowUp, "Up", BrowserInput.Key.Up, session)
            KeyChip(null, Icons.Rounded.KeyboardArrowDown, "Down", BrowserInput.Key.Down, session)
            KeyChip("→", null, "Right", BrowserInput.Key.Right, session)
        }
        Spacer(Modifier.width(6.dp))
        KeyChip(null, Icons.AutoMirrored.Rounded.Backspace, "Delete backwards", BrowserInput.Key.Backspace, session)
        Spacer(Modifier.width(6.dp))
        KeyChip(null, Icons.AutoMirrored.Rounded.KeyboardReturn, "Return", BrowserInput.Key.Enter, session)
        BasicTextField(
            value,
            onValueChange = { next ->
                val edit = typedEdit(value.text, next.text, sentinel)
                repeat(edit.erased) { session.inputs(BrowserInput.key(BrowserInput.Key.Backspace)) }
                edit.typed.split('\n').forEachIndexed { index, part ->
                    if (index > 0) session.inputs(BrowserInput.key(BrowserInput.Key.Enter))
                    if (part.isNotEmpty()) session.inputs(BrowserInput.text(part))
                }
                value = if (edit.restart || (next.composition == null && next.text.length > 64)) TextFieldValue(sentinel, TextRange(1)) else next
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false),
            keyboardActions = KeyboardActions(onSend = { session.inputs(BrowserInput.key(BrowserInput.Key.Enter)) }),
            modifier = Modifier.size(1.dp).focusRequester(focus).testTag("browser.typing"),
        )
        BarIcon(Icons.Rounded.Close, "Stop typing", { keyboard?.hide(); onClose() }, Modifier.testTag("browser.typing.close"))
    }
}

@Composable
private fun KeyChip(label: String?, icon: ImageVector?, description: String, key: BrowserInput.Key, session: BrowserSession) {
    val ink = MaterialTheme.colorScheme.onSurface
    val haptic = rememberHaptic()
    Box(
        Modifier.height(48.dp).clip(RoundedCornerShape(12.dp)).background(ink.copy(alpha = 0.08f))
            .clickable(role = Role.Button, onClickLabel = description) { haptic(Haptic.TAP); session.inputs(BrowserInput.key(key)) }
            .padding(horizontal = 12.dp)
            .testTag("browser.key.${key.name.lowercase()}"),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Icon(icon, description, Modifier.size(20.dp), tint = ink)
        else Text(label.orEmpty(), style = MaterialTheme.typography.labelLarge, color = ink)
    }
}

@Composable
internal fun BarIcon(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, tint: Color = MaterialTheme.colorScheme.onSurface) {
    Box(
        modifier.size(48.dp).clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = onClick)
            .graphicsLayer { alpha = if (enabled) 1f else 0.38f },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = tint, modifier = Modifier.size(22.dp)) }
}

@Composable
internal fun FloatingIcon(icon: ImageVector, label: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(48.dp).glass(CircleShape).clickable(role = Role.Button, onClickLabel = label, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, label, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp)) }
}

@Composable
internal fun Pill(label: String, enabled: Boolean, strong: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier.height(46.dp).clip(CircleShape).background(if (strong) scheme.primary else scheme.onSurface.copy(alpha = 0.10f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .padding(horizontal = 22.dp),
        contentAlignment = Alignment.Center,
    ) { Text(label, style = MaterialTheme.typography.titleSmall, color = if (strong) scheme.onPrimary else scheme.onSurface) }
}

/** For a bot whose computer has its own screen (a VM, or a Cloud's own desktop): what it is, and its browser when it has one. */
@Composable
fun ComputerSheet(bot: Bot, cloudHome: Boolean, onDismiss: () -> Unit, watchBrowser: () -> Unit, watchDesktop: () -> Unit) {
    GlassSheet(onDismiss, tag = "computer.sheet") { sheet ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                PixelSprite(bot.body, BotColors.of(bot.tint), Modifier.size(36.dp))
                Spacer(Modifier.width(12.dp))
                Column {
                    Text("${bot.name}'s computer", style = MaterialTheme.typography.titleLarge)
                    Text(
                        when {
                            bot.computer == "off" -> "Its computer is switched off"
                            bot.computer == "vm" -> "Works on its own virtual computer"
                            bot.computer == "cloud" -> "Works on its own NAS or server desktop"
                            cloudHome -> "Works on this Cloud's own screen"
                            else -> "Works on this computer"
                        },
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (bot.computer != "off") Button(onClick = { sheet.close(watchDesktop) }, Modifier.fillMaxWidth().height(52.dp).testTag("computer.desktop")) {
                Icon(Icons.Rounded.Monitor, null)
                Spacer(Modifier.width(8.dp))
                Text("Watch desktop screen")
            }
            if (bot.hasBrowser) Button(onClick = { sheet.close(watchBrowser) }, Modifier.fillMaxWidth().height(52.dp).testTag("computer.browser")) {
                Icon(Icons.Rounded.Language, null)
                Spacer(Modifier.width(8.dp))
                Text("Watch its browser")
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
