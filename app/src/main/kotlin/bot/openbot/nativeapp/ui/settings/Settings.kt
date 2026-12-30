package bot.openbot.nativeapp.ui.settings

import bot.openbot.nativeapp.ui.theme.LocalCustom
import bot.openbot.nativeapp.data.Option
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.runtime.snapshotFlow
import bot.openbot.nativeapp.ui.theme.TrackScrolling
import androidx.compose.ui.draw.clipToBounds
import bot.openbot.nativeapp.data.Workspace
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import bot.openbot.nativeapp.ui.theme.LocalHaze
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import bot.openbot.nativeapp.ui.common.ConnectionBanner
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.compose.LifecycleResumeEffect
import bot.openbot.nativeapp.data.matchesSetting
import androidx.compose.material.icons.rounded.Search
import androidx.compose.foundation.layout.imePadding
import bot.openbot.nativeapp.ui.theme.tint
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.shape.GenericShape
import bot.openbot.nativeapp.ui.theme.BotColors
import bot.openbot.nativeapp.ui.theme.mix
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.platform.DevicePush
import bot.openbot.nativeapp.platform.widgets
import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings as SystemSettings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import bot.openbot.nativeapp.ui.common.behindDetail
import bot.openbot.nativeapp.ui.common.predictivePage
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material3.Button
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.Dashboard
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.Tune
import bot.openbot.nativeapp.protocol.RoutineRun
import bot.openbot.nativeapp.protocol.RoutinesSnapshot
import bot.openbot.nativeapp.protocol.deleteRoutine
import bot.openbot.nativeapp.protocol.duplicateRoutine
import androidx.compose.material.icons.rounded.ContentCopy
import bot.openbot.nativeapp.protocol.routinesWithRuns
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.BuildConfig
import androidx.compose.material.icons.rounded.Call
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.InstallMobile
import bot.openbot.nativeapp.data.UpdateState
import bot.openbot.nativeapp.data.Updater
import bot.openbot.nativeapp.protocol.Releases
import bot.openbot.nativeapp.data.Appearance
import bot.openbot.nativeapp.data.Preset
import bot.openbot.nativeapp.data.ThemeMode
import bot.openbot.nativeapp.protocol.Device
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.Routine
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.DialogField
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.common.whenText
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.rounded.Share
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.theme.glass
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(model: AppModel, onBack: () -> Unit, open: (String) -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val places by model.places.collectAsStateWithLifecycle()
    val appearance by model.appearance.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var granted by remember { mutableStateOf(notificationsGranted(context)) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    val scope = rememberCoroutineScope()
    fun notificationSettings() {
        scope.launch {
            if (!granted && Build.VERSION.SDK_INT >= 33 && !model.settings.notificationsAsked()) {
                model.settings.markNotificationsAsked()
                ask.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                context.startActivity(Intent(SystemSettings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(SystemSettings.EXTRA_APP_PACKAGE, context.packageName))
            }
        }
    }
    LifecycleResumeEffect(Unit) {
        DevicePush.revision.value++
        granted = notificationsGranted(context)
        onPauseOrDispose {}
    }
    val account by model.account.collectAsStateWithLifecycle()
    val profile = account.profile
    val voiceCall by model.voiceCall.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val ws = workspace
    val snapshot = ws?.state?.collectAsStateWithLifecycle()?.value
    val bots = snapshot?.bots.orEmpty().filterNot { it.hidden }
    val place = ws?.saved?.place?.id
    val pins = bots.count { it.pinned && it.name.isNotBlank() }
    val capacity = remember { androidx.core.content.pm.ShortcutManagerCompat.getMaxShortcutCountPerActivity(context) }
    val limit = bot.openbot.nativeapp.shareLimit(capacity, pins)
    val defaults = bots.take(limit).map { it.id }.toSet()
    val selected = remember(place) { place?.let { model.settings.shareBots(it) } }
        ?.collectAsStateWithLifecycle(null)?.value ?: defaults
    val style = bot.openbot.nativeapp.ui.theme.LocalOpenBot.current.home
    val colors = MaterialTheme.colorScheme
    val surface = when (style) {
        Preset.Amoled -> colors.surfaceContainerLow
        Preset.Tonal -> colors.surfaceContainerHigh
        Preset.Ink -> colors.surfaceContainer
    }
    val count = bots.count { it.id in selected }
    var picker by rememberSaveable(place) { mutableStateOf<String?>(null) }
    var modelBot by rememberSaveable(place) { mutableStateOf<String?>(null) }
    if (ws != null && place != null) {
        picker?.let { kind ->
            val sharing = kind == "share"
            GlassDialog(if (sharing) "Direct Share" else "Model settings", { picker = null },
                confirm = DialogAction("Done") { picker = null }, scrollBody = true) {
                Text(if (sharing) "Choose up to $limit bots. Android ranks the suggestions. You review drafts before sending."
                    else if (workspace?.isOpenBot == true) "Choose a bot to change its model or reasoning."
                    else "Choose a bot to change its model, Fast mode or reasoning.")
                if (bots.isEmpty()) Text("No bots available")
                bots.forEach { bot ->
                    val checked = bot.id in selected
                    val allowed = !sharing || checked || count < limit
                    val toggle = {
                        if (sharing) scope.launch { model.settings.setShareBot(place, bot.id, !checked, defaults) }
                        else { picker = null; modelBot = bot.id }
                        Unit
                    }
                    SettingRow(bot.name, if (sharing) null else bot.model?.model ?: "Default",
                        leading = { BotAvatar(bot.name, bot.body, bot.color, 40.dp) },
                        modifier = if (sharing) Modifier.toggleable(checked, enabled = allowed,
                            role = androidx.compose.ui.semantics.Role.Switch) { toggle() } else Modifier,
                        onClick = if (sharing) null else toggle) {
                        if (sharing) Switch(checked, null, enabled = allowed)
                    }
                }
            }
        }
        bots.find { it.id == modelBot }?.let { agent ->
            bot.openbot.nativeapp.ui.chat.ModelSheet(ws, agent, agent.threadId, { modelBot = null }, model.settings)
        }
    }
    val inherited = bot.openbot.nativeapp.ui.theme.motion
    val motion = if (LocalCustom.current.animate(Option.Search, inherited.still)) inherited
        else remember { bot.openbot.nativeapp.ui.theme.MotionSpecs(true) }
    class Entry(val section: String, val title: String, val detail: String, val icon: ImageVector,
                val route: String, val keywords: String = "", val tag: String? = null)
    val pushState by DevicePush.status.collectAsStateWithLifecycle()
    val changes by DevicePush.revision.collectAsStateWithLifecycle()
    val server = workspace?.saved?.place?.id.orEmpty()
    val push = remember(server, changes) { DevicePush.enabled(context, server) }
    var backHome by remember { mutableStateOf(context.widgets().getBoolean("backHome", false)) }
    val update by Updater.state.collectAsStateWithLifecycle()
    val rows = buildList {
        if (workspace?.isOpenBot == true) {
            add(Entry("Notifications", "Server notifications", when {
                !push -> "Off"
                bot.openbot.nativeapp.platform.StayConnected.enabled(context) -> "On, also while the app is closed"
                !DevicePush.configured -> "On while OpenBot is running"
                else -> pushState[server] ?: "Waiting for push support"
            }, Icons.Rounded.Notifications, Routes.editors("notifications"), "push alerts mute sound preview quiet levels", tag = "settings.notices"))
            add(Entry("Appearance", "Back button", if (backHome) "Return to Agents" else "Open sidebar / previous screen", Icons.Rounded.Tune, "backHome"))
            if (Build.VERSION.SDK_INT >= 29 && context.getSystemService(android.app.role.RoleManager::class.java)
                    .isRoleAvailable(android.app.role.RoleManager.ROLE_ASSISTANT))
                add(Entry("Bots & AI", "Default assistant", "Choose OpenBot in Android", Icons.Rounded.Tune, "assistant"))
        }
        add(Entry("Account & places", profile?.name ?: profile?.email ?: if (workspace?.isOpenBot == true) "OpenBot account" else "Sign in to OpenBot",
            listOfNotNull(profile?.email, account.server).joinToString(" · ").ifBlank { "Account and server access" }, Icons.Rounded.AccountCircle, Routes.ACCOUNT, "profile email sign in"))
        add(Entry("Account & places", "Workspaces", workspace?.saved?.shown?.let { "Using $it · ${places?.places?.size ?: 0} paired" } ?: "Pair a workspace", Icons.Rounded.Computer, Routes.PLACES, "instabox wake"))
        if (workspace != null) {
            add(Entry("Bots & AI", "Direct Share", "$count of $limit shortcuts selected", Icons.Rounded.Share, "share", "android share sheet agent"))
            add(Entry("Bots & AI", "Model settings", if (workspace?.isOpenBot == true) "Models and reasoning by bot" else "Fast mode, models and reasoning by bot", Icons.Rounded.Tune, "models", "speed picker"))
            add(Entry("Bots & AI", "Providers", "API keys, accounts and models", Icons.Rounded.Hub, Routes.PROVIDERS))
            add(Entry("Bots & AI", "Bot templates", if (workspace?.isOpenBot == true) "Explore agents, skills and template links" else "Create bots or import a team backup", Icons.Rounded.Groups, Routes.TEMPLATES))
            add(Entry("Bots & AI", "Routines", "Schedules and run history", Icons.Rounded.Schedule, Routes.routines()))
            if (workspace?.isOpenBot == true) add(Entry("Account & places", "Server settings", "Members, roles, updates, storage and defaults", Icons.Rounded.Dns, Routes.editors("server"), "invite people audit restart backup export import limit mcp github google logo"))
            if (workspace?.isOpenBot == true) {
                add(Entry("Bots & AI", "Threads", "All separate conversations on this server", Icons.Rounded.Forum, Routes.editors("threads"), "tasks work running"))
                add(Entry("Bots & AI", "Dashboard", "Numbers, charts and pages from your agents", Icons.Rounded.Dashboard, Routes.editors("dashboard"), "charts stats page publish board"))
                add(Entry("Bots & AI", "Mail", "The mailboxes of this server", Icons.Rounded.Mail, Routes.editors("mail"), "email inbox send"))
                add(Entry("Bots & AI", "Follow-ups", "What still waits in your chats", Icons.Rounded.TaskAlt, Routes.editors("follow-ups"), "remind waiting promise"))
                add(Entry("Bots & AI", "Offers", "Let an agent offer its help", Icons.Rounded.AutoAwesome, Routes.editors("offers"), "proactive suggestions"))
            }
            if (workspace?.isOpenBot == true) add(Entry("Bots & AI", "Workspace editors", "Agents, channels, routines, workflows, usage and library", Icons.Rounded.Tune, Routes.editors(), "create edit agent channel dashboard tables marketplace publish backup models"))
            add(Entry("Bots & AI", if (workspace?.isOpenBot == true) "Library" else "Artifacts", "Files and folders on the server", Icons.Rounded.AutoAwesome, Routes.ARTIFACTS, "library docs apps pages", tag = "settings.artifacts"))
        }
        add(Entry("Bots & AI", "Voice calls", voiceCall?.let { "Gemini Live · ${it.model}" } ?: "Add a Gemini API key", Icons.Rounded.Call, Routes.VOICE_CALLS, tag = "settings.voiceCalls"))
        if (workspace != null) {
            add(Entry("Connections", "Connectors", if (workspace?.isOpenBot == true) "Server connections and chat accounts" else "Phone apps, chat apps and permissions", Icons.Rounded.Hub, Routes.CONNECTORS, tag = "settings.connectors"))
            add(Entry("Connections", "Apps & plugins", "Marketplace and custom MCP servers", Icons.Rounded.Extension, Routes.PLUGINS, "email 1password"))
            add(Entry("Connections", if (workspace?.isOpenBot == true) "Account sessions" else "Paired phones", "Devices linked to ${workspace?.saved?.shown}", Icons.Rounded.PhoneAndroid, Routes.PHONES))
            add(Entry("Notifications", "Notifications inbox", "Alerts from bots and routines", Icons.Rounded.Notifications, Routes.INBOX))
        }
        add(Entry("Notifications", "Notifications", if (granted) "Allowed by Android" else "Off in Android settings", Icons.Rounded.Notifications, "permission"))
        add(Entry("Appearance", "Appearance", appearance?.let { "${it.theme.label} · ${it.mode.label}" } ?: "Theme and layout", Icons.Rounded.Palette, Routes.APPEARANCE, "theme dark color motion text size haptics"))
        if (workspace != null) add(Entry("Privacy", "Vault", "Saved logins and secrets", Icons.Rounded.Lock, Routes.VAULT, "password"))
        add(Entry("Privacy", "Advanced", "Voice, chat, push diagnostics and legal", Icons.Rounded.Tune, Routes.ADVANCED, "terms privacy support dictation restore timestamps read aloud"))
        if (workspace?.isOpenBot == false) {
            add(Entry("About", "Updates & what's new", "Workspace updates and release notes", Icons.Rounded.SystemUpdate, Routes.UPDATES))
            add(Entry("About", "Send feedback", "Report an issue or share ideas", Icons.Rounded.Feedback, Routes.FEEDBACK))
        }
        add(Entry("About", "About", (update as? UpdateState.Available)?.let { "Version ${it.release.version} is available" }
            ?: "Version ${BuildConfig.VERSION_NAME} · licences", Icons.Rounded.Info, Routes.ABOUT, if (BuildConfig.BUILD_TYPE == "play") "version" else "app updates"))
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding().testTag("settings")) {
        GlassTopBar("Settings", onBack)
        workspace?.let { WorkspaceBanner(it) }
        val list = rememberLazyListState()
        val haze = remember { HazeState() }
        val density = LocalDensity.current
        var searchHeightDp by rememberSaveable { mutableFloatStateOf(68f) }
        val searchHeight = searchHeightDp.dp
        val focusManager = LocalFocusManager.current
        var focused by remember { mutableStateOf(false) }
        var hidden by rememberSaveable { mutableStateOf(false) }
        val searching = focused || query.isNotEmpty()
        val state = remember(list, density) { SearchScroll(density.density, hidden) }
        LaunchedEffect(list, state) {
            snapshotFlow { !list.canScrollBackward }.collect { atTop ->
                if (atTop) {
                    state.reset()
                    hidden = false
                }
            }
        }
        LaunchedEffect(searching, state) {
            if (searching) {
                state.reset()
                hidden = false
            }
        }
        val scroll = remember(list, state, focusManager) {
            object : NestedScrollConnection {
                override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                    val clearFocus = state.scroll(
                        consumed.y, source == NestedScrollSource.UserInput, focused, query, !list.canScrollBackward
                    )
                    if (clearFocus) {
                        focusManager.clearFocus()
                        focused = false
                    }
                    hidden = state.hidden
                    return Offset.Zero
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
            val filtered = rows.filter { matchesSetting(query, it.section, it.title, it.detail, it.keywords) }
            LazyColumn(
                Modifier.fillMaxSize().nestedScroll(scroll).hazeSource(haze).testTag("settings.list"),
                state = list,
                contentPadding = PaddingValues(top = searchHeight + 8.dp, bottom = 16.dp),
            ) {
                filtered.groupBy { it.section }.forEach { (section, entries) ->
                    item("heading.$section") { SectionLabel(section, if (appearance?.reducedMotion == true) Modifier else Modifier.animateItem()) }
                    items(entries, key = { it.route }) { row ->
                        val first = row == entries.first()
                        val last = row == entries.last()
                        val top = if (first) 26.dp else 5.dp
                        val bottom = if (last) 26.dp else 5.dp
                        val shape = RoundedCornerShape(top, top, bottom, bottom)
                        val modifier = Modifier.animateItem(motion.effectsFast(), motion.offset, motion.effectsFast())
                            .padding(horizontal = 14.dp, vertical = 1.dp).clip(shape)
                            .background(surface)
                        val colors = MaterialTheme.colorScheme
                        val badge = colors.secondaryContainer to colors.onSecondaryContainer
                        SettingRow(row.title, row.detail, row.icon, badge = badge,
                            modifier = row.tag?.let { modifier.testTag(it) } ?: modifier, onClick = {
                            when (row.route) {
                                "backHome" -> {
                                    backHome = !backHome
                                    context.widgets().edit().putBoolean("backHome", backHome).apply()
                                }
                                "assistant" -> if (Build.VERSION.SDK_INT >= 29) {
                                    val roles = context.getSystemService(android.app.role.RoleManager::class.java)
                                    context.startActivity(roles.createRequestRoleIntent(android.app.role.RoleManager.ROLE_ASSISTANT))
                                }
                                "permission" -> notificationSettings()
                                "share", "models" -> picker = row.route
                                else -> open(row.route)
                            }
                        })
                    }
                }
            }
            TrackScrolling(list)
            if (filtered.isEmpty()) Empty("No matching settings", "Try another search.", Modifier.fillMaxWidth().padding(top = searchHeight + 16.dp))
            CompositionLocalProvider(LocalHaze provides haze) {
                androidx.compose.animation.AnimatedVisibility(
                    visible = searching || !hidden || !list.canScrollBackward,
                    modifier = Modifier.align(Alignment.TopCenter),
                    enter = slideInVertically(motion.offset) { -it } + fadeIn(motion.effectsFast()),
                    exit = slideOutVertically(motion.offset) { -it } + fadeOut(motion.effectsFast()),
                ) {
                    Box(Modifier.fillMaxWidth()
                        .onSizeChanged { searchHeightDp = with(density) { it.height.toDp().value } }
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)) {
                        androidx.compose.material3.TextField(query, { query = it }, Modifier.fillMaxWidth()
                            .onFocusChanged { focused = it.hasFocus }
                            .glass(RoundedCornerShape(50), elevated = style != Preset.Ink,
                                surface = bot.openbot.nativeapp.ui.theme.Surface.Floating, style = style).testTag("settings.search"),
                            singleLine = true, shape = RoundedCornerShape(50), placeholder = { Text("Search settings") },
                            colors = androidx.compose.material3.TextFieldDefaults.colors(
                                focusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                unfocusedContainerColor = androidx.compose.ui.graphics.Color.Transparent,
                                focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                                unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent),
                            leadingIcon = { Icon(Icons.Rounded.Search, null) },
                            trailingIcon = if (query.isEmpty()) null else ({ TextButton(onClick = { query = "" }) { Text("Clear") } }))
                    }
                }
            }
        }
    }
}

private fun notificationsGranted(context: android.content.Context) =
    androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()

@Composable
fun PlacesScreen(model: AppModel, onBack: () -> Unit, addPlace: () -> Unit, openInstaBox: (String) -> Unit, openLog: () -> Unit) {
    val places by model.places.collectAsStateWithLifecycle()
    val workspace by model.workspace.collectAsStateWithLifecycle()
    var forgetting by remember { mutableStateOf<String?>(null) }
    var renaming by remember { mutableStateOf<String?>(null) }
    val list = places?.places.orEmpty()
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("places")) {
        GlassTopBar("Workspaces", onBack)
        val wakeOnOpen by model.wakeOnOpen.collectAsStateWithLifecycle()
        LazyColumn(Modifier.weight(1f)) {
            if (workspace?.isOpenBot == false) item(key = "wake") {
                SettingRow(
                    "Wake when you open OpenBot",
                    if (wakeOnOpen) "A sleeping Cloud starts as soon as you open the app" else "A sleeping Cloud starts when you send a message or tap Wake now",
                    Icons.Rounded.Bedtime,
                    onClick = { model.setWakeOnOpen(!wakeOnOpen) },
                    trailing = { Switch(wakeOnOpen, model::setWakeOnOpen, Modifier.testTag("places.wakeOnOpen")) },
                )
            }
            workspace?.let { ws ->
                if (!ws.isOpenBot) item(key = "instabox") {
                    val link = list.firstOrNull { it.place.id == ws.saved.place.id }?.instabox
                    SettingRow(
                        "InstaBox wake",
                        if (link != null) "Starts ${link.machineName.ifBlank { "its machine" }} when it is asleep" else "Runs on a free InstaBox machine? Let this phone start it",
                        Icons.Rounded.PowerSettingsNew,
                        onClick = { openInstaBox(ws.saved.place.id) },
                        trailing = { if (link != null) Icon(Icons.Rounded.Check, "Linked", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 12.dp)) },
                    )
                }
                if (ws.isOpenBot) item(key = "capabilities") { ServerCapabilities(ws) }
                item(key = "log") { SettingRow("Connection log", "What this phone did to reach ${ws.saved.shown}", Icons.Rounded.Info, onClick = openLog) }
            }
            items(list, key = { it.place.id }) { saved ->
                val place = saved.place
                val active = workspace?.saved?.place?.id == place.id
                SettingRow(
                    saved.shown,
                    listOfNotNull(
                        if (active) "In use" else null,
                        saved.name?.let { "${place.label} on the workspace" },
                        when (place.transport) { "relay" -> "Through the OpenBot relay"; "companion" -> "On your network"; else -> place.origin?.removePrefix("https://") },
                        "paired ${whenText(place.addedAt)}",
                    ).joinToString(" · "),
                    if (active) Icons.Rounded.Check else Icons.Rounded.Computer,
                    onClick = if (active) null else ({ model.switchTo(place.id) }),
                    trailing = {
                        IconButton(onClick = { renaming = place.id }, Modifier.testTag("places.rename.${place.id}")) { Icon(Icons.Rounded.Edit, "Rename ${saved.shown}") }
                        IconButton(onClick = { forgetting = place.id }) {
                            Icon(Icons.Rounded.Delete, "Forget ${saved.shown}", tint = MaterialTheme.colorScheme.error)
                        }
                    },
                )
            }
        }
        Button(onClick = addPlace, modifier = Modifier.fillMaxWidth().padding(20.dp)) { Text("Pair another workspace") }
    }
    renaming?.let { id ->
        val saved = list.firstOrNull { it.place.id == id } ?: return@let
        var text by remember(id) { mutableStateOf(saved.name ?: saved.place.label) }
        GlassDialog(
            "Name on this phone",
            onDismiss = { renaming = null },
            confirm = DialogAction("Save", "places.rename.save") { model.rename(id, text); renaming = null },
            dismiss = DialogAction("Use ${saved.place.label}") { model.rename(id, ""); renaming = null },
            tag = "places.rename",
        ) {
            Text("Only this phone sees it. The workspace keeps its own name and address.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DialogField(text, { text = it.take(40) }, saved.place.label, Modifier.testTag("places.rename.field"), onDone = { model.rename(id, text); renaming = null })
        }
    }
    forgetting?.let { id ->
        val label = list.firstOrNull { it.place.id == id }?.shown ?: "this workspace"
        GlassDialog(
            "Forget $label?",
            "This phone stops reaching $label and removes itself from its paired phones when it can. Its kept chats and unsent messages are erased. Pair again to come back.",
            onDismiss = { forgetting = null },
            confirm = DialogAction("Forget", "places.forget.confirm", destructive = true) { model.forget(id); forgetting = null },
            dismiss = DialogAction("Cancel") { forgetting = null },
            tag = "places.forget",
        )
    }
}

private sealed interface Load<out T> {
    data object Loading : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val reason: String) : Load<Nothing>
}

private fun reason(e: Exception, what: String) = when {
    e is HttpError && (e.status == 403 || e.status == 404) -> "$what can't be managed over this connection. Open it on the computer, or reach it through the relay or https."
    e is HttpError -> "The workspace answered ${e.status}"
    else -> e.message ?: "Couldn't load $what"
}

@Composable
fun RoutinesScreen(
    model: AppModel,
    botId: String?,
    onBack: () -> Unit,
    openResult: (botId: String?, roomId: String?, threadId: String?) -> Unit = { _, _, _ -> },
) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    val state by ws.state.collectAsStateWithLifecycle()
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var snap by remember { mutableStateOf<Load<RoutinesSnapshot>>(Load.Loading) }
    var deleting by remember { mutableStateOf<Routine?>(null) }
    var duplicating by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(reload, ws.client) {
        snap = try {
            val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
            val sevenDaysAgo = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
            val res = client.routinesWithRuns(sevenDaysAgo)
            val filtered = res.routines.filter { botId == null || it.botId == botId }
            val ids = filtered.map { it.id }.toSet()
            Load.Ready(RoutinesSnapshot(filtered, res.runs.filter { it.routineId in ids }))
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Load.Failed(reason(e, "Routines")) }
    }
    val bot = botId?.let { id -> state.bots.firstOrNull { it.id == id } }
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("routines")) {
        GlassTopBar(bot?.let { "${it.name}'s routines" } ?: "Routines", onBack)
        when (val r = snap) {
            Load.Loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            is Load.Failed -> Empty("Routines unavailable", r.reason, Modifier.fillMaxWidth()) { TextButton(onClick = { reload++ }) { Text("Try again") } }
            is Load.Ready -> if (r.value.routines.isEmpty()) Empty("No routines", "Routines are set up on the computer. They show here once they exist.", Modifier.fillMaxWidth())
            else LazyColumn {
                items(r.value.routines, key = { it.id }) { routine ->
                    val owner = state.bots.firstOrNull { it.id == routine.botId }
                    val runs = r.value.runs.filter { it.routineId == routine.id }.sortedByDescending { it.startedAt }.take(5)
                    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (owner != null) BotAvatar(owner.name, owner.body, owner.tint, 40.dp)
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f)) {
                                Text(routine.name.ifBlank { "Routine" }, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(listOfNotNull(owner?.name, routine.prompt.takeIf { it.isNotBlank() }).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            IconButton(onClick = {
                                scope.launch {
                                    try { checkNotNull(ws.client).runRoutine(routine.id); snackbar.showSnackbar("Started ${routine.name}"); reload++ }
                                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(reason(e, "This routine")) }
                                }
                            }) { Icon(Icons.Rounded.PlayArrow, "Run ${routine.name} now") }
                            IconButton(onClick = {
                                if (duplicating != null) return@IconButton
                                duplicating = routine.id
                                scope.launch {
                                    try { checkNotNull(ws.client).duplicateRoutine(routine); snackbar.showSnackbar("Duplicated ${routine.name} (paused)"); reload++ }
                                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(reason(e, "This routine")) }
                                    finally { duplicating = null }
                                }
                            }, enabled = duplicating == null, modifier = Modifier.testTag("routine.duplicate")) { Icon(Icons.Rounded.ContentCopy, "Duplicate ${routine.name}") }
                            IconButton(onClick = { deleting = routine }) { Icon(Icons.Rounded.Delete, "Delete ${routine.name}") }
                            Switch(routine.enabled, { on ->
                                scope.launch {
                                    try {
                                        val updated = checkNotNull(ws.client).setRoutineEnabled(routine.id, on)
                                        val current = snap
                                        if (current is Load.Ready) snap = Load.Ready(current.value.copy(routines = current.value.routines.map { if (it.id == routine.id) updated ?: it.copy(enabled = on) else it }))
                                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(reason(e, "This routine")) }
                                }
                            }, modifier = Modifier.testTag("routine.toggle"))
                        }
                        if (runs.isNotEmpty()) {
                            Column(Modifier.padding(start = 54.dp, top = 6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                runs.forEach { run ->
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                            .clickable(enabled = run.threadId != null || run.botId != null || run.groupId != null) {
                                                openResult(run.botId ?: routine.botId, run.groupId, run.threadId)
                                            }.padding(horizontal = 10.dp, vertical = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(run.status.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelSmall, color = if (run.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
                                        Spacer(Modifier.width(8.dp))
                                        Text(run.error ?: run.summary ?: whenText(run.startedAt), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    deleting?.let { routine ->
        GlassDialog(
            "Delete ${routine.name.ifBlank { "this routine" }}?",
            "Its schedule will stop permanently.",
            onDismiss = { deleting = null },
            confirm = DialogAction("Delete", "routine.delete.confirm", destructive = true) {
                deleting = null
                scope.launch {
                    try { checkNotNull(ws.client).deleteRoutine(routine.id); reload++; snackbar.showSnackbar("Deleted ${routine.name}") }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(reason(e, "This routine")) }
                }
            },
            dismiss = DialogAction("Cancel") { deleting = null },
        )
    }
}

@Composable
fun PhonesScreen(model: AppModel, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) return MobileDevices(model, ws, onBack)
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var devices by remember { mutableStateOf<Load<List<Device>>>(Load.Loading) }
    var removing by remember { mutableStateOf<Device?>(null) }
    LaunchedEffect(reload, ws.client) {
        devices = try {
            Load.Ready((ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")).devices())
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Load.Failed(reason(e, "Paired phones")) }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("phones")) {
        GlassTopBar("Paired phones", onBack, subtitle = ws.saved.shown)
        when (val d = devices) {
            Load.Loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            is Load.Failed -> Empty("Phones unavailable", d.reason, Modifier.fillMaxWidth()) { TextButton(onClick = { reload++ }) { Text("Try again") } }
            is Load.Ready -> if (d.value.isEmpty()) Empty("No paired phones", "Pair a phone from the workspace.", Modifier.fillMaxWidth()) else LazyColumn {
                items(d.value, key = { it.id }) { device ->
                    SettingRow(
                        device.name.ifBlank { "Phone" } + if (device.current) " (this phone)" else "",
                        listOfNotNull(device.platform.ifBlank { null }, device.lastSeenAt?.let { "seen ${whenText(it)}" }).joinToString(" · "),
                        Icons.Rounded.PhoneAndroid,
                        trailing = { if (!device.current) TextButton(onClick = { removing = device }) { Text("Remove") } },
                    )
                }
            }
        }
    }
    removing?.let { device ->
        GlassDialog(
            "Remove ${device.name.ifBlank { "this phone" }}?",
            "It can no longer reach ${ws.saved.shown} until it is paired again.",
            onDismiss = { removing = null },
            confirm = DialogAction("Remove", "phones.remove.confirm", destructive = true) {
                removing = null
                scope.launch {
                    try { checkNotNull(ws.client).forgetDevice(device.id); reload++ }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(reason(e, "Paired phones")) }
                }
            },
            dismiss = DialogAction("Cancel") { removing = null },
            tag = "phones.remove",
        )
    }
}

@Composable
fun AboutScreen(allowUpdates: Boolean = false, onBack: () -> Unit) {
    val context = LocalContext.current
    var reading by remember { mutableStateOf<String?>(null) }
    val text by produceState<String?>(null, reading) {
        value = reading?.let { name -> withContext(Dispatchers.IO) { context.assets.open("licenses/$name").bufferedReader().use { it.readText() } } }
    }
    val shown = reading
    Column(Modifier.fillMaxSize().behindDetail(shown != null).verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("about")) {
        GlassTopBar("About", onBack)
        Column(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("OpenBot Native", style = MaterialTheme.typography.headlineSmall)
            Text("Version ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(8.dp))
            Text(REQUIRED_NOTICE, style = MaterialTheme.typography.bodyMedium)
        }
        if (allowUpdates && BuildConfig.BUILD_TYPE != "play" && Releases.REPO.isNotBlank()) UpdateRows()
        SectionLabel("Licences")
        SettingRow("OpenBot", "PolyForm Noncommercial 1.0.0", onClick = { reading = "LICENSE" })
        SettingRow("OpenBot", "PolyForm Noncommercial 1.0.0", onClick = { reading = "OpenBot-LICENSE" })
        SettingRow("OpenBot notices", null, onClick = { reading = "OpenBot-NOTICE" })
        SettingRow("Google Sans Flex", "SIL Open Font License 1.1", onClick = { reading = "google-sans-flex-OFL.txt" })
        SettingRow("JetBrains Mono", "SIL Open Font License 1.1", onClick = { reading = "jetbrains-mono-OFL.txt" })
        SettingRow("Open-source libraries", "AndroidX, Compose, Kotlin, OkHttp, Haze, Bouncy Castle, ML Kit", onClick = { reading = "third-party.txt" })
        SettingRow("Apache License 2.0", null, onClick = { reading = "apache-2.0.txt" })
    }
    if (shown != null) {
        Column(Modifier.fillMaxSize().predictivePage { reading = null }.navigationBarsPadding()) {
            GlassTopBar(shown, { reading = null })
            Text(text.orEmpty(), style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace), modifier = Modifier.verticalScroll(rememberScrollState()).padding(20.dp))
        }
    }
}

const val REQUIRED_NOTICE = "Required Notice: Copyright 2026 dusk bot. Commercial use requires a separate license: https://dusk.bot/license"

/** Checks this app's GitHub releases for a newer APK of the installed build type, and installs it once verified. */
@Composable
private fun UpdateRows() {
    val context = LocalContext.current
    val state by Updater.state.collectAsStateWithLifecycle()
    var daily by remember { mutableStateOf(Updater.daily(context)) }
    SectionLabel("Phone app updates")
    SettingRow("Look for updates once a day", "Asks GitHub for this app’s newest release", onClick = { daily = !daily; Updater.setDaily(context, daily) },
        trailing = { Switch(daily, { daily = it; Updater.setDaily(context, it) }, Modifier.testTag("update.daily")) })
    when (val s = state) {
        UpdateState.Idle -> SettingRow("Check for updates", "From GitHub releases", Icons.Rounded.SystemUpdate, onClick = Updater::check, modifier = Modifier.testTag("update.check"))
        UpdateState.Checking -> SettingRow("Checking for updates…", "From GitHub releases", Icons.Rounded.SystemUpdate) {
            LoadingIndicator(Modifier.size(28.dp))
        }
        is UpdateState.UpToDate -> SettingRow(
            if (s.newest == null) "No published build found" else "You're up to date",
            "Version ${Updater.installed}" + (s.newest?.let { " · newest published: $it" } ?: " · no ${BuildConfig.BUILD_TYPE} APK published yet"),
            Icons.Rounded.CheckCircle, onClick = Updater::check, modifier = Modifier.testTag("update.current"),
        )
        is UpdateState.Available -> {
            SettingRow(
                "Version ${s.release.version} is available",
                "You have ${Updater.installed}" + (if (s.release.prerelease) " · prerelease" else "") + " · ${s.release.apkSize / (1024 * 1024)} MB · tap to download",
                Icons.Rounded.SystemUpdate, onClick = { Updater.download(context, s.release) }, modifier = Modifier.testTag("update.available"),
            )
            SettingRow("Release notes", s.release.tag, Icons.Rounded.Info, onClick = { openUrl(context, s.release.page) })
        }
        is UpdateState.Downloading -> SettingRow(
            "Downloading ${s.release.version}…", "${(s.progress * 100).toInt()}% · tap to cancel", Icons.Rounded.SystemUpdate,
            onClick = Updater::cancel, modifier = Modifier.testTag("update.downloading"),
        ) {
            CircularProgressIndicator(progress = { s.progress }, modifier = Modifier.size(28.dp))
        }
        is UpdateState.Ready -> SettingRow(
            "Install ${s.release.version}",
            if (Updater.canInstall(context)) "Checksum verified · Android will ask you to confirm"
            else "Allow OpenBot Native to install apps first, then tap again",
            Icons.Rounded.InstallMobile,
            onClick = { if (Updater.canInstall(context)) Updater.install(context, s.apk) else Updater.allowInstalls(context) },
            modifier = Modifier.testTag("update.install"),
        )
        is UpdateState.Failed -> SettingRow(
            "Update failed", s.message + " · tap to try again", Icons.Rounded.ErrorOutline,
            onClick = { s.release?.let { Updater.download(context, it) } ?: Updater.check() }, modifier = Modifier.testTag("update.failed"),
        )
    }
}

private fun openUrl(context: android.content.Context, url: String) {
    runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
}

@Composable
internal fun MissingWorkspace(onBack: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        GlassTopBar("Workspace unavailable", onBack)
        Empty("No active workspace", "Choose or pair a workspace in Settings.", Modifier.fillMaxWidth()) {
            TextButton(onClick = onBack) { Text("Go back") }
        }
    }
}

@Composable
internal fun WorkspaceBanner(ws: Workspace) {
    val link by remember(ws) { ws.state.map { it.link }.distinctUntilChanged() }
        .collectAsStateWithLifecycle(bot.openbot.nativeapp.data.Link.Connecting)
    ConnectionBanner(link, ws.saved.shown, ws::retry, ws::wake)
}
