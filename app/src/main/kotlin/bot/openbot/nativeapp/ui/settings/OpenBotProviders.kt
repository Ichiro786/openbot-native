package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import bot.openbot.nativeapp.protocol.CallbackValidation
import bot.openbot.nativeapp.protocol.hasLoopback
import bot.openbot.nativeapp.protocol.validateCallback
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// Load sections independently so a missing optional route doesn't hide the provider list.
@Composable
private fun <T : Any> providerRead(label: String, revision: Long, session: IntegrationSession,
    poll: (T) -> Boolean = { false }, read: suspend (IntegrationSession) -> T): T? {
    var retry by remember { mutableIntStateOf(0) }
    var value by remember { mutableStateOf<T?>(null) }
    var error by remember(revision, retry) { mutableStateOf<String?>(null) }
    ResumedReadEffect(revision, retry, session) {
        if (value == null && !session.offline) {
            try { value = session.cached?.let { read(it) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
        try {
            while (true) {
                val next = read(session)
                value = next
                if (session.offline || !poll(next)) break
                delay(2500)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (e is RpcFailure.Http && e.status in setOf(401, 403, 404)) value = null
            error = integrationError(e)
        }
    }
    if (error != null) SettingRow("$label unavailable", error) {
        TextButton(onClick = { retry++ }) { Text("Retry") }
    }
    else if (value == null && label == "Providers") SettingsSkeleton(4)
    return value
}

internal class ProviderSignInViewModel : ViewModel() {
    var login by mutableStateOf<ProviderLogin?>(null)
    var relay by mutableStateOf<String?>(null)
}

private class ProviderChange(val title: String, val destructive: Boolean, val run: suspend () -> Unit)

@Composable
internal fun OpenBotProviders(
    session: IntegrationSession, revision: Long, workspace: String? = null, onBack: () -> Unit = {},
    id: String? = null, placeId: String = session.apiUrl,
    pendingLogin: MutableState<String?> = remember(placeId, id) { mutableStateOf(null) }, open: (String) -> Unit,
) {
    val api = remember(session) { ProviderAdmin(session) }
    var refresh by remember { mutableLongStateOf(0) }
    val version = revision + refresh
    var confirm by remember { mutableStateOf<ProviderChange?>(null) }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    // Persist only the workspace binding and opaque account ID. Never save OAuth URLs or codes.
    var pending by pendingLogin
    val binding = "$placeId/$id/"
    val pendingPaste = pending?.takeIf { it.startsWith(binding) }?.removePrefix(binding)
    val authSession = viewModel<ProviderSignInViewModel>(key = binding)
    var login by authSession::login
    var relay by authSession::relay
    fun started(auth: ProviderLogin?) {
        login = auth
        pending = if (auth?.paste == true) binding + auth.account.orEmpty() else null
        refresh++
    }
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<ProviderEndpoint?>(null) }
    var choosingKey by remember { mutableStateOf(false) }
    var accountKey by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<ProviderAccount?>(null) }
    var keyFor by remember { mutableStateOf<ProviderStatus?>(null) }
    val scope = rememberCoroutineScope()
    fun submit(run: suspend () -> Unit) {
        if (busy) return
        if (session.offline) { issue = "Changes are available when the server reconnects."; return }
        busy = true
        issue = null
        scope.launch {
            try { run() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { issue = integrationError(e) }
            finally { busy = false }
        }
    }
    fun change(title: String, destructive: Boolean = false, run: suspend () -> Unit) {
        if (!busy) confirm = ProviderChange(title, destructive, run)
    }
    fun restarted(result: String) {
        note = if (result == "skipped-busy") "Saved. The server is busy and will apply the change later." else null
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("providers")) {
        GlassTopBar(if (id == null) "Providers" else "Provider", onBack, subtitle = workspace) {
            IconButton(onClick = { issue = null; note = null; refresh++ }, enabled = !busy,
                modifier = Modifier.testTag("providers.refresh")) { Icon(Icons.Rounded.Refresh, "Refresh") }
        }
        issue?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.error) }
        note?.let { Text(it, Modifier.padding(horizontal = 20.dp)) }
        if (session.offline) Text("Offline · saved data", Modifier.padding(horizontal = 20.dp),
            style = MaterialTheme.typography.labelMedium)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        val rows = providerRead("Providers", version, session) { ProviderAdmin(it).status() } ?: return@Column
        val disabled = if (api.usage) providerRead("Provider settings", version, session) { ProviderAdmin(it).disabled().toSet() } else emptySet()
        val default = if (api.defaults) providerRead("Default provider", version, session) { ProviderAdmin(it).defaultProvider() } else null
        if (id == null) {
            val endpoints = providerRead("Custom endpoints", version, session) { ProviderAdmin(it).endpoints() }
            val keyed = rows.filter { api.acceptsKey(it.id) }
            if (choosingKey) GlassDialog("Choose a provider", onDismiss = { choosingKey = false }, scrollBody = true,
                confirm = DialogAction("Cancel") { choosingKey = false }) {
                keyed.forEach { provider ->
                    SettingRow(provider.name, provider.id, onClick = {
                        choosingKey = false
                        open(provider.id)
                    }, leading = { BrandLogo(provider.id, provider.name) })
                }
            }
            var query by remember { mutableStateOf("") }
            val list = androidx.compose.foundation.lazy.rememberLazyListState()
            val scrolling = searchHeader(list, query) {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    singleLine = true, shape = MaterialTheme.shapes.extraLarge, label = { Text("Search providers") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) })
            }
            val matches = rows.filter { it.name.contains(query.trim(), true) || it.id.contains(query.trim(), true) }
            LaunchedEffect(query) { list.scrollToItem(0) }
            LazyColumn(scrolling.weight(1f), state = list, contentPadding = contentPadding) {
                if (query.isBlank()) item {
                    if (default != null) SettingRow("Server default",
                        listOfNotNull(default.provider, default.model).joinToString(" · ").ifBlank { "Automatic" }, Icons.Rounded.Star)
                    if (!session.offline && keyed.isNotEmpty()) SettingRow("Add API key", "Choose a provider to add or replace its key",
                        Icons.Rounded.Key, { choosingKey = true }, Modifier.testTag("providers.key"))
                    if (!session.offline && endpoints != null) SettingRow("Add OpenAI-compatible endpoint", "Base URL, models and optional API key",
                        Icons.Rounded.Add, { adding = true }, Modifier.testTag("providers.endpoint"))
                    if (rows.isEmpty()) Empty("No providers yet", "Refresh after connecting a provider on the server.") {
                        FilledTonalButton({ refresh++ }, enabled = !busy) { Text("Refresh") }
                    }
                }
                if (matches.isEmpty() && query.isNotBlank()) item { SettingRow("No matching providers") }
                items(matches, key = { it.id }) { row ->
                    val state = if (disabled?.contains(row.id) == true) "Disabled" else row.state.replace('-', ' ')
                    SettingRow(row.name, state, onClick = { open(row.id) }, modifier = Modifier.testTag("provider.${row.id}"),
                        leading = { BrandLogo(row.id, row.name) }) {
                        if (api.acceptsKey(row.id)) Text("API key", style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (query.isBlank() && !endpoints.isNullOrEmpty()) {
                    item { SectionLabel("Custom endpoints") }
                    items(endpoints) { endpoint ->
                        SettingRow(endpoint.name, "${endpoint.harness} · ${endpoint.models.size} models\n${endpoint.models.keys.joinToString()}",
                            Icons.Rounded.Terminal, if (api.editable) ({ editing = endpoint }) else null) {
                            IconButton(onClick = {
                                change("Delete ${endpoint.name} from this server?", true) { restarted(api.deleteEndpoint(endpoint.id)) }
                            }, enabled = !busy) { Icon(Icons.Rounded.Delete, "Delete ${endpoint.name}") }
                        }
                    }
                }
            }
        } else {
            val row = rows.find { it.id == id }
            if (row == null) {
                Empty("Provider unavailable", "This server no longer lists the provider.")
                return@Column
            }
            val off = disabled?.contains(id)
            val ready = row.state == "available" && off == false
            val accounts = if (api.accounts) providerRead("Accounts", version, session) { ProviderAdmin(it).accounts(id) } else null
            val pool = if (!accounts.isNullOrEmpty() && api.pools && !session.offline)
                providerRead("Active account", version, session) { ProviderAdmin(it).inUse(id).orEmpty() } else null
            val usage = if (!accounts.isNullOrEmpty()) providerRead("Account usage", version, session) { ProviderAdmin(it).usageByAccount(id) } else null
            val agents = if (!accounts.isNullOrEmpty()) providerRead("Account assignments", version, session) {
                it.editors().agents().filter { it.text("provider") == id }
            } else null
            val keyState = if (api.acceptsKey(id)) providerRead("API key", version, session) { ProviderAdmin(it).keyState(id) } else null
            val runtime = if (api.runtimeSupport) providerRead("Runtime", version, session,
                poll = { it[id]?.phase in setOf("downloading", "finishing") }) { ProviderAdmin(it).runtimes() }?.get(id) else null
            val models = if (off == false) providerRead("Models", version, session) {
                if (api.visibility) ProviderAdmin(it).visibility(id) else {
                    val ids = it.editors().models().filter { it.provider == id }.map { it.model }
                    ProviderVisibility(ids.associateWith { it }, ids, false)
                }
            } else null
            val shown = remember(models) { models?.shown.orEmpty().toSet() }
            LazyColumn(Modifier.weight(1f), contentPadding = contentPadding) {
                item {
                    SettingRow(row.name, row.state.replace('-', ' '), leading = { BrandLogo(row.id, row.name) }) {
                        if (api.usage && off != null && id != "acp") Switch(!off, enabled = !busy,
                            modifier = Modifier.semantics { contentDescription = "Use ${row.name}" }, onCheckedChange = { on ->
                            change(if (on) "Enable ${row.name}?" else "Disable ${row.name} for all bots?", !on) {
                                api.setEnabled(id, on)
                            }
                        })
                    }
                    if (runtime != null) {
                        val action = when {
                            runtime.phase == "downloading" -> "Cancel download"
                            runtime.phase == "finishing" -> null
                            runtime.phase == "download-error" -> "Retry download"
                            runtime.phase == "not-downloaded" && row.state !in setOf("available", "sign-in-required") -> "Install"
                            runtime.available != null && runtime.version != runtime.available -> "Update to ${runtime.available}"
                            else -> null
                        }
                        val status = listOfNotNull(runtime.version, runtime.phase.replace('-', ' '),
                            runtime.progress?.let { "$it%" }).joinToString(" · ")
                        SettingRow("Managed runtime", status, Icons.Rounded.Download) {
                            if (action != null) TextButton(onClick = {
                                change("$action · ${row.name}?") { api.downloadRuntime(id, runtime.phase == "downloading") }
                            }, enabled = !busy) { Text(action) }
                            else if (runtime.phase != "finishing" && id != "hermes")
                                TextButton(onClick = { submit { api.checkUpdates() } }, enabled = !busy) { Text("Check updates") }
                        }
                    }
                    if (api.canLogin(id) && off != true && row.state in setOf("sign-in-required", "available"))
                        SettingRow("Sign in with ${row.name}", "Continue in your browser", Icons.AutoMirrored.Rounded.Login, {
                            submit { started(api.startLogin(id)) }
                        })
                    else if (api.relayPath(id) == null && (row.state == "sign-in-required" || runtime == null && row.state in setOf("not-installed","outdated")))
                        SettingRow("For installation or browser sign-in, open OpenBot on the server.")
                    if (api.relayPath(id) != null && off != true && !session.offline) {
                        SettingRow("Browser sign-in", "Return with the local callback address", Icons.Rounded.OpenInBrowser,
                            { submit { relay = api.startRelay(id) } })
                    }
                    if (keyState != null) {
                        SettingRow(if (keyState == "missing") "Add API key" else "Replace API key", "Key status · $keyState",
                            Icons.Rounded.Key, { keyFor = row }, Modifier.testTag("providers.key")) {
                            if (id != "codex" && keyState != "missing") TextButton(enabled = !busy, onClick = {
                                change("Remove the API key for ${row.name}?", true) { api.setKey(id, null) }
                            }) { Text("Remove") }
                        }
                    }
                    if (api.canAddAccount(id) && off != true && !session.offline)
                        SettingRow("Add ${row.name} account", "Authorize in your browser", Icons.Rounded.PersonAdd,
                            { submit { started(api.startAccount(id)) } })
                    if (!accounts.isNullOrEmpty()) {
                        SectionLabel("Accounts")
                        accounts.forEachIndexed { index, account ->
                            val name = account.label ?: if (account.id == "default") "Primary account" else "Account ${index + 1}"
                            SettingRow(name, listOfNotNull("In use".takeIf { account.id == pool }, account.state, usage?.get(account.id)?.takeIf { it.isNotEmpty() }?.let { "Used $it" }).joinToString(" · "), Icons.Rounded.Person) {
                                IconButton(onClick = { rename = account }, enabled = !busy) {
                                    Icon(Icons.Rounded.Edit, "Rename $name")
                                }
                                if (api.removable(id, account.id)) IconButton(enabled = !busy, onClick = {
                                    change("Remove $name from ${row.name}?", true) { api.removeAccount(id, account.id) }
                                }) { Icon(Icons.Rounded.Delete, "Remove $name") }
                            }
                        }
                        agents.orEmpty().forEach { agent ->
                            val current = accounts.find { agent.string("id") in it.assigned }?.id ?: agent.text("providerAccountId")
                            val bot = agent.string("name")
                            SettingRow(bot, accounts.find { it.id == current }?.label ?: current ?: "Automatic · server default") {
                                var expanded by remember(agent) { mutableStateOf(false) }
                                Box {
                                    TextButton(onClick = { expanded = true }, enabled = !busy) { Text("Assign") }
                                    DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
                                        for (account in listOf(null) + accounts) {
                                            val label = account?.label ?: account?.id ?: "Automatic"
                                            DropdownMenuItem(text = { Text(label) }, enabled = current != account?.id,
                                                onClick = {
                                                    expanded = false
                                                    change("Use $label for $bot?") { api.assign(agent.string("id"), account?.id) }
                                                })
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (api.canAddAccountKey(id) && off == false) SettingRow("Add account with API key",
                        icon = Icons.Rounded.Add, onClick = { accountKey = true; keyFor = row })
                    if (default?.provider == id) SettingRow("Server default", default.model ?: "Automatic model", Icons.Rounded.Star)
                    if (default != null && ready && (default.provider != id || default.model != null)) {
                        SettingRow("Use as server default", "Choose the model automatically", Icons.Rounded.StarBorder, {
                            change("Use ${row.name} as the server default?") { api.setDefault(id, null) }
                        })
                    }
                    if (models != null) {
                        SectionLabel(if (api.visibility) "Models shown in pickers" else "Available models")
                        if (!api.visibility) SettingRow("Model visibility is unavailable on this server.")
                        if (models.models.isEmpty()) SettingRow("No models reported for this provider")
                        if (models.changed) TextButton(onClick = {
                            change("Restore the server’s model visibility defaults?") { api.setVisibility(id, null) }
                        }, enabled = !busy) { Text("Reset visibility") }
                    }
                }
                if (models != null) items(models.models.keys.toList(), key = { it }) { model ->
                    val selected = model in shown
                    val name = models.models.getValue(model)
                    SettingRow(name, model.takeIf { it != name }, onClick = if (selected && ready && default != null) ({
                        change("Make $name the server default for new bots?") { api.setDefault(id, model) }
                    }) else null) {
                        if (selected && ready && default != null) {
                            val active = default.provider == id && default.model == model
                            Icon(if (active) Icons.Rounded.Star else Icons.Rounded.StarBorder,
                                if (active) "Server default" else "Set as server default")
                        }
                        if (api.visibility) Checkbox(selected, enabled = !busy,
                            modifier = Modifier.semantics { contentDescription = "Show $name in model pickers" }, onCheckedChange = { show ->
                            change(if (show) "Show $name in model pickers?" else "Hide $name from model pickers?") {
                                api.setVisibility(id, if (show) models.shown + model else models.shown - model)
                            }
                        })
                    }
                }
            }
        }
    }

    confirm?.let { action ->
        GlassDialog(action.title, onDismiss = { confirm = null },
            confirm = DialogAction("Confirm", destructive = action.destructive) {
                confirm = null
                submit(action.run)
            }, dismiss = DialogAction("Cancel") { confirm = null })
    }

    relay?.let { flow ->
        GlassDialog("Browser sign-in", onDismiss = { relay = null }, confirm = DialogAction("Close") { relay = null },
            scrollBody = true) {
            RelayReturn(
                peer = session,
                id = flow,
                busy = busy,
                run = ::submit,
                close = { relay = null },
                label = id.orEmpty().ifBlank { "provider" },
                onRestart = if (id != null && api.relayPath(id) != null) ({ submit { relay = api.startRelay(id) } }) else null,
            ) { refresh++ }
            issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (id != null && (login != null || pendingPaste != null)) {
        val auth = login
        val account = auth?.account ?: pendingPaste?.takeIf { it.isNotEmpty() }
        val paste = pendingPaste != null
        var code by remember(auth) { mutableStateOf("") }
        var showInAppAuth by remember(auth) { mutableStateOf(false) }
        var useExternal by remember(auth) { mutableStateOf(false) }
        val authUrl = auth?.url?.toString()
        val loopback = remember(authUrl) { hasLoopback(authUrl) }
        ResumedReadEffect(auth, paste, session) {
            if (auth != null && !paste && !session.offline) {
                while (true) {
                    val connected = try {
                        if (account != null) api.accountConnected(id, account)
                        else api.status().any { it.id == id && it.state == "available" }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: RpcFailure.Http) {
                        if (e.status in setOf(401, 403, 404, 409)) {
                            issue = integrationError(e)
                            break
                        }
                        false
                    } catch (_: java.io.IOException) { false }
                    if (connected) {
                        started(null)
                        break
                    }
                    delay(2500)
                }
            }
        }
        if (showInAppAuth && authUrl != null) {
            InAppAuthSheet(
                title = "Sign in to $id",
                authorizationUrl = authUrl,
                requireState = false,
                onIntercepted = { valid ->
                    showInAppAuth = false
                    submit {
                        api.finishLogin(id, valid.callbackUrl, account)
                        code = ""
                        started(null)
                    }
                },
                onFallbackToBrowser = {
                    showInAppAuth = false
                    useExternal = true
                    if (!openBrowserTab(context, authUrl)) issue = "No browser could open the sign-in link."
                },
                onDismiss = {
                    showInAppAuth = false
                    useExternal = true
                },
            )
        }
        val cancel = {
            code = ""
            started(null)
            if (!session.offline) submit { api.finishLogin(id, null, account) }
        }
        GlassDialog("Sign in to $id", onDismiss = {}, dismissible = false, scrollBody = true,
            confirm = DialogAction(if (paste) "Submit" else "Check status", enabled = !busy && (!paste || code.isNotBlank())) {
                submit {
                    if (paste) {
                        val trimmed = code.trim()
                        if (authUrl != null && ':' in trimmed) {
                            when (val validated = validateCallback(authUrl, trimmed, requireState = false)) {
                                is CallbackValidation.Valid -> api.finishLogin(id, validated.callbackUrl, account)
                                is CallbackValidation.Invalid -> {
                                    issue = validated.message
                                    return@submit
                                }
                            }
                        } else {
                            api.finishLogin(id, trimmed, account)
                        }
                        code = ""
                    } else {
                        val connected = if (account != null) api.accountConnected(id, account)
                            else api.status().any { it.id == id && it.state == "available" }
                        if (!connected) {
                            issue = "Waiting for browser authorization."
                            return@submit
                        }
                    }
                    started(null)
                }
            }, dismiss = DialogAction("Cancel", enabled = !busy, onClick = cancel)) {
            if (auth != null) {
                Text("Authorize $id for this server.")
                auth.code?.let { deviceCode ->
                    Text("Enter this device code: $deviceCode")
                    TextButton(onClick = { clipboard.setText(AnnotatedString(deviceCode)) }) { Text("Copy code") }
                }
                if (loopback && !useExternal) {
                    Button(onClick = { showInAppAuth = true }, enabled = !busy) { Text("Sign in in app") }
                    TextButton(onClick = {
                        useExternal = true
                        if (!openBrowserTab(context, authUrl)) issue = "No browser could open the sign-in link."
                    }, enabled = !busy) { Text("Open in browser") }
                } else {
                    TextButton(onClick = {
                        if (!openBrowserTab(context, authUrl)) issue = "No browser could open the sign-in link."
                    }, enabled = !busy) { Text("Open browser") }
                }
            }
            if (paste) {
                if (loopback) {
                    Text("If the browser shows a localhost / 127.0.0.1 error, copy the full URL from the address bar and paste it here.")
                }
                SecretField(code, { code = it.take(4096); issue = null }, if (loopback) "Callback URL or code" else "Authorization code", enabled = !busy)
            }
            issue?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    }
    if (id != null) rename?.let { account ->
        var label by remember(account) { mutableStateOf(account.label.orEmpty()) }
        GlassDialog("Rename account", onDismiss = { rename = null },
            confirm = DialogAction("Save", enabled = label.trim().length <= 60) {
                rename = null
                submit { api.renameAccount(id, account.id, label) }
            }, dismiss = DialogAction("Cancel") { rename = null }) {
            DialogField(label, { label = it }, "Account name")
            Text("Leave blank to use the default name.")
        }
    }
    keyFor?.let { provider ->
        CredentialDialog(if (accountKey) "Add ${provider.name} account" else provider.name,
            "API key", "provider.key", { keyFor = null; accountKey = false },
            validate = { if (it.trim().length in 1..512) null else "Enter a key of up to 512 characters." },
            before = { Text("This key will be stored on the OpenBot server.") }) {
            saveCredential { if (accountKey) api.connectKey(provider.id, it) else api.setKey(provider.id, it) }
        }
    }
    if (adding || editing != null) EndpointDialog(api, editing, { adding = false; editing = null }, ::restarted)
}

private suspend fun saveCredential(block: suspend () -> Unit) {
    try { block() }
    catch (e: CancellationException) { throw e }
    catch (e: Exception) { throw CredentialProblem(integrationError(e)) }
}

@Composable
private fun EndpointDialog(api: ProviderAdmin, saved: ProviderEndpoint?, close: () -> Unit, done: (String) -> Unit) {
    var id by remember { mutableStateOf(saved?.id.orEmpty()) }
    var name by remember { mutableStateOf(saved?.name.orEmpty()) }
    var url by remember { mutableStateOf(saved?.baseUrl.orEmpty()) }
    var models by remember { mutableStateOf(saved?.models?.keys?.joinToString("\n").orEmpty()) }
    CredentialDialog(if (saved == null) "Add endpoint" else "Edit endpoint",
        if (saved?.hasApiKey == true) "Leave blank to keep key" else "API key (optional)", "endpoint", close,
        validate = {
            when {
                id.isBlank() || name.isBlank() || url.isBlank() || models.isBlank() -> "Enter an ID, name, URL and at least one model."
                saved?.hasApiKey == true && url.trim() != saved.baseUrl && it.isBlank() -> "Enter a new key for the new URL."
                else -> null
            }
        }, before = { enabled ->
            OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().testTag("endpoint.name"),
                enabled = enabled, label = { Text("Display name") }, singleLine = true)
            OutlinedTextField(id, { id = it }, Modifier.fillMaxWidth().testTag("endpoint.id"),
                enabled = enabled && saved == null, label = { Text("ID (lowercase letters, digits, - or _)") }, singleLine = true)
            OutlinedTextField(url, { url = it }, Modifier.fillMaxWidth().testTag("endpoint.url"),
                enabled = enabled && saved?.hasHeaders != true, label = { Text("Base URL without credentials") }, singleLine = true)
            if (saved?.hasHeaders == true) Text("Manage this URL and its private headers on the server.")
            if (url.trim().startsWith("http:", true)) Text("HTTP sends data and any key without encryption. Use HTTPS for remote servers.")
            OutlinedTextField(models, { models = it }, Modifier.fillMaxWidth().testTag("endpoint.models"),
                enabled = enabled, label = { Text("Model IDs, one per line") }, maxLines = 5)
        }) { key ->
        saveCredential {
            done(api.saveEndpoint(id.trim(), name, url.trim(), key, models.lines().map(String::trim).filter(String::isNotBlank), saved))
        }
    }
}
