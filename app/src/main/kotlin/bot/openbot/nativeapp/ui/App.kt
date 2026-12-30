package bot.openbot.nativeapp.ui

import bot.openbot.nativeapp.platform.PanelDialog
import bot.openbot.nativeapp.platform.panels
import bot.openbot.nativeapp.platform.widgets
import io.github.ichiro786.openbotnative.data.openbot.Panel
import io.github.ichiro786.openbotnative.data.openbot.resolveTarget
import io.github.ichiro786.openbotnative.data.openbot.route
import androidx.compose.runtime.saveable.rememberSaveable
import kotlinx.coroutines.flow.first
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import bot.openbot.nativeapp.ui.theme.Backdrop
import bot.openbot.nativeapp.ui.theme.LocalBackdrop
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import androidx.compose.animation.SharedTransitionLayout
import bot.openbot.nativeapp.ui.common.LocalScreenScope
import bot.openbot.nativeapp.ui.common.LocalSharedScope
import bot.openbot.nativeapp.ui.common.ScreenMotion
import bot.openbot.nativeapp.ui.common.LocalRowAnchors
import bot.openbot.nativeapp.ui.common.RowAnchors
import bot.openbot.nativeapp.ui.common.backLayer
import bot.openbot.nativeapp.ui.common.backProgress
import bot.openbot.nativeapp.ui.common.BackMotion
import bot.openbot.nativeapp.ui.common.LocalFloatingReveal
import bot.openbot.nativeapp.ui.common.ShownInFull
import bot.openbot.nativeapp.ui.common.chatBoundsKey
import bot.openbot.nativeapp.ui.common.containerBackLayer
import bot.openbot.nativeapp.ui.common.previousLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.background
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import bot.openbot.nativeapp.ui.common.homeToChat
import bot.openbot.nativeapp.ui.computer.BrowserScreen
import bot.openbot.nativeapp.ui.computer.DesktopViewerScreen
import bot.openbot.nativeapp.ui.common.LocalMenus
import bot.openbot.nativeapp.ui.common.MenuLayer
import bot.openbot.nativeapp.ui.common.Menus
import bot.openbot.nativeapp.ui.profile.AgentPage
import bot.openbot.nativeapp.ui.editors.EDITOR_ROUTE
import bot.openbot.nativeapp.ui.editors.EditorScreen
import bot.openbot.nativeapp.ui.editors.editorRoute

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.AlertDialog
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import bot.openbot.nativeapp.ui.common.LocalDetailMotion
import bot.openbot.nativeapp.ui.common.DetailMotion
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.platform.testTag
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.animation.AnimatedContentScope
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.NavOptionsBuilder
import androidx.navigation.NavType
import androidx.navigation.navArgument
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.OpenTarget
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.ui.chat.ArtifactWebScreen
import bot.openbot.nativeapp.ui.chat.ChatScreen
import bot.openbot.nativeapp.ui.settings.ArtifactsScreen
import bot.openbot.nativeapp.ui.home.HomeScreen
import bot.openbot.nativeapp.PairState
import bot.openbot.nativeapp.ui.pair.PairReview
import bot.openbot.nativeapp.ui.pair.CodeScreen
import bot.openbot.nativeapp.ui.pair.PairLanding
import bot.openbot.nativeapp.ui.pair.ScannerScreen
import bot.openbot.nativeapp.ui.profile.CreateBotScreen
import bot.openbot.nativeapp.ui.profile.ProfileScreen
import bot.openbot.nativeapp.ui.search.SearchScreen
import bot.openbot.nativeapp.ui.settings.AboutScreen
import bot.openbot.nativeapp.ui.settings.AccountScreen
import bot.openbot.nativeapp.ui.settings.AppearanceScreen
import bot.openbot.nativeapp.ui.settings.ConnectionLogScreen
import bot.openbot.nativeapp.ui.settings.InstaBoxScreen
import bot.openbot.nativeapp.ui.settings.PhonesScreen
import bot.openbot.nativeapp.ui.settings.PlacesScreen
import bot.openbot.nativeapp.ui.settings.ProviderScreen
import bot.openbot.nativeapp.ui.settings.ProvidersScreen
import bot.openbot.nativeapp.ui.settings.RoutinesScreen
import bot.openbot.nativeapp.ui.settings.McpServersScreen
import bot.openbot.nativeapp.ui.settings.PluginDetailScreen
import bot.openbot.nativeapp.ui.settings.PluginsScreen
import bot.openbot.nativeapp.ui.settings.SettingsScreen
import bot.openbot.nativeapp.ui.settings.AdvancedSettingsScreen
import bot.openbot.nativeapp.ui.settings.FeedbackScreen
import bot.openbot.nativeapp.ui.call.LiveCallScreen
import bot.openbot.nativeapp.ui.call.VoiceCallSettingsScreen
import bot.openbot.nativeapp.ui.settings.NotificationsInboxScreen
import bot.openbot.nativeapp.ui.settings.TemplatesScreen
import bot.openbot.nativeapp.ui.settings.UpdatesScreen
import bot.openbot.nativeapp.ui.settings.VaultScreen
import bot.openbot.nativeapp.ui.theme.OpenBotTheme

object Routes {
    const val PAIR = "pair"
    const val SCAN = "pair/scan"
    const val CODE = "pair/code"
    const val HOME = "home"
    const val SEARCH = "search"
    const val CHAT = "chat/{botId}?thread={thread}&message={message}"
    const val ROOM = "room/{roomId}?message={message}&thread={thread}"
    const val PROFILE = "profile/{botId}"
    const val CREATE = "create"
    const val SETTINGS = "settings"
    const val APPEARANCE = "settings/appearance"
    const val PLACES = "settings/places"
    const val ROUTINES = "settings/routines?bot={bot}"
    const val PHONES = "settings/phones"
    const val CONNECTORS = "settings/connectors"
    const val PHONE_APPS = "settings/connectors/phone"
    const val CHAT_APPS = "settings/connectors/chat/{botId}"
    const val ABOUT = "settings/about"
    const val ACCOUNT = "settings/account"
    const val INSTABOX = "settings/instabox/{placeId}"
    const val CONNECTION_LOG = "settings/connection-log"
    const val PROVIDERS = "settings/providers"
    const val PROVIDER = "settings/providers/{id}"
    const val PLUGINS = "settings/plugins"
    const val PLUGIN_DETAIL = "settings/plugins/{appId}"
    const val MCP_SERVERS = "settings/mcp"
    const val TEMPLATES = "settings/templates"
    const val INBOX = "settings/inbox"
    const val VAULT = "settings/vault"
    const val ADVANCED = "settings/advanced"
    const val FEEDBACK = "settings/feedback"
    const val UPDATES = "settings/updates"
    const val LIVE_CALL = "call/{botId}?thread={thread}"
    const val VOICE_CALLS = "settings/voice-calls"
    const val DESKTOP_VIEWER = "desktop?bot={bot}"
    const val BROWSER = "browser/{botId}?thread={thread}&url={url}&take={take}"
    const val AGENT = "agent/{botId}/{page}"
    const val ARTIFACTS = "settings/artifacts"
    const val ARTIFACT = "artifact?url={url}&title={title}"
    const val EDITORS = EDITOR_ROUTE
    fun editors(page: String = "editors", id: String = "", child: String = "") = editorRoute(page, id, child)

    private fun encode(value: String) = java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    fun templates(url: String) = "$TEMPLATES?url=${encode(url)}"
    fun artifact(url: String, title: String? = null) =
        "artifact?url=${encode(url)}" + (title?.takeIf { it.isNotBlank() }?.let { "&title=${encode(it)}" } ?: "")
    fun chat(botId: String, thread: String? = null, message: String? = null) =
        "chat/${encode(botId)}" + listOfNotNull(thread?.let { "thread=${encode(it)}" }, message?.let { "message=${encode(it)}" }).joinToString("&").let { if (it.isEmpty()) "" else "?$it" }
    fun room(roomId: String, message: String? = null, thread: String? = null): String {
        val query = listOfNotNull(message?.let { "message=${encode(it)}" }, thread?.let { "thread=${encode(it)}" })
        return "room/${encode(roomId)}" + if (query.isEmpty()) "" else query.joinToString("&", "?")
    }
    fun profile(botId: String) = "profile/${encode(botId)}"
    fun browser(botId: String, thread: String?, url: String? = null, take: Boolean = false): String {
        val params = listOfNotNull(
            thread?.let { "thread=${encode(it)}" },
            url?.takeIf { it.isNotBlank() }?.let { "url=${encode(it)}" },
            if (take) "take=true" else null,
        )
        return "browser/${encode(botId)}" + if (params.isEmpty()) "" else "?${params.joinToString("&")}"
    }
    fun agent(botId: String, page: String) = "agent/${encode(botId)}/${encode(page)}"
    fun instabox(placeId: String) = "settings/instabox/${encode(placeId)}"
    fun provider(id: String) = "settings/providers/${encode(id)}"
    fun chatApps(botId: String) = "settings/connectors/chat/${encode(botId)}"
    fun pluginDetail(appId: String) = "settings/plugins/${encode(appId)}"
    fun liveCall(botId: String, thread: String? = null) = "call/${encode(botId)}" + (thread?.let { "?thread=${encode(it)}" } ?: "")
    fun desktopViewer(botId: String? = null) = "desktop" + (botId?.let { "?bot=${encode(it)}" } ?: "")
    fun routines(botId: String? = null) = "settings/routines" + (botId?.let { "?bot=${encode(it)}" } ?: "")
}

@Composable
private fun VaultRecovery(model: AppModel) {
    var confirm by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(if (confirm) "Erase saved pairings?" else "Can’t open saved pairings") },
        text = { Text(if (confirm) "This removes all pairings, account credentials and voice keys from this phone. You’ll need to pair again."
            else "Unlock this phone and try again. Reset only if you can’t recover your pairings.") },
        confirmButton = {
            TextButton(onClick = { model.loadVault(reset = confirm) }) { Text(if (confirm) "Erase pairings" else "Try again") }
        },
        dismissButton = { TextButton(onClick = { confirm = !confirm }) { Text(if (confirm) "Cancel" else "Reset…") } },
    )
}

val LocalSnackbar = staticCompositionLocalOf { SnackbarHostState() }
val LocalModel = staticCompositionLocalOf<AppModel> { error("no model") }

@Composable
fun AppRoot(model: AppModel) {
    val appearance by model.appearance.collectAsStateWithLifecycle()
    val places by model.places.collectAsStateWithLifecycle()
    val settled = appearance ?: return
    val unavailable by model.vaultUnavailable.collectAsStateWithLifecycle()
    if (unavailable) {
        OpenBotTheme(settled) { VaultRecovery(model) }
        return
    }
    val vault = places ?: return
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val id = workspace?.takeIf { it.isOpenBot }?.saved?.place?.id
    val custom = androidx.compose.runtime.key(id) {
        if (id == null) bot.openbot.nativeapp.data.Customization()
        else remember(id) { model.settings.customization(id) }
            .collectAsStateWithLifecycle(bot.openbot.nativeapp.data.Customization()).value
    }
    OpenBotTheme(settled, custom) {
        val snackbar = remember { SnackbarHostState() }
        val menus = remember { Menus() }
        val backdrop = remember { Backdrop() }
        val appContext = androidx.compose.ui.platform.LocalContext.current
        val budget = remember { bot.openbot.nativeapp.ui.theme.GlassBudget.of(appContext) }
        val nav = rememberNavController()
        CompositionLocalProvider(bot.openbot.nativeapp.ui.chat.LocalDashboardPage provides { page -> nav.navigate(Routes.editors("dashboard", page)) }, LocalSnackbar provides snackbar, LocalModel provides model, LocalMenus provides menus, LocalBackdrop provides backdrop, bot.openbot.nativeapp.ui.theme.LocalGlassBudget provides budget) {
            // Test tags double as resource ids, so UiAutomator (the Macrobenchmark) can find rows and the transcript.
            Surface(Modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag("app"), color = MaterialTheme.colorScheme.background, contentColor = MaterialTheme.colorScheme.onBackground) {
            Box(Modifier.fillMaxSize()) {
                Box(if (menus.open == null || menus.open?.tag == bot.openbot.nativeapp.ui.chat.ComposerTags.PICKER) Modifier.fillMaxSize() else Modifier.fillMaxSize().clearAndSetSemantics {}) {
                    val start = rememberSaveable { if (vault.places.isEmpty()) Routes.PAIR else Routes.HOME }
                    GuardedGraph(nav, model, settled, start)
                }
                SnackbarHost(snackbar, Modifier.align(androidx.compose.ui.Alignment.BottomCenter))
                bot.openbot.nativeapp.ui.settings.PreparedMessagePrompt(model)
                MenuLayer(menus)
            }
            }
            Errors(model, snackbar)
            OpenLinks(model, nav)
            Warmup(model)
        }
    }
}

/**
 * Work the first chat open would otherwise do on the main thread, done on a background thread instead (ChatWarmup):
 * after the first frame, every font weight the UI draws is loaded once (each is a variable-font instance, made on first
 * use), and each time the workspace's chats change the likely-next chats' timelines and reply shapes are built.
 */
@Composable
private fun Warmup(model: AppModel) {
    val resolver = androidx.compose.ui.platform.LocalFontFamilyResolver.current
    LaunchedEffect(resolver) {
        androidx.compose.runtime.withFrameNanos { }
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            bot.openbot.nativeapp.ui.theme.OpenBotType.weights.forEach { (family, weight) ->
                runCatching { resolver.resolve(family, androidx.compose.ui.text.font.FontWeight(weight)) }
            }
        }
    }
    val workspace by model.workspace.collectAsStateWithLifecycle()
    LaunchedEffect(workspace) {
        val ws = workspace ?: return@LaunchedEffect
        // Let the first frame through before competing with startup for CPU.
        androidx.compose.runtime.withFrameNanos { }
        var warmed = false
        ws.state.filter { it.loaded }.collectLatest { s ->
            if (warmed) kotlinx.coroutines.delay(120)
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { bot.openbot.nativeapp.ui.chat.ChatWarmup.prewarm(s) }
            warmed = true
        }
    }
}

@Composable
private fun Errors(model: AppModel, snackbar: SnackbarHostState) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    LaunchedEffect(workspace) {
        workspace?.errors?.collect { snackbar.showSnackbar(it) }
    }
    LaunchedEffect(Unit) {
        model.problems.collect { snackbar.showSnackbar(it) }
    }
}

@Composable
private fun OpenLinks(model: AppModel, nav: NavHostController) {
    val pair by model.pair.collectAsStateWithLifecycle()
    val places by model.places.collectAsStateWithLifecycle()
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val prompt by model.linkPrompt.collectAsStateWithLifecycle()
    (pair as? PairState.Review)?.let { review ->
        CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            PairReview(model, review, places?.places.orEmpty())
        }
    }
    val invite by model.invite.collectAsStateWithLifecycle()
    invite?.let { link -> bot.openbot.nativeapp.ui.pair.EmailSheet(model, link) { model.invite.value = null } }
    prompt?.let { pending ->
        val dismiss = { model.linkPrompt.value = null }
        val online = if (pending.slack) workspace?.state?.collectAsStateWithLifecycle()?.value?.link is bot.openbot.nativeapp.data.Link.Online else true
        GlassDialog(
            if (pending.slack) "Connect Slack?" else "Continue with this link?",
            if (pending.slack) "Only continue if you started Slack setup on ${workspace?.saved?.shown ?: "this workspace"}."
            else "This link can sign you in. Only continue if you requested it.",
            dismiss,
            DialogAction("Continue", enabled = online) {
                dismiss()
                pending.accept(workspace)
                if (!pending.slack) nav.navigate(Routes.ACCOUNT) { launchSingleTop = true }
            },
            DialogAction("Cancel", onClick = dismiss),
        )
    }
    var selected by remember(workspace) { mutableStateOf<Panel?>(null) }
    fun openThread(thread: String) {
        val id = thread.substringAfter(':')
        nav.navigate(if (thread.startsWith("CHANNEL:")) Routes.room(id) else Routes.chat(id)) { launchSingleTop = true }
    }
    selected?.let { panel ->
        val state by panels.collectAsStateWithLifecycle()
        state?.takeIf { it.scope == workspace?.saved?.place?.id }?.let { snapshot ->
            PanelDialog(panel, snapshot, { selected = null }) { tile ->
                selected = null
                route(snapshot.scope, model.workspace.value?.saved?.place?.id, tile.thread)?.let(::openThread)
            }
        }
    }
    val empty = places?.places?.isEmpty() == true
    var hadPlaces by rememberSaveable { mutableStateOf(!empty) }
    LaunchedEffect(empty) {
        if (empty && hadPlaces) nav.navigate(Routes.PAIR) { popUpTo(0) }
        hadPlaces = !empty
    }
    var attempted by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(workspace) {
        val ws = workspace ?: return@LaunchedEffect
        if (attempted) return@LaunchedEffect
        attempted = true
        if (!model.settings.phase3.first().restoreLastChat) return@LaunchedEffect
        val target = model.settings.lastChat(ws.saved.place.id) ?: return@LaunchedEffect
        val home = nav.currentBackStackEntry ?: return@LaunchedEffect
        if (home.destination.route != Routes.HOME) return@LaunchedEffect
        val snapshot = ws.state.first { it.loaded }
        if (nav.currentBackStackEntry != home || model.shared.value != null || model.open.replayCache.isNotEmpty()) return@LaunchedEffect
        val id = target.substringAfter(':')
        when {
            target.startsWith("bot:") && snapshot.bots.any { it.id == id && !it.hidden } -> nav.navigate(Routes.chat(id))
            target.startsWith("room:") && snapshot.rooms.any { it.id == id } -> nav.navigate(Routes.room(id))
        }
    }
    LaunchedEffect(places?.places, pair, workspace) {
        if (!pair.editing) return@LaunchedEffect
        model.open.collectLatest { incoming ->
            if (places?.places.isNullOrEmpty()) return@collectLatest
            val ws = workspace ?: return@collectLatest
            if (!ws.isOpenBot && (incoming.panelTarget != null || incoming.installUrl?.let {
                    io.github.ichiro786.openbotnative.data.openbot.templateLink(it)
                } != null)) {
                model.unavailableLink()
                return@collectLatest
            }
            val env = incoming.environmentId
            if (env != null && env != ws.saved.place.environmentId) {
                val saved = places?.places?.firstOrNull { it.place.environmentId == env }
                if (saved == null) model.unavailableLink() else {
                    nav.navigate(Routes.HOME) { popUpTo(0) }
                    model.switchTo(saved.place.id)
                }
                return@collectLatest
            }
            incoming.panelTarget?.let { target ->
                selected = null
                val panel = Panel.entries.find { it.name == target }
                val scope = ws.saved.place.id
                val state = panels.first { it?.scope == scope && (panel != null || it.view != null) }
                if (panel != null) selected = panel
                else {
                    val thread = state?.view?.resolveTarget(scope, target)
                    if (thread == null || route(env, model.workspace.value?.saved?.place?.id, thread) == null) {
                        model.unavailableLink()
                        return@collectLatest
                    }
                    incoming.task?.let { model.openTask.value = thread to it }
                    openThread(thread)
                }
                model.opened()
                return@collectLatest
            }
            val target = if (env != null || (incoming.threadId != null && incoming.botId == null && incoming.roomId == null)) {
                // A cached snapshot can predate the thread. Wait for a live snapshot before giving up.
                val snapshot = ws.state.first { incoming.resolve(it) != null || it.link is bot.openbot.nativeapp.data.Link.Online }
                incoming.resolve(snapshot) ?: run {
                    model.unavailableLink()
                    return@collectLatest
                }
            } else incoming
            if (nav.currentDestination?.route?.startsWith("pair") == true) {
                nav.navigate(Routes.HOME) { popUpTo(0) }
            }
            when {
                target.pluginId != null -> nav.navigate(Routes.pluginDetail(target.pluginId)) { launchSingleTop = true }
                target.installUrl != null -> nav.navigate(Routes.templates(target.installUrl)) { launchSingleTop = true }
                target.openAccount -> nav.navigate(Routes.ACCOUNT) { launchSingleTop = true }
                target.botId != null -> nav.navigate(Routes.chat(target.botId, target.threadId)) { launchSingleTop = true }
                target.roomId != null -> nav.navigate(Routes.room(target.roomId)) { launchSingleTop = true }
            }
            model.opened()
        }
    }
    androidx.activity.compose.BackHandler(pair is PairState.Working || pair is PairState.Saving || pair is PairState.Done) {
        if (pair is PairState.Working) model.resetPairing(pair)
    }
    val haptic = bot.openbot.nativeapp.ui.common.rememberHaptic()
    LaunchedEffect(pair) {
        if (pair is PairState.Done) {
            haptic(bot.openbot.nativeapp.ui.common.Haptic.CONFIRM)
            kotlinx.coroutines.delay(450)
            nav.navigate(Routes.HOME) { popUpTo(0) }
            model.resetPairing(PairState.Done)
        } else if (pair !is PairState.Idle && pair !is PairState.Review && nav.currentDestination?.route?.startsWith("pair") != true) {
            nav.navigate(Routes.PAIR)
        }
    }
}

internal enum class ChatBack { Ignore, Pop, Home }

internal fun chatBack(front: Boolean, hasPrevious: Boolean) = when {
    !front -> ChatBack.Ignore
    hasPrevious -> ChatBack.Pop
    else -> ChatBack.Home
}

internal fun backRowKey(from: String?, to: String?, botId: String?, roomId: String?): String? =
    if (to != Routes.HOME) null else when (from) {
        Routes.CHAT -> botId?.let { chatBoundsKey(it, null) }
        Routes.ROOM -> roomId?.let { chatBoundsKey(null, it) }
        else -> null
    }

internal fun interruptedChat(routes: List<String?>) = Routes.HOME in routes && routes.any(ScreenMotion::isChat)

@Composable
private fun GuardedGraph(nav: NavHostController, model: AppModel, appearance: Appearance, start: String) {
    val visible by nav.visibleEntries.collectAsStateWithLifecycle()
    val current by nav.currentBackStackEntryAsState()
    // Normal chat-over-Home back belongs to NavHost so the approved predictive shrink can seek
    // with the finger. Guard only the two unsafe cases: chat is the root entry (back would exit
    // the app), or chat is still visible while closing over Home (another back would leave Home).
    val chatIsRoot = ScreenMotion.isChat(current?.destination?.route) && nav.previousBackStackEntry == null
    val chatClosing = !ScreenMotion.isChat(current?.destination?.route) &&
        visible.any { ScreenMotion.isChat(it.destination.route) }
    androidx.activity.compose.BackHandler(enabled = chatIsRoot || chatClosing) {
        if (chatIsRoot) current?.let { ScreenNav(nav, it).popBackStack() }
        // While closing, swallow back until Home is settled; do not pop past it.
    }

    // A paused seek can leave the shared overlay between entries (ghost chat over Home).
    // On resume, settle to the committed destination instead of remounting NavHost, which
    // would nest shared-element overlays. Never interrupt a finger-held gesture in foreground.
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner, nav) {
        var interrupted = false
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            val moving = interruptedChat(nav.visibleEntries.value.map { it.destination.route })
            when (event) {
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> interrupted = moving
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> {
                    if ((interrupted || moving) && nav.currentDestination?.route == Routes.HOME) {
                        nav.popBackStack(Routes.HOME, false)
                    }
                    interrupted = false
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    Graph(nav, model, appearance, start)
}

/**
 * The navigation one screen may do: only while that screen is the one in front. A second tap during a transition then
 * doesn't stack a second copy of a chat, and a second tap on a back arrow doesn't pop past the screen behind (which, from
 * a chat, popped the home too and left a blank screen). A back pressed while the screen is still coming in still works.
 */
private class ScreenNav(private val nav: NavHostController, private val entry: NavBackStackEntry) {
    private val front get() = nav.currentBackStackEntry?.id == entry.id
    fun navigate(route: String, builder: NavOptionsBuilder.() -> Unit = {}) { if (front) nav.navigate(route, builder) }
    fun openThread(model: AppModel, bot: String?, room: String?, thread: String?) {
        val snapshot = model.workspace.value?.state?.value ?: return
        val target = OpenTarget(bot, room, thread).resolve(snapshot) ?: return
        when {
            target.botId != null -> navigate(Routes.chat(target.botId, thread))
            target.roomId != null -> navigate(Routes.room(target.roomId, thread = thread))
        }
    }
    fun toolbarBack(home: Boolean) {
        if (front && home && nav.popBackStack(Routes.HOME, false)) return
        popBackStack()
    }
    fun popBackStack(): Boolean {
        if (!ScreenMotion.isChat(entry.destination.route)) return front && nav.popBackStack()
        return when (chatBack(front, previousBackStackEntry != null)) {
            ChatBack.Ignore -> false
            ChatBack.Pop -> nav.popBackStack()
            ChatBack.Home -> {
                nav.navigate(Routes.HOME) { popUpTo(entry.destination.id) { inclusive = true } }
                true
            }
        }
    }
    val previousBackStackEntry: NavBackStackEntry? get() = nav.previousBackStackEntry
}

@OptIn(androidx.compose.animation.ExperimentalSharedTransitionApi::class)
@Composable
private fun Graph(root: NavHostController, model: AppModel, appearance: Appearance, start: String) {
    val still = appearance.reducedMotion
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val anchors = remember(workspace) { RowAnchors() }
    var openingEntry by remember { mutableStateOf<String?>(null) }
    data class Pop(val from: String, val to: String, val rowKey: String?)
    var pop by remember { mutableStateOf<Pop?>(null) }
    fun closing(from: NavBackStackEntry, to: NavBackStackEntry): Pop {
        val key = backRowKey(from.destination.route, to.destination.route,
            from.arguments?.getString("botId"), from.arguments?.getString("roomId"))
        return Pop(from.id, to.id, key)
    }

    fun NavGraphBuilder.screen(
        route: String,
        arguments: List<NamedNavArgument> = emptyList(),
        content: @Composable AnimatedContentScope.(ScreenNav, NavBackStackEntry) -> Unit,
    ) = composable(route, arguments) { entry ->
        val pair = if (transition.currentState != transition.targetState) pop else null
        val outgoing = pair?.from == entry.id
        val incoming = pair?.to == entry.id
        val shared = LocalSharedScope.current
        // An interrupted shared opening already owns both surfaces. Let it reverse alone.
        val reversing = remember(pair) { pair?.rowKey != null && pair.from == openingEntry && shared?.isTransitionActive == true }
        val animateBack = (outgoing || incoming) && !reversing && !LocalOpenBot.current.reducedMotion
        var floating = ShownInFull
        val layer = if (animateBack) {
            val progress = backProgress(outgoing)
            val key = pair?.rowKey
            if (incoming && key != null) floating = { BackMotion.floating(progress().coerceIn(0f, 1f)) }
            when {
                incoming -> Modifier.previousLayer(progress)
                ScreenMotion.isChat(route) -> Modifier.containerBackLayer(progress, anchors, key)
                else -> Modifier.backLayer(progress)
            }
        } else Modifier
        // Measure below previousLayer so Home's parallax never enters the target.
        val measureRows = route == Routes.HOME && !still && transition.targetState == EnterExitState.Visible
        val page = Modifier.fillMaxSize().then(layer)
        val measured = if (measureRows) {
            val owner = remember(anchors, entry) { RowAnchors.Page() }
            DisposableEffect(owner) {
                anchors.page = owner
                onDispose { if (anchors.page === owner) anchors.page = null }
            }
            page.onGloballyPositioned { owner.coordinates = it }
        } else page
        val chat = ScreenMotion.isChat(route)
        // Keep the opening match and its transparent parent together until both animations settle.
        var openingChat by remember(entry) {
            mutableStateOf(chat && !incoming && transition.currentState == EnterExitState.PreEnter)
        }
        if (openingChat && transition.currentState == EnterExitState.Visible && shared?.isTransitionActive != true) {
            SideEffect {
                openingChat = false
                if (openingEntry == entry.id) openingEntry = null
            }
        }
        Box(if (openingChat) measured else measured.background(MaterialTheme.colorScheme.background)) {
            CompositionLocalProvider(
                LocalFloatingReveal provides floating,
                LocalDetailMotion provides remember(entry) { DetailMotion() },
                LocalRowAnchors provides if (measureRows) anchors else null,
                LocalSharedScope provides if (!reversing && (incoming || (chat && !openingChat))) null else shared,
            ) {
                content(this@composable, remember(entry) { ScreenNav(root, entry) }, entry)
            }
        }
    }
    SharedTransitionLayout {
    CompositionLocalProvider(LocalSharedScope provides this) {
    NavHost(
        root, startDestination = start,
        enterTransition = {
            pop = null
            val opening = homeToChat(Routes.HOME)
            openingEntry = if (opening) targetState.id else null
            if (opening || (ScreenMotion.isChat(initialState.destination.route) && targetState.destination.route == Routes.HOME)) {
                ScreenMotion.chatEnter(still)
            } else ScreenMotion.enter(still)
        },
        exitTransition = {
            pop = null
            when {
                homeToChat(Routes.HOME) -> ScreenMotion.homeExit(still)
                ScreenMotion.isChat(initialState.destination.route) && targetState.destination.route == Routes.HOME -> ScreenMotion.chatExit(still)
                else -> ScreenMotion.exit(still)
            }
        },
        popEnterTransition = {
            pop = closing(initialState, targetState)
            EnterTransition.None
        },
        popExitTransition = {
            pop = closing(initialState, targetState)
            ExitTransition.None
        },
    ) {
        screen(Routes.PAIR) { nav, _ -> PairLanding(model, onAccount = { nav.navigate(Routes.ACCOUNT) }, onScan = { nav.navigate(Routes.SCAN) }, onCode = { nav.navigate(Routes.CODE) }, onBack = if (nav.previousBackStackEntry != null) ({ nav.popBackStack() }) else null) }
        screen(Routes.SCAN) { nav, _ -> ScannerScreen(model, onAccount = { nav.navigate(Routes.ACCOUNT) }, onBack = { nav.popBackStack() }, onCode = { nav.navigate(Routes.CODE) { popUpTo(Routes.PAIR) } }) }
        screen(Routes.CODE) { nav, _ -> CodeScreen(model, onBack = { nav.popBackStack() },
            onAccount = { nav.navigate(Routes.ACCOUNT) }, onScan = { nav.navigate(Routes.SCAN) { popUpTo(Routes.PAIR) } }) }
        screen(Routes.HOME) { nav, _ ->
            CompositionLocalProvider(LocalScreenScope provides this) {
            HomeScreen(
                model,
                openBot = { anchors.target(chatBoundsKey(it, null)); nav.navigate(Routes.chat(it)) },
                openRoom = { anchors.target(chatBoundsKey(null, it)); nav.navigate(Routes.room(it)) },
                openSearch = { nav.navigate(Routes.SEARCH) },
                browse = { nav.navigate(it) },
                openSettings = { nav.navigate(Routes.SETTINGS) },
                createBot = { nav.navigate(Routes.CREATE) },
                addPlace = { nav.navigate(Routes.PAIR) },
                openProfile = { nav.navigate(Routes.profile(it)) },
                createChannel = { nav.navigate(Routes.editors("new-channel", child = it)) },
            )
            }
        }
        screen(Routes.SEARCH) { nav, _ ->
            SearchScreen(
                model,
                onBack = { nav.popBackStack() },
                open = { hit ->
                    val bot = hit.botId
                    val group = hit.groupId
                    when {
                        bot != null -> nav.navigate(Routes.chat(bot, hit.threadId, hit.messageId))
                        group != null -> nav.navigate(Routes.room(group, hit.messageId))
                    }
                },
                openBot = { nav.navigate(Routes.chat(it)) },
                openRoom = { nav.navigate(Routes.room(it)) },
                openThread = { agent, task ->
                    model.workspace.value?.state?.value?.bots?.find { it.id == agent }?.let { model.openTask.value = it.threadId to task }
                    nav.navigate(Routes.chat(agent))
                },
                openPage = { nav.navigate(it) },
            )
        }
        screen(Routes.CHAT, arguments = listOf(navArgument("thread") { type = NavType.StringType; nullable = true; defaultValue = null }, navArgument("message") { type = NavType.StringType; nullable = true; defaultValue = null })) { nav, entry ->
            val botId = entry.arguments?.getString("botId") ?: return@screen
            CompositionLocalProvider(LocalScreenScope provides this) {
            val prefs = androidx.compose.ui.platform.LocalContext.current.widgets()
            ChatScreen(
                model, botId = botId, roomId = null,
                thread = entry.arguments?.getString("thread"), focusMessage = entry.arguments?.getString("message"),
                onBack = { nav.toolbarBack(workspace?.isOpenBot == true && prefs.getBoolean("backHome", false)) }, openProfile = { nav.navigate(Routes.profile(botId)) },
                openBrowser = { thread, url, take -> nav.navigate(Routes.browser(botId, thread, url, take)) },
                openPlugin = { appId -> nav.navigate(Routes.pluginDetail(appId)) },
                openMcp = { nav.navigate(Routes.MCP_SERVERS) },
                openDesktop = { nav.navigate(Routes.desktopViewer(botId)) },
                openCall = { thread -> nav.navigate(Routes.liveCall(botId, thread)) },
                openProviders = { nav.navigate(Routes.PROVIDERS) },
                openComputer = { id, thread, browser -> nav.navigate(if (browser) Routes.browser(id, thread, null) else Routes.desktopViewer(id)) },
                openArtifact = { url, title -> nav.navigate(Routes.artifact(url, title)) },
                openThread = { bId, rId, tId -> nav.openThread(model, bId, rId, tId) },
            )
            }
        }
        screen(Routes.ROOM, arguments = listOf(navArgument("thread") { type = NavType.StringType; nullable = true; defaultValue = null }, navArgument("message") { type = NavType.StringType; nullable = true; defaultValue = null })) { nav, entry ->
            val roomId = entry.arguments?.getString("roomId") ?: return@screen
            CompositionLocalProvider(LocalScreenScope provides this) {
                ChatScreen(
                    model, botId = null, roomId = roomId, thread = entry.arguments?.getString("thread"), focusMessage = entry.arguments?.getString("message"), onBack = { nav.popBackStack() }, openProfile = { nav.navigate(Routes.editors("channel", roomId)) },
                    openPlugin = { appId -> nav.navigate(Routes.pluginDetail(appId)) },
                    openMcp = { nav.navigate(Routes.MCP_SERVERS) },
                    openBotChat = { id -> nav.navigate(Routes.chat(id)) },
                    openComputer = { id, thread, browser -> nav.navigate(if (browser) Routes.browser(id, thread, null) else Routes.desktopViewer(id)) },
                    openArtifact = { url, title -> nav.navigate(Routes.artifact(url, title)) },
                    openThread = { bId, rId, tId -> nav.openThread(model, bId, rId, tId) },
                )
            }
        }
        screen(Routes.PROFILE) { nav, entry ->
            val botId = entry.arguments?.getString("botId") ?: return@screen
            ProfileScreen(
                model, botId,
                onBack = { nav.popBackStack() },
                openRoutines = {
                    nav.navigate(if (workspace?.isOpenBot == true) editorRoute("agent-routines", botId) else Routes.routines(botId))
                },
                openChat = { thread -> nav.navigate(Routes.chat(botId, thread)) { popUpTo(Routes.HOME) } },
                openAgent = { page ->
                    nav.navigate(when {
                        workspace?.isOpenBot != true -> Routes.agent(botId, page)
                        page == "apps" -> Routes.chatApps(botId)
                        else -> editorRoute(page, botId)
                    })
                },
                onDeleted = { nav.navigate(Routes.HOME) { popUpTo(Routes.HOME) { inclusive = false } } },
                onDuplicated = { newId -> nav.navigate(Routes.chat(newId)) { popUpTo(Routes.HOME) } },
                openCall = { thread -> nav.navigate(Routes.liveCall(botId, thread)) },
                openBrowser = { thread -> nav.navigate(Routes.browser(botId, thread)) },
            )
        }
        screen(Routes.CREATE) { nav, _ ->
            if (workspace?.isOpenBot == true) EditorScreen(workspace, "new-agent", "", "",
                back = { nav.popBackStack() }, navigate = { nav.navigate(it) })
            else CreateBotScreen(model, onBack = { nav.popBackStack() },
                created = { nav.navigate(Routes.chat(it)) { popUpTo(Routes.HOME) } })
        }
        screen(Routes.EDITORS) { nav, entry ->
            fun arg(name: String) = entry.arguments?.getString(name)?.removePrefix("i").orEmpty()
            EditorScreen(workspace, entry.arguments?.getString("page").orEmpty(), arg("subject"), arg("child"),
                back = { nav.popBackStack() }, navigate = { nav.navigate(it) })
        }
        screen(Routes.SETTINGS) { nav, _ ->
            SettingsScreen(
                model, onBack = { nav.popBackStack() },
                open = { route -> nav.navigate(route) },
            )
        }
        screen(Routes.APPEARANCE) { nav, _ -> AppearanceScreen(model, onBack = { nav.popBackStack() }) }
        screen(Routes.PLACES) { nav, _ ->
            PlacesScreen(model, onBack = { nav.popBackStack() }, addPlace = { nav.navigate(Routes.PAIR) }, openInstaBox = { nav.navigate(Routes.instabox(it)) }, openLog = { nav.navigate(Routes.CONNECTION_LOG) })
        }
        screen(Routes.INSTABOX) { nav, entry ->
            val placeId = entry.arguments?.getString("placeId") ?: return@screen
            InstaBoxScreen(model, placeId, onBack = { nav.popBackStack() }, openLog = { nav.navigate(Routes.CONNECTION_LOG) })
        }
        screen(Routes.CONNECTION_LOG) { nav, _ -> ConnectionLogScreen(model, onBack = { nav.popBackStack() }) }
        screen(Routes.PROVIDERS) { nav, _ -> ProvidersScreen(model, onBack = { nav.popBackStack() }, open = { nav.navigate(Routes.provider(it)) }) }
        screen(Routes.PLUGINS) { nav, _ ->
            PluginsScreen(
                model,
                onBack = { nav.popBackStack() },
                openApp = { appId -> nav.navigate(Routes.pluginDetail(appId)) },
                openMcp = { nav.navigate(Routes.MCP_SERVERS) },
                openTemplates = { nav.navigate(Routes.TEMPLATES) },
            )
        }
        screen(Routes.PLUGIN_DETAIL) { nav, entry ->
            val appId = entry.arguments?.getString("appId") ?: return@screen
            PluginDetailScreen(
                model,
                appId = appId,
                onBack = { nav.popBackStack() },
                openMcp = { nav.navigate(Routes.MCP_SERVERS) },
            )
        }
        screen(Routes.MCP_SERVERS) { nav, _ -> McpServersScreen(model, onBack = { nav.popBackStack() }) }
        screen("${Routes.TEMPLATES}?url={url}&skills={skills}", listOf(
            navArgument("url") { type = NavType.StringType; nullable = true; defaultValue = null },
            navArgument("skills") { type = NavType.BoolType; defaultValue = false },
        )) { nav, entry ->
            TemplatesScreen(
                model,
                installUrl = entry.arguments?.getString("url"),
                skills = entry.arguments?.getBoolean("skills") == true,
                onBack = { nav.popBackStack() },
                openBot = { botId -> nav.navigate(Routes.chat(botId)) { popUpTo(Routes.HOME) } },
            )
        }
        screen(Routes.PROVIDER) { nav, entry ->
            val id = entry.arguments?.getString("id") ?: return@screen
            ProviderScreen(model, id, onBack = { nav.popBackStack() })
        }
        screen(Routes.ROUTINES, arguments = listOf(navArgument("bot") { type = NavType.StringType; nullable = true; defaultValue = null })) { nav, entry ->
            if (workspace?.isOpenBot == true) {
                val bot = entry.arguments?.getString("bot")
                EditorScreen(workspace, if (bot == null) "calendar" else "agent-routines", bot.orEmpty(), "",
                    back = { nav.popBackStack() }, navigate = { nav.navigate(it) })
            } else RoutinesScreen(
                model,
                botId = entry.arguments?.getString("bot"),
                onBack = { nav.popBackStack() },
                openResult = { bId, rId, tId ->
                    when {
                        bId != null -> nav.navigate(Routes.chat(bId, tId))
                        rId != null -> nav.navigate(Routes.room(rId))
                    }
                },
            )
        }
        screen(Routes.INBOX) { nav, _ ->
            NotificationsInboxScreen(
                model,
                onBack = { nav.popBackStack() },
                openTarget = { bId, rId, tId ->
                    when {
                        bId != null -> nav.navigate(Routes.chat(bId, tId))
                        rId != null -> nav.navigate(Routes.room(rId))
                    }
                },
            )
        }
        screen(Routes.VAULT) { nav, _ -> VaultScreen(model, onBack = { nav.popBackStack() }) }
        screen(Routes.ADVANCED) { nav, _ -> AdvancedSettingsScreen(model, onBack = { nav.popBackStack() }) }
        screen(Routes.FEEDBACK) { nav, _ -> FeedbackScreen(model, onBack = { nav.popBackStack() }) }
        screen(Routes.UPDATES) { nav, _ -> UpdatesScreen(model, onBack = { nav.popBackStack() }) }
        screen(Routes.LIVE_CALL, arguments = listOf(navArgument("thread") { type = NavType.StringType; nullable = true; defaultValue = null })) { nav, entry ->
            val botId = entry.arguments?.getString("botId") ?: return@screen
            LiveCallScreen(model, botId, onBack = { nav.popBackStack() }, openSetup = { nav.navigate(Routes.VOICE_CALLS) })
        }
        screen(Routes.VOICE_CALLS) { nav, _ ->
            VoiceCallSettingsScreen(model, onBack = { nav.popBackStack() })
        }
        screen(Routes.DESKTOP_VIEWER, arguments = listOf(navArgument("bot") { type = NavType.StringType; nullable = true; defaultValue = null })) { nav, entry ->
            DesktopViewerScreen(model, entry.arguments?.getString("bot"), onBack = { nav.popBackStack() })
        }
        screen(Routes.PHONES) { nav, _ -> PhonesScreen(model, onBack = { nav.popBackStack() }) }
        screen(Routes.CONNECTORS) { nav, _ ->
            bot.openbot.nativeapp.ui.settings.ConnectorsScreen(
                model, onBack = { nav.popBackStack() },
                openPhoneApps = { nav.navigate(Routes.PHONE_APPS) }, openChatApps = { nav.navigate(Routes.chatApps(it)) },
                openPlugins = { nav.navigate(Routes.PLUGINS) }, openPhones = { nav.navigate(Routes.PHONES) },
            )
        }
        screen(Routes.PHONE_APPS) { nav, _ -> bot.openbot.nativeapp.ui.settings.PhoneAppsScreen(model, onBack = { nav.popBackStack() }) }
        screen(Routes.CHAT_APPS) { nav, entry ->
            bot.openbot.nativeapp.ui.settings.ChatAppsScreen(model, entry.arguments?.getString("botId").orEmpty(), onBack = { nav.popBackStack() })
        }
        screen(Routes.ABOUT) { nav, _ -> AboutScreen(allowUpdates = true, onBack = { nav.popBackStack() }) }
        screen(Routes.ACCOUNT) { nav, _ -> AccountScreen(model, onBack = { nav.popBackStack() }, navigate = { nav.navigate(it) }) }
        screen(
            Routes.BROWSER,
            arguments = listOf(
                navArgument("take") { type = NavType.BoolType; defaultValue = false },
                navArgument("thread") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("url") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { nav, entry ->
            val botId = entry.arguments?.getString("botId") ?: return@screen
            BrowserScreen(
                model, botId, entry.arguments?.getString("thread"),
                onBack = { nav.popBackStack() },
                startUrl = entry.arguments?.getString("url"),
                takeControl = entry.arguments?.getBoolean("take") == true,
            )
        }
        screen(Routes.AGENT) { nav, entry ->
            val botId = entry.arguments?.getString("botId") ?: return@screen
            if (workspace?.isOpenBot == true) {
                val page = when (entry.arguments?.getString("page")) {
                    "model" -> "models"
                    "instructions" -> "instructions"
                    "memory" -> "agent-memory"
                    "skills" -> "agent-skills"
                    "voice" -> "agent-voice"
                    "advanced" -> "agent-permissions"
                    else -> "agent"
                }
                EditorScreen(workspace, page, botId, "", back = { nav.popBackStack() }, navigate = { nav.navigate(it) })
            } else AgentPage(model, botId, entry.arguments?.getString("page").orEmpty(), onBack = { nav.popBackStack() })
        }
        screen(Routes.ARTIFACTS) { nav, _ ->
            if (workspace?.isOpenBot == true) EditorScreen(workspace, "library", "", "",
                back = { nav.popBackStack() }, navigate = { nav.navigate(it) })
            else ArtifactsScreen(
                model,
                onBack = { nav.popBackStack() },
                openArtifact = { url, title -> nav.navigate(Routes.artifact(url, title)) },
                openAccount = { nav.navigate(Routes.ACCOUNT) },
            )
        }
        screen(
            Routes.ARTIFACT,
            arguments = listOf(
                navArgument("url") { type = NavType.StringType; nullable = true; defaultValue = null },
                navArgument("title") { type = NavType.StringType; nullable = true; defaultValue = null },
            ),
        ) { nav, entry ->
            ArtifactWebScreen(
                url = entry.arguments?.getString("url"),
                title = entry.arguments?.getString("title"),
                onBack = { nav.popBackStack() },
            )
        }
    }
    }
    }
}
