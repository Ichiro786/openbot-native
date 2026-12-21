package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.imePadding
import bot.openbot.nativeapp.ui.common.CredentialDialog
import bot.openbot.nativeapp.data.keyError
import bot.openbot.nativeapp.protocol.KeyProvider
import bot.openbot.nativeapp.protocol.addProviderKey
import bot.openbot.nativeapp.protocol.keyProviders
import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.Logout
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NetworkCheck
import androidx.compose.material.icons.rounded.NewReleases
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.Provider
import bot.openbot.nativeapp.protocol.ProviderRefusal
import bot.openbot.nativeapp.protocol.SignIn
import bot.openbot.nativeapp.protocol.SignInFlow
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.protocol.cancelSignIn
import bot.openbot.nativeapp.protocol.checkProvider
import bot.openbot.nativeapp.protocol.installProgress
import bot.openbot.nativeapp.protocol.installProvider
import bot.openbot.nativeapp.protocol.providers
import bot.openbot.nativeapp.protocol.refreshProviderModels
import bot.openbot.nativeapp.protocol.updateClaudeProvider
import bot.openbot.nativeapp.protocol.editProvider
import bot.openbot.nativeapp.protocol.addOpenAiCompatEndpoint
import bot.openbot.nativeapp.protocol.ProviderEdit
import bot.openbot.nativeapp.protocol.signInStatus
import bot.openbot.nativeapp.protocol.signOutProvider
import bot.openbot.nativeapp.protocol.startSignIn
import bot.openbot.nativeapp.ui.common.DialogAction
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.Switch
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Add
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.protocol.removableAccount
import bot.openbot.nativeapp.protocol.removeAccount
import bot.openbot.nativeapp.protocol.addAccount
import bot.openbot.nativeapp.protocol.AccountKind
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.common.contentPadding
import bot.openbot.nativeapp.ui.common.rememberHaptic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun said(e: Exception): String = when (e) {
    is ProviderRefusal -> e.message
    is HttpError -> e.signInMessage() ?: "The workspace answered ${e.status}"
    else -> "Couldn't reach the workspace"
}

/** What stands between a provider and being usable, in the order the list groups them. */
internal enum class Need(val heading: String, val action: String?) {
    None("Ready", null),
    SignIn("Needs sign-in", "Sign in"),
    Install("Not installed", "Install"),
    Key("API key", "Add key"),
    Other("Unavailable", null),
}

internal fun Provider.need(): Need = when {
    ready -> Need.None
    keyed -> Need.Key
    missing -> Need.Install
    signedIn == false -> Need.SignIn
    else -> Need.Other
}

internal fun providerStatus(p: Provider): String = when (p.need()) {
    Need.None -> listOfNotNull("Ready", p.version, if (p.models > 0) "${p.models} models" else null).joinToString(" · ")
    Need.Key -> "Runs on an API key"
    Need.Install -> if (p.installable) "Not installed · the workspace can install it" else "Not installed on the computer"
    Need.SignIn -> "Installed · not signed in"
    Need.Other -> p.reason ?: "Not ready"
}

private fun Provider.icon(): ImageVector = if (keyed) Icons.Rounded.Key else Icons.Rounded.Terminal

private class Loaded(val list: List<Provider>?, val problem: String?)

@Composable
private fun rememberProviders(ws: Workspace, reload: Int, client: WorkspaceClient?, fresh: () -> Boolean): Loaded {
    var loaded by remember(ws) { mutableStateOf(Loaded(null, null)) }
    LaunchedEffect(reload, client) {
        loaded = try {
            Loaded((client ?: throw IllegalStateException()).providers(fresh()), null)
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Loaded(loaded.list, if (client == null) "${ws.saved.shown} isn't connected" else said(e))
        }
    }
    return loaded
}

/** Every AI provider the workspace knows, grouped by what each still needs. */
@Composable
fun ProvidersScreen(model: AppModel, onBack: () -> Unit, open: (String) -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) return IntegrationPage(ws, "Providers", onBack, showCache = true) { session, revision ->
        OpenBotProviders(session, revision, ws.saved.shown, onBack, open = open)
    }
    var reload by remember { mutableIntStateOf(0) }
    var fresh by remember { mutableStateOf(false) }
    var resumed by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        if (resumed++ > 0) reload++
        onPauseOrDispose {}
    }
    val loaded = rememberProviders(ws, reload, ws.signInClient()) { fresh.also { fresh = false } }
    var addKey by remember(ws) { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("providers")) {
        GlassTopBar("Providers", onBack, subtitle = ws.saved.shown) {
            IconButton(onClick = { adding = true }, modifier = Modifier.testTag("providers.add")) { Icon(Icons.Rounded.Add, "Add an account") }
            IconButton(onClick = { fresh = true; reload++ }, modifier = Modifier.testTag("providers.refresh")) { Icon(Icons.Rounded.Refresh, "Check again") }
        }
        WorkspaceBanner(ws)
        SettingRow("Add API key", "Create a provider connection on ${ws.saved.shown}", Icons.Rounded.Key,
            onClick = { addKey = true }, modifier = Modifier.testTag("providers.key"))
        var addEndpoint by remember(ws) { mutableStateOf(false) }
        SettingRow("Add OpenAI-compatible endpoint", "Base URL and key for a custom server", Icons.Rounded.Terminal,
            onClick = { addEndpoint = true }, modifier = Modifier.testTag("providers.endpoint"))
        if (addEndpoint) EndpointSheet(ws, onDismiss = { addEndpoint = false }) { id -> fresh = true; reload++; open(id) }
        val all = loaded.list
        when {
            loaded.problem != null -> Empty("Providers unavailable", loaded.problem, Modifier.fillMaxWidth()) { TextButton(onClick = { reload++ }) { Text("Try again") } }
            all == null -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            all.isEmpty() -> Empty("No providers", "${ws.saved.shown} doesn't list any AI providers.", Modifier.fillMaxWidth())
            else -> LazyColumn(Modifier.weight(1f), contentPadding = contentPadding) {
                item(key = "summary") { Summary(all) }
                Need.entries.forEach { need ->
                    val group = all.filter { it.need() == need }
                    if (group.isNotEmpty()) {
                        item(key = "h.${need.name}") { SectionLabel(need.heading) }
                        items(group, key = { it.id }) { p ->
                            SettingRow(p.name, providerStatus(p), p.icon(), onClick = { open(p.id) }, modifier = Modifier.testTag("provider.${p.id}")) {
                                when {
                                    p.ready -> Icon(Icons.Rounded.CheckCircle, "Ready", tint = MaterialTheme.colorScheme.primary)
                                    need.action != null && !p.readOnly -> Text(need.action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    if (addKey) ProviderKeyDialog(ws, { addKey = false }) { id -> fresh = true; reload++; open(id) }
    if (adding) AddAccountSheet(ws, onDismiss = { adding = false }, onAdded = { newId -> reload++; open(newId) })
}

@Composable
private fun Summary(all: List<Provider>) {
    val ready = all.count { it.ready }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp).testTag("providers.summary")) {
        Text(
            when (ready) { 0 -> "None ready yet"; all.size -> "All ${all.size} ready"; else -> "$ready of ${all.size} ready" },
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            "Your bots answer through these. Open one to install it on the workspace, sign in, or send it a test message.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private class Note(val text: String, val ok: Boolean)

/** One provider: its state, and what can be done about it from this phone. */
@Composable
fun ProviderScreen(model: AppModel, id: String, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) return IntegrationPage(ws, "Provider", onBack, showCache = true) { session, revision ->
        OpenBotProviders(session, revision, ws.saved.shown, onBack, id) {}
    }
    var reload by remember { mutableIntStateOf(0) }
    val client = ws.signInClient()
    val returns = signInReturnDialog(ws.saved.place.id, client) { reload++ }
    val loaded = rememberProviders(ws, reload, client) { reload > 0 }
    var refreshed by remember(ws, id) { mutableStateOf<List<Provider>?>(null) }
    val p = (refreshed ?: loaded.list)?.firstOrNull { it.id == id }
    var removing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    if (removing && p != null) GlassDialog(
        "Remove ${p.name}?",
        "Bots stop being able to use it. The workspace refuses while a bot still answers through it.",
        onDismiss = { removing = false },
        confirm = DialogAction("Remove", "provider.remove.confirm", destructive = true) {
            removing = false
            scope.launch {
                try { checkNotNull(ws.client).removeAccount(id); onBack() }
                catch (e: CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(said(e)) }
            }
        },
        dismiss = DialogAction("Cancel") { removing = false },
        tag = "provider.remove.dialog",
    )
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("provider.detail")) {
        GlassTopBar(p?.name ?: "Provider", onBack, subtitle = ws.saved.shown) {
            if (p != null && removableAccount(id) && !p.readOnly) {
                IconButton(onClick = { removing = true }, modifier = Modifier.testTag("provider.remove")) { Icon(Icons.Rounded.Delete, "Remove this account") }
            }
        }
        when {
            p != null -> key(ws.saved.place.id, p.id) {
                ProviderBody(model, ws, p, client, returns, changed = { reload++ }, modelsRefreshed = { refreshed = it })
            }
            loaded.problem != null -> Empty("Provider unavailable", loaded.problem, Modifier.fillMaxWidth()) { TextButton(onClick = { reload++ }) { Text("Try again") } }
            loaded.list != null -> Empty("Not found", "${ws.saved.shown} no longer lists this provider.", Modifier.fillMaxWidth())
            else -> Loading(Modifier.fillMaxWidth().padding(32.dp))
        }
    }
}

@Composable
private fun ProviderBody(model: AppModel, ws: Workspace, p: Provider, client: WorkspaceClient?, returns: ReturnSession, changed: () -> Unit, modelsRefreshed: (List<Provider>) -> Unit = {}) {
    val context = LocalContext.current
    @Suppress("DEPRECATION") // LocalClipboard is suspend-only; these copies happen in click handlers.
    val clipboard = LocalClipboardManager.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<Note?>(null) }
    var flow by remember { mutableStateOf<SignInFlow?>(null) }
    var lastClient by remember { mutableStateOf(client) }
    SideEffect { if (client != null) lastClient = client }
    var progress by remember { mutableStateOf<Float?>(null) }
    var signingOut by remember { mutableStateOf(false) }
    fun openPage(url: String) { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } }
    fun run(label: String, work: suspend () -> String?) {
        if (busy != null) return
        busy = label
        note = null
        scope.launch {
            try {
                work()?.let { haptic(Haptic.CONFIRM); note = Note(it, ok = true) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                haptic(Haptic.REJECT); note = Note(said(e), ok = false)
            } finally { busy = null }
        }
    }
    LaunchedEffect(client, flow?.flowId, flow?.waiting) {
        if (client == null) return@LaunchedEffect
        val f = flow ?: return@LaunchedEffect
        val flowId = f.flowId ?: return@LaunchedEffect
        if (!f.waiting || p.signIn != SignIn.DeviceCode) return@LaunchedEffect
        repeat(200) {
            delay(3_000)
            val next = try {
                client.signInStatus(p.id, flowId)
            } catch (e: CancellationException) { throw e }
            catch (e: HttpError) {
                if (e.status !in listOf(401, 403, 404)) return@repeat
                SignInFlow("failed", flowId, null, null, e.signInMessage())
            }
            catch (_: Exception) { null } ?: return@repeat
            if (flow !== f) return@LaunchedEffect
            if (!next.waiting) {
                flow = null
                if (next.done) { haptic(Haptic.CONFIRM); note = Note("${p.name} is signed in", ok = true); changed() }
                else note = Note(next.message ?: "The sign-in ${next.phase}", ok = false)
                return@LaunchedEffect
            }
        }
        flow = null
        note = Note("Sign-in timed out. Start again to get a new code.", ok = false)
    }
    DisposableEffect(Unit) {
        onDispose { flow?.takeIf { it.waiting }?.flowId?.let { fid -> model.viewModelScope.launch { runCatching { lastClient?.cancelSignIn(p.id, fid) } } } }
    }
    var addKey by remember(ws) { mutableStateOf(false) }
    if (addKey) ProviderKeyDialog(ws, { addKey = false }) { id ->
        note = Note("Saved connection $id. Choose it in your bot’s model settings, then remove the old connection if this replaced its key.", ok = true)
        changed()
    }
    var editing by remember(ws, p.id) { mutableStateOf(false) }
    if (editing && client != null) ProviderEditSheet(ws, p, client, onDismiss = { editing = false }) { list ->
        editing = false
        if (list.isNotEmpty()) modelsRefreshed(list) else changed()
        note = Note("Provider settings saved", ok = true)
    }
    var replacingEndpoint by remember(ws, p.id) { mutableStateOf(false) }
    if (replacingEndpoint) EndpointSheet(ws, onDismiss = { replacingEndpoint = false }, replacing = p) { id ->
        replacingEndpoint = false
        note = Note("Saved endpoint $id. Choose it in your bot’s model settings, then remove this old endpoint.", ok = true)
        changed()
    }
    val editable = client != null && !p.readOnly
    val canSignIn = editable && !p.keyed && !p.missing && p.signedIn != true && (p.signIn == SignIn.PasteCode || p.signIn == SignIn.Browser || p.signIn == SignIn.DeviceCode)
    fun busyMark(label: String): @Composable () -> Unit = { if (busy == label) LoadingIndicator(Modifier.size(28.dp)) }

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        Header(p)
        AnimatedVisibility(note != null) {
            note?.let { NoteCard(it) }
        }
        explanation(ws, p, client != null)?.let {
            Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }

        val f = flow
        if (f != null && f.waiting) {
            SectionLabel("Sign in")
            Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (p.signIn) {
                    SignIn.DeviceCode -> {
                        if (client == null) Text("Reconnecting…")
                        Text("Open the sign-in page and enter this code. It finishes by itself once you approve it.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        f.userCode?.let { userCode ->
                            Row(
                                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(20.dp)).padding(start = 20.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(userCode, style = MaterialTheme.typography.headlineSmall, fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f).testTag("provider.userCode"))
                                TextButton(onClick = { clipboard.setText(AnnotatedString(userCode)); haptic(Haptic.TAP) }) { Text("Copy") }
                            }
                        }
                        f.url?.let { url -> Button(onClick = { openPage(url) }, modifier = Modifier.fillMaxWidth()) { Text("Open sign-in page") } }
                    }
                    else -> Unit
                }
                TextButton(onClick = { f.flowId?.let { fid -> scope.launch { runCatching { lastClient?.cancelSignIn(p.id, fid) } } }; flow = null }, modifier = Modifier.align(Alignment.End)) { Text("Cancel sign-in") }
            }
        }

        SectionLabel("Details")
        SettingRow("Status", p.reason?.takeIf { !p.ready } ?: if (p.ready) "Ready for your bots" else "Not ready", if (p.ready) Icons.Rounded.CheckCircle else Icons.Rounded.Info)
        p.version?.let { SettingRow("Version", it, Icons.Rounded.Sell) }
        p.update?.let {
            SettingRow("Update available",
                if (p.isClaude && editable) "$it · tap Update below" else "$it · update it on the computer",
                Icons.Rounded.NewReleases)
        }
        p.url?.let { SettingRow("Base URL", it, Icons.Rounded.Terminal) }
        p.cli?.let { SettingRow("CLI path", it, Icons.Rounded.Terminal) }
        p.configDir?.let { SettingRow("Config directory", it, Icons.Rounded.Info) }
        p.replyWaitMinutes?.let { SettingRow("Reply wait", "$it min", Icons.Rounded.Info) }
        if (p.models > 0) SettingRow("Models", if (p.models == 1) "1 model" else "${p.models} models", Icons.AutoMirrored.Rounded.ViewList)
        p.signedIn?.let { SettingRow("Account", if (it) "Signed in" else "Not signed in", Icons.Rounded.Person) }

        val actions = editable || p.docsUrl != null
        if (actions) SectionLabel("Actions")
        if (editable && p.isClaude && p.update != null) SettingRow(
            if (busy == "update") "Updating…" else "Update Claude Code",
            "Update ${p.name} on ${ws.saved.shown}; running Claude tasks block it",
            Icons.Rounded.NewReleases,
            onClick = { run("update") {
                val version = client!!.updateClaudeProvider(p.id)
                val list = runCatching { client.refreshProviderModels(p.id) }.getOrNull()
                if (!list.isNullOrEmpty()) modelsRefreshed(list) else changed()
                if (version != null) "${p.name} updated to $version" else "${p.name} updated"
            } },
            modifier = Modifier.testTag("provider.update"),
            trailing = busyMark("update"),
        )
        if (editable) SettingRow("Edit provider", "Name, CLI path, tools and reply wait", Icons.Rounded.Edit,
            onClick = { editing = true }, modifier = Modifier.testTag("provider.edit"))
        if (editable && p.keyed && !p.isOpenAiCompat) SettingRow("Replace API key", "Add a new sealed connection with the new key", Icons.Rounded.Key,
            onClick = { addKey = true }, modifier = Modifier.testTag("provider.replaceKey"))
        if (editable && p.keyed && p.isOpenAiCompat) SettingRow("Replace endpoint / key", "Add the corrected endpoint, then remove this one", Icons.Rounded.Key,
            onClick = { replacingEndpoint = true }, modifier = Modifier.testTag("provider.replaceEndpoint"))
        if (editable && p.keyed) SettingRow("Add API key", "Choose a provider for a new connection", Icons.Rounded.Key, onClick = { addKey = true })
        if (editable && p.missing && p.installable) {
            SettingRow(
                if (busy == "install") "Installing…" else "Install",
                "Download and set up ${p.name} on ${ws.saved.shown}",
                Icons.Rounded.Download,
                onClick = {
                    run("install") { coroutineScope {
                        val watch = launch {
                            while (true) {
                                delay(1_000)
                                val (_, got) = runCatching { client!!.installProgress(p.id) }.getOrNull() ?: continue
                                progress = got?.total?.takeIf { it > 0 }?.let { (got.received.toFloat() / it).coerceIn(0f, 1f) } ?: if (got?.settingUp == true) 1f else progress
                            }
                        }
                        try { client!!.installProvider(p.id) } finally { watch.cancel(); progress = null }
                        changed()
                        "${p.name} is installed"
                    } }
                },
                modifier = Modifier.testTag("provider.install"),
                trailing = busyMark("install"),
            )
            progress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(start = 76.dp, end = 20.dp, bottom = 8.dp).testTag("provider.progress")) }
        }
        if (canSignIn && flow == null) SettingRow(
            "Sign in",
            if (p.signIn == SignIn.DeviceCode) "Approve this workspace with a code" else "Use your browser to sign in and return here",
            Icons.AutoMirrored.Rounded.Login,
            onClick = {
                if (p.signIn != SignIn.DeviceCode) returns.start(checkNotNull(client), p.id, provider = p.signIn)
                else run("signin") {
                    val started = client!!.startSignIn(p.id) ?: throw IllegalStateException()
                    when {
                        started.done -> { changed(); "${p.name} is signed in" }
                        started.waiting -> { flow = started; started.url?.let(::openPage); null }
                        else -> { note = Note(started.message ?: "Sign-in failed.", ok = false); null }
                    }
                }
            },
            modifier = Modifier.testTag("provider.signIn"),
            trailing = busyMark("signin"),
        )
        if (client != null && p.ready) {
            SettingRow(
                if (busy == "check") "Checking…" else "Check connection",
                "Send ${p.name} a one-line test message",
                Icons.Rounded.NetworkCheck,
                onClick = { run("check") { if (client.checkProvider(p.id).getOrThrow() == true) "${p.name} answered" else "${p.name} has no quick check, but it's ready" } },
                modifier = Modifier.testTag("provider.check"),
                trailing = busyMark("check"),
            )
            SettingRow(
                "Refresh models",
                "Ask ${p.name} for its current model list",
                Icons.Rounded.Refresh,
                onClick = { run("models") { val list = client.refreshProviderModels(p.id); if (list.isNotEmpty()) modelsRefreshed(list) else changed(); "Models refreshed" } },
                modifier = Modifier.testTag("provider.models"),
                trailing = busyMark("models"),
            )
        }
        p.docsUrl?.let { url ->
            SettingRow(
                if (p.keyed) "Get an API key" else "Documentation",
                Uri.parse(url).host ?: url,
                if (p.keyed) Icons.Rounded.Key else Icons.Rounded.Info,
                onClick = { openPage(url) },
                modifier = Modifier.testTag("provider.docs"),
            ) { Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (editable && p.ready && p.canSignOut) SettingRow(
            "Sign out",
            "Bots using ${p.name} stop answering until it's signed in again",
            Icons.AutoMirrored.Rounded.Logout,
            onClick = { if (busy == null) signingOut = true },
            modifier = Modifier.testTag("provider.signOut"),
            trailing = busyMark("signout"),
        )
    }
    if (signingOut) GlassDialog(
        "Sign out of ${p.name}?",
        "Bots using ${p.name} stop answering until it's signed in again.",
        onDismiss = { signingOut = false },
        confirm = DialogAction("Sign out", "provider.signOut.confirm", destructive = true) {
            signingOut = false
            run("signout") { client?.signOutProvider(p.id); changed(); "Signed out of ${p.name}" }
        },
        dismiss = DialogAction("Cancel") { signingOut = false },
    )
}

private fun explanation(ws: Workspace, p: Provider, connected: Boolean): String? = when {
    !connected -> "Connect to ${ws.saved.shown} to change its providers."
    p.readOnly -> "This provider is managed for you and can't be changed here."
    p.keyed && !p.ready -> "Adding a key creates a separate connection. Select it in your bot’s model settings."
    p.missing && !p.installable -> "Install ${p.name} on the computer first; the workspace can't install it by itself."
    p.signIn == SignIn.OnComputer && !p.ready -> "Sign in to ${p.name} in dusk bot on the computer. Its sign-in page returns to the computer itself, so it can't finish on a phone."
    else -> null
}

@Composable
private fun Header(p: Provider) {
    val scheme = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).background(if (p.ready) scheme.primaryContainer else scheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(p.icon(), null, Modifier.size(34.dp), tint = if (p.ready) scheme.onPrimaryContainer else scheme.onSecondaryContainer)
        }
        Spacer(Modifier.height(12.dp))
        Text(p.name, style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.background(if (p.ready) scheme.primaryContainer else scheme.surfaceContainerHigh, CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(8.dp).background(if (p.ready) scheme.primary else scheme.outline, CircleShape))
            Spacer(Modifier.width(8.dp))
            Text(p.need().heading, style = MaterialTheme.typography.labelLarge, color = if (p.ready) scheme.onPrimaryContainer else scheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun NoteCard(note: Note) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
            .background(if (note.ok) scheme.secondaryContainer else scheme.errorContainer, RoundedCornerShape(20.dp))
            .padding(16.dp)
            .testTag("provider.note"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (note.ok) Icons.Rounded.CheckCircle else Icons.Rounded.ErrorOutline, null, tint = if (note.ok) scheme.onSecondaryContainer else scheme.onErrorContainer)
        Spacer(Modifier.width(12.dp))
        Text(note.text, style = MaterialTheme.typography.bodyMedium, color = if (note.ok) scheme.onSecondaryContainer else scheme.onErrorContainer)
    }
}

/**
 * Adds another Claude or ChatGPT account to the workspace, each its own engine a bot can pick; it lands signed out, so
 * its page opens next for the sign-in.
 */
@Composable
private fun AddAccountSheet(ws: Workspace, onDismiss: () -> Unit, onAdded: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    var kind by remember { mutableStateOf(AccountKind.Claude) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    GlassSheet(onDismiss, tag = "providers.addSheet") { sheet ->
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add an account", style = MaterialTheme.typography.titleLarge)
            Text("Use more than one subscription: each account is its own engine your bots can pick.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                AccountKind.entries.forEachIndexed { i, k ->
                    SegmentedButton(kind == k, { kind = k }, SegmentedButtonDefaults.itemShape(i, AccountKind.entries.size), Modifier.testTag("providers.kind.${k.name}")) { Text(k.label) }
                }
            }
            OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().testTag("providers.accountName"), label = { Text("Account name (for example, Work)") }, singleLine = true)
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = {
                    val client = ws.client ?: run { problem = "Not connected"; return@Button }
                    if (name.isBlank()) { problem = "Give the account a name."; return@Button }
                    busy = true; problem = null
                    scope.launch {
                        try {
                            val newId = client.addAccount(kind, name) ?: throw IllegalStateException("The workspace didn't say which account it added.")
                            haptic(Haptic.CONFIRM)
                            sheet.close { onAdded(newId) }
                        } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = said(e) } finally { busy = false }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("providers.addSave"),
            ) { Text(if (busy) "Adding…" else "Add and sign in") }
        }
    }
}

@Composable
private fun ProviderKeyDialog(ws: Workspace, close: () -> Unit, added: (String) -> Unit) {
    var catalog by remember { mutableStateOf<List<KeyProvider>?>(null) }
    var selected by remember { mutableStateOf<KeyProvider?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(ws.client, retry) {
        problem = null
        try {
            catalog = checkNotNull(ws.client).keyProviders()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            problem = when {
                e is HttpError && e.status == 404 -> "This workspace lacks the model provider API. Update it to add keys."
                e is HttpError && e.status == 403 -> "This account cannot manage providers."
                else -> "Could not load providers. Check your connection."
            }
        }
    }
    val provider = selected
    if (provider == null) {
        GlassDialog("Choose provider", onDismiss = close, confirm = DialogAction("Cancel", onClick = close), scrollBody = true) {
            when {
                problem != null -> Empty("Providers unavailable", problem!!, Modifier.fillMaxWidth()) {
                    TextButton(onClick = { retry++ }) { Text("Try again") }
                }
                catalog == null -> Loading(Modifier.fillMaxWidth())
                catalog.isNullOrEmpty() -> Text("No supported providers accept a key on this workspace.")
                else -> catalog.orEmpty().forEach { entry ->
                    SettingRow(entry.label, onClick = { selected = entry })
                }
            }
        }
    } else {
        val fields = remember(provider) { androidx.compose.runtime.mutableStateMapOf<String, String>() }
        CredentialDialog(provider.label, "API key", "provider.key", close, validate = { key ->
            keyError(key) ?: provider.fields.firstOrNull { !it.optional && fields[it.id].isNullOrBlank() }
                ?.let { "Enter ${it.label}." }
        }, before = { enabled ->
            Text("This key will be sealed for ${ws.saved.shown}.")
            if (provider.fields.isNotEmpty()) Text("Only the API key is secret. Don’t include credentials in the other fields. Use HTTPS for remote URLs.")
            provider.fields.forEach { field ->
                OutlinedTextField(fields[field.id].orEmpty(), { fields[field.id] = it },
                    Modifier.fillMaxWidth().testTag("provider.${field.id}"), enabled = enabled, singleLine = true,
                    label = { Text(field.label + if (field.optional) " (optional)" else "") })
            }
        }) { key ->
            added(checkNotNull(ws.client).addProviderKey(provider.id, key, fields.toMap()))
        }
    }
}

/** Edit the fields `PATCH /api/instances/:id` accepts for this provider; only changed fields are sent. */
@Composable
private fun ProviderEditSheet(
    ws: Workspace, p: Provider, client: WorkspaceClient,
    onDismiss: () -> Unit, onSaved: (List<Provider>) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    var name by remember(p.id) { mutableStateOf(p.name) }
    var cli by remember(p.id) { mutableStateOf(p.cli.orEmpty()) }
    var configDir by remember(p.id) { mutableStateOf(p.configDir.orEmpty()) }
    var tools by remember(p.id) { mutableStateOf<Boolean?>(null) }
    var replyWait by remember(p.id) { mutableStateOf(p.replyWaitMinutes?.toString().orEmpty()) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val canRename = p.driver in setOf("claudeAgent", "codex")
    GlassSheet(onDismiss, tag = "provider.editSheet") { sheet ->
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Edit ${p.name}", style = MaterialTheme.typography.titleLarge)
            if (canRename) OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().testTag("provider.edit.name"),
                label = { Text("Account name") }, singleLine = true)
            OutlinedTextField(cli, { cli = it.take(4096) }, Modifier.fillMaxWidth().testTag("provider.edit.cli"),
                label = { Text("CLI path (blank = default${p.cliDefault?.let { ": $it" }.orEmpty()})") }, singleLine = true)
            if (p.isClaude) OutlinedTextField(configDir, { configDir = it.take(4096) }, Modifier.fillMaxWidth().testTag("provider.edit.configDir"),
                label = { Text("Config directory") }, singleLine = true)
            if (p.toolsEditable) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Tools", style = MaterialTheme.typography.bodyLarge)
                    Text("Let this provider call tools. Leave untouched to keep the workspace setting.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Switch(checked = tools ?: true, onCheckedChange = { tools = it }, modifier = Modifier.testTag("provider.edit.tools"))
            }
            if (p.isOpenAiCompat) OutlinedTextField(replyWait, { replyWait = it.filter(Char::isDigit).take(2) },
                Modifier.fillMaxWidth().testTag("provider.edit.replyWait"),
                label = { Text("Reply wait minutes (1-60, blank = default)") }, singleLine = true)
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                val wait = replyWait.toIntOrNull()
                if (p.isOpenAiCompat && replyWait.isNotBlank() && (wait == null || wait !in 1..60)) {
                    problem = "Reply wait must be 1 to 60 minutes."; return@Button
                }
                val edit = ProviderEdit(
                    cli = cli.trim().takeIf { it != p.cli.orEmpty() },
                    displayName = name.trim().takeIf { canRename && it.isNotEmpty() && it != p.name },
                    configDir = configDir.trim().takeIf { p.isClaude && it.isNotEmpty() && it != p.configDir.orEmpty() },
                    tools = tools,
                    replyWaitMinutes = wait?.takeIf { p.isOpenAiCompat && it != p.replyWaitMinutes },
                    clearReplyWait = p.isOpenAiCompat && replyWait.isBlank() && p.replyWaitMinutes != null,
                )
                if (edit.empty) { problem = "Nothing changed."; return@Button }
                busy = true; problem = null
                scope.launch {
                    try {
                        val list = client.editProvider(p.id, edit)
                        haptic(Haptic.CONFIRM)
                        sheet.close { onSaved(list) }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { problem = said(e) } finally { busy = false }
                }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("provider.edit.save")) {
                Text(if (busy) "Saving…" else "Save")
            }
        }
    }
}

/** Add (or replace) an OpenAI-compatible endpoint: name, base URL, key, optional model ids. */
@Composable
private fun EndpointSheet(ws: Workspace, onDismiss: () -> Unit, replacing: Provider? = null, onAdded: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    var name by remember { mutableStateOf(replacing?.name.orEmpty()) }
    var url by remember { mutableStateOf(replacing?.url.orEmpty()) }
    var key by remember { mutableStateOf("") }
    var models by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    GlassSheet(onDismiss, tag = "providers.endpointSheet") { sheet ->
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (replacing == null) "Add endpoint" else "Replace endpoint", style = MaterialTheme.typography.titleLarge)
            Text("The key goes only to ${ws.saved.shown} over its existing connection and is not stored on this phone." +
                if (replacing != null) " This creates a new endpoint; pick it for your bots, then remove the old one." else "",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(name, { name = it.take(80) }, Modifier.fillMaxWidth().testTag("endpoint.name"),
                label = { Text("Display name") }, singleLine = true)
            OutlinedTextField(url, { url = it.take(512) }, Modifier.fillMaxWidth().testTag("endpoint.url"),
                label = { Text("Base URL (https://…/v1)") }, singleLine = true)
            OutlinedTextField(key, { key = it }, Modifier.fillMaxWidth().testTag("endpoint.key"),
                label = { Text("API key") }, singleLine = true,
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
            OutlinedTextField(models, { models = it }, Modifier.fillMaxWidth().testTag("endpoint.models"),
                label = { Text("Model ids, comma separated (optional)") }, singleLine = true)
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
            Button(onClick = {
                val client = ws.client ?: run { problem = "Not connected"; return@Button }
                if (name.isBlank() || url.isBlank() || key.isBlank()) {
                    problem = "Enter a display name, a base URL and an API key."; return@Button
                }
                busy = true; problem = null
                scope.launch {
                    try {
                        val id = client.addOpenAiCompatEndpoint(name, url, key, models.split(","))
                        key = ""
                        haptic(Haptic.CONFIRM)
                        sheet.close { onAdded(id) }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { problem = said(e) } finally { busy = false }
                }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(52.dp).testTag("endpoint.save")) {
                Text(if (busy) "Adding…" else if (replacing == null) "Add endpoint" else "Add replacement")
            }
        }
    }
}
