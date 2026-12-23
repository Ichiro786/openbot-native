package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.viewmodel.compose.viewModel
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.CallbackValidation
import bot.openbot.nativeapp.protocol.MAX_RETURN_LENGTH
import bot.openbot.nativeapp.protocol.hasLoopback
import bot.openbot.nativeapp.protocol.safeAuthorizationUrl
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class AppPage(val ws: Workspace, peer: IntegrationSession, private val scope: CoroutineScope) {
    var peer by mutableStateOf(peer)
    var revision by mutableLongStateOf(0)
    var refreshTick by mutableLongStateOf(0)
    var upstream = 0L
    var busy by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
    var confirm by mutableStateOf<DialogAction?>(null)
    var warning by mutableStateOf("")

    fun run(block: suspend () -> Unit) {
        if (busy) return
        if (peer.offline) { notice = "Changes are available when the server reconnects."; return }
        busy = true
        notice = null
        scope.launch {
            try { block(); revision++ }
            catch (e: CancellationException) { throw e }
            catch (e: McpTestFailure) { notice = e.safeReason }
            catch (e: Exception) { notice = integrationError(e) }
            finally { busy = false }
        }
    }

    fun remove(message: String, block: suspend () -> Unit) {
        warning = message
        confirm = DialogAction("Remove", destructive = true) { confirm = null; run(block) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun OpenBotAppPage(ws: Workspace, title: String, onBack: () -> Unit, collapsing: Boolean = false, content: @Composable (AppPage) -> Unit) {
    IntegrationPage(ws, title, onBack, showCache = true) { peer, revision ->
        val scope = rememberCoroutineScope()
        val page = remember { AppPage(ws,peer,scope).also { it.upstream = revision } }
        SideEffect { page.peer = peer }
        LaunchedEffect(revision, peer) {
            if (page.upstream != revision) { page.upstream = revision; page.revision++ }
        }
        val scroll = if (collapsing) TopAppBarDefaults.exitUntilCollapsedScrollBehavior() else null
        val modifier = if (scroll == null) Modifier else Modifier.nestedScroll(scroll.nestedScrollConnection)
        Column(modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            val refresh: @Composable () -> Unit = {
                IconButton({ page.refreshTick++; page.revision++ }, enabled = !page.busy) { Icon(Icons.Rounded.Refresh,"Refresh") }
            }
            if (scroll == null) GlassTopBar(title, onBack, subtitle = ws.saved.shown, actions = refresh)
            else MediumTopAppBar(
                title = { Text(title) },
                navigationIcon = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, Modifier.testTag("back")) },
                actions = { refresh() },
                scrollBehavior = scroll,
            )
            if (peer.offline) Text("Offline · saved data", Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (page.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            page.notice?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary) }
            Column(Modifier.weight(1f).clipToBounds()) { content(page) }
        }
        page.confirm?.let { action ->
            GlassDialog("Confirm removal", { page.confirm = null }, action, DialogAction("Cancel") { page.confirm = null }) {
                Text(page.warning)
            }
        }
    }
}

@Composable
internal fun <T : Any> AppData(
    page: AppPage,
    load: suspend IntegrationSession.() -> T,
    observe: (suspend IntegrationSession.((T) -> Unit) -> Unit)? = null,
    content: @Composable (T) -> Unit,
) {
    var data by remember { mutableStateOf<T?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(page.revision, page.peer) {
        error = null
        val peer = page.peer
        if (peer.offline && data != null && observe == null) return@LaunchedEffect
        if (data == null && !peer.offline) {
            try { data = peer.cached?.let { load(it) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
        try {
            if (observe == null) data = load(peer)
            else observe(peer) { data = it }
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (e is RpcFailure.Http && e.status in setOf(401, 403, 404)) data = null
            error = integrationError(e)
        }
    }
    val value = data
    when {
        value != null -> {
            error?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
            content(value)
        }
        error != null -> Empty("Couldn’t load apps", error.orEmpty()) {
            TextButton({ page.revision++ }) { Text("Try again") }
        }
        else -> SettingsSkeleton(3)
    }
}

internal suspend fun IntegrationSession.plugins() = withContext(Dispatchers.Default) {
    pluginCatalog(catalog("/v1/plugins/catalog"), "plugin-catalog-v1" in offered)
}

// A catalog outage must leave installed servers accessible, and vice versa.
private suspend fun <T> optionalAppRead(load: suspend () -> T): T? = try { load() }
catch (e: CancellationException) { throw e }
catch (_: Exception) { null }

@Composable
internal fun OpenBotPlugins(page: AppPage, openApp: (String) -> Unit, openMcp: () -> Unit, openTemplates: () -> Unit) {
    val connectors = connectorSummaries(page)
    AppData<Pair<List<CatalogPlugin>?, List<McpRow>?>>(page, {
        coroutineScope {
            val directory = async { optionalAppRead { plugins() } }
            val servers = optionalAppRead { mcpConfigs() }
            val plugins = directory.await()
            plugins to servers?.map { McpRow(it, plugins.orEmpty()) }
        }
    }) { (plugins,servers) ->
        if (plugins == null) SettingRow("Plugin directory unavailable", "Tap to retry", Icons.Rounded.Refresh, { page.revision++ })
        PluginList(plugins.orEmpty(), servers, openApp, openMcp, openTemplates, connectors)
    }
}

@Composable
internal fun PluginList(plugins: List<CatalogPlugin>, servers: List<McpRow>?, openApp: (String) -> Unit,
    openMcp: () -> Unit, openTemplates: () -> Unit, connectors: Map<String,ConnectorSummary>) {
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("all") }
    val focus = LocalFocusManager.current
    val filters = rememberLazyListState()
    val list = rememberLazyListState()
    LaunchedEffect(query, category) {
        list.scrollToItem(0)
        if (category == "all") filters.scrollToItem(0)
    }
    val reduced = LocalOpenBot.current.reducedMotion
    val categories = remember(plugins) { listOf("all","connected","connectors") + plugins.map { it.info.string("category") }.distinct().sorted() }
    val installed = remember(plugins,servers) { plugins.filter { servers != null && it.installed(servers) }.toSet() }
    val custom = remember(plugins,servers) { servers.orEmpty().filter { it.apps.isEmpty() } }
    val matches = plugins.filter { plugin ->
        (category == "all" || category == plugin.info.text("category") || category == "connected" && plugin in installed) &&
            listOf("name","tagline","creatorName","description").any { plugin.info.string(it).contains(query.trim(),true) }
    }.sortedByDescending { it in installed }
    val extras = custom.filter { category in listOf("all","connected") && it.name.contains(query.trim(),true) }
    val accounts = connectorLabels.keys.filter { id ->
        val summary = connectors[id]
        summary != null && (category in listOf("all","connectors") || category == "connected" && summary.installed) &&
            connectorLabels.getValue(id).contains(query.trim(),true)
    }
    Column(Modifier.fillMaxSize().testTag("plugins")) {
        val scrolling = searchHeader(list, query) {
            Column {
                OutlinedTextField(query,{ query = it },Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("plugins.search"),
                    placeholder = { Text("Search apps and MCP", maxLines = 1) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { focus.clearFocus() }), leadingIcon = { Icon(Icons.Rounded.Search,null) },
                    singleLine = true, shape = MaterialTheme.shapes.extraLarge)
                LazyRow(state = filters, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp)) {
                    items(categories) { cat ->
                        FilterChip(category == cat, { focus.clearFocus(); category = cat }, { Text(when (cat) {
                            "all","connected" -> categoryLabel(cat)
                            "data-analytics" -> "Data & Analytics"
                            else -> cat.replaceFirstChar { it.uppercase() }
                        }) },Modifier.testTag("plugins.cat.$cat"))
                    }
                }
            }
        }
        LazyColumn(
            scrolling.weight(1f).clipToBounds().testTag("plugins.list"), state = list,
            contentPadding = PaddingValues(top = 8.dp, bottom = 24.dp),
        ) {
            if (query.isBlank() && category == "all") {
                item { SettingRow("Custom MCP servers","Add, test or manage servers",Icons.Rounded.Dns,openMcp) }
                item { SettingRow("Bot templates & team library",icon = Icons.Rounded.Groups,onClick = openTemplates) }
            }
            items(extras) { server ->
                SettingRow(server.name, "MCP · " + if (server.enabled) "Enabled" else "Disabled", Icons.Rounded.Dns,openMcp)
            }
            items(accounts, key = { "connector:$it" }) { id ->
                val name = connectorLabels.getValue(id)
                SettingRow(name, connectors[id]?.label, onClick = { openApp("connector:$id") },
                    leading = { BrandLogo("connector:$id", name) })
            }
            if (servers == null) item {
                SettingRow("Installed plugins unavailable", "Refresh to check server access and installation status.")
            }
            if (servers != null && matches.isEmpty() && extras.isEmpty() && accounts.isEmpty()) item {
                Empty(if (category == "connected") "No installed plugins found" else "No matching apps", "Try another search or category.") {
                    FilledTonalButton({ focus.clearFocus(); category = "all"; query = "" }) { Text("Show all apps") }
                }
            }
            items(matches, key = { it.slug }) { plugin ->
                val added = plugin in installed
                val name = plugin.info.string("name")
                SettingRow(name, (if (added) "Installed · " else "") + plugin.info.string("tagline"),
                    onClick = { openApp(plugin.slug) },
                    modifier = (if (reduced) Modifier else Modifier.animateItem()).testTag("plugins.app.${plugin.slug}"),
                    leading = { BrandLogo(plugin.slug, name) })
            }
        }
    }
}

@Composable
internal fun OpenBotPluginDetail(page: AppPage, appId: String, openMcp: () -> Unit) {
    if (appId.startsWith("connector:")) return OpenBotChatApps(page,appId)
    AppData(page, {
        val plugin = plugins().find { it.slug == appId }
        plugin to if (offline) null else installedApps(listOfNotNull(plugin))
    }) { (plugin, installedApps) ->
        if (plugin == null) return@AppData Empty("Plugin unavailable", "This listing is unavailable for this workspace.")
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                val name = plugin.info.string("name")
                BrandLogo(plugin.slug, name, 48.dp)
                Text(name, style = MaterialTheme.typography.headlineMedium)
            }
            Text("${plugin.info.string("creatorName")} · v${plugin.info.string("version")}", color = MaterialTheme.colorScheme.primary)
            Text(plugin.info.string("description"))
            plugin.apps.forEach { app ->
                AppPanel {
                    Text(app.info.string("name"), style = MaterialTheme.typography.titleLarge)
                    app.info.text("description")?.let { Text(it) }
                    val servers = installedApps?.servers
                    if (servers == null) {
                        Text(installedApps?.error ?: "Waiting for the server to check installation.")
                        if (installedApps != null) TextButton({ page.revision++ }) { Text("Retry") }
                    } else {
                        val installed = servers.filter { app in it.apps }
                        if (installed.isEmpty()) key(app.info) { InstallApp(page,app) }
                        else installed.forEach { server ->
                            key(server.id) { ServerControls(page, server, installedApps.status, installedApps.error) }
                        }
                    }
                }
            }
            TextButton(openMcp) { Text("Manage MCP servers") }
        }
    }
}

@Composable
private fun InstallApp(page: AppPage, app: PluginApp) {
    val values = remember { mutableStateMapOf<String,String>() }
    val link = app.method == "link" && "sign-in-relay-v1" !in page.peer.absent
    var useKey by rememberSaveable { mutableStateOf(false) }
    if (app.method == "local" || app.method == "link" && !link && app.fields.isEmpty()) {
        Text(if (app.method == "local") "This app requires local setup on the host."
            else "The host disabled remote browser sign-in (sign-in-relay-v1).")
        return
    }
    if ((app.info["macAutomation"] as? JsonArray)?.isNotEmpty() == true) Text("Requires a Mac host.")
    if (!app.http) Text("The host will run ${app.server.string("command")} " +
        app.server.getValue("args").jsonArray.joinToString(" ") { it.jsonPrimitive.content })
    else Text("Server · ${app.server.string("url").toHttpUrlOrNull()?.host}")
    if (link && app.fields.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!useKey, { useKey = false }, { Text("Browser") })
            FilterChip(useKey, { useKey = true }, { Text("API key") })
        }
    }
    if (link && !useKey) {
        RelayButton(page,app.config(link = true))
        return
    }
    app.fields.forEach { field ->
        val id = field.string("id")
        SecretField(values[id].orEmpty(),{ values[id] = it },field.string("label") +
            if (field["optional"] == JsonPrimitive(true)) " (optional)" else "", enabled = !page.busy)
        field.text("hint")?.let { Text(it,style = MaterialTheme.typography.bodySmall) }
    }
    Button({ page.run { page.peer.installMcp(app.config(values)); values.clear() } }, enabled = !page.busy &&
        app.fields.all { it["optional"] == JsonPrimitive(true) || !values[it.string("id")].isNullOrBlank() }) {
        Text(if (app.fields.isEmpty()) "Test and install" else "Connect and install")
    }
}

private class InstalledApps(val servers: List<McpRow>?, val status: McpStatus?, val error: String? = null)

private suspend fun IntegrationSession.installedApps(plugins: List<CatalogPlugin> = emptyList()): InstalledApps {
    val servers = try { mcpServers(plugins) }
    catch (e: CancellationException) { throw e }
    catch (e: Exception) { return InstalledApps(null, null, integrationError(e)) }
    if (offline || servers.isEmpty()) return InstalledApps(servers, null)
    return try { InstalledApps(servers, mcpStatus()) }
    catch (e: CancellationException) { throw e }
    catch (e: Exception) { InstalledApps(servers, null, integrationError(e)) }
}

@Composable
private fun AppPanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp), content = content)
    }
}

internal class OpenBotMcpHealthViewModel : ViewModel() {
    val health = mutableStateMapOf<String, McpServerHealth>()
    private val inFlight = mutableSetOf<String>()

    fun clear() {
        health.clear()
        inFlight.clear()
    }

    fun clearServer(id: String) {
        health.remove(id)
        inFlight.remove(id)
    }

    suspend fun verify(peer: IntegrationSession, id: String, force: Boolean = false) {
        if (peer.offline) return
        if (!force && id in health && health[id] !is McpServerHealth.Unknown) return
        if (!inFlight.add(id)) return
        health[id] = McpServerHealth.Checking
        try {
            val count = peer.testInstalledMcp(id)
            health[id] = McpServerHealth.Connected(count)
        } catch (e: CancellationException) {
            health.remove(id)
            throw e
        } catch (e: McpTestFailure) {
            health[id] = e.health
        } catch (e: Exception) {
            health[id] = classifyMcpTestFailure(integrationError(e))
        } finally {
            inFlight.remove(id)
        }
    }
}

@Composable
private fun ServerControls(page: AppPage, server: McpRow, status: McpStatus?, error: String?,
    chatFlow: MutableState<String?>? = null, healthVm: OpenBotMcpHealthViewModel? = null) {
    val chat = chatFlow != null
    val id = server.id
    val name = server.name
    val enabled = server.enabled
    val signed = status?.signedIn?.contains(id) == true
    val manage = status?.canManage(id) == true && !page.peer.offline
    val http = server.transport == "http"
    val relay = http && "sign-in-relay-v1" !in page.peer.absent
    var menu by remember { mutableStateOf(false) }
    var flow by (chatFlow ?: rememberSaveable(id) { mutableStateOf<String?>(null) })
    var configure by rememberSaveable(id) { mutableStateOf(false) }
    var localHealth by remember(id) { mutableStateOf<McpServerHealth>(McpServerHealth.Unknown) }
    val currentHealth = healthVm?.health?.get(id) ?: localHealth
    val setHealth: (McpServerHealth) -> Unit = { next ->
        if (healthVm != null) healthVm.health[id] = next else localHealth = next
    }
    LaunchedEffect(id, page.peer, page.revision, signed, enabled) {
        if (!page.peer.offline && http && enabled && signed && status != null && !chat) {
            if (healthVm != null) {
                healthVm.verify(page.peer, id, force = false)
            } else if (localHealth is McpServerHealth.Unknown) {
                localHealth = McpServerHealth.Checking
                try {
                    val count = page.peer.testInstalledMcp(id)
                    localHealth = McpServerHealth.Connected(count)
                } catch (e: CancellationException) {
                    localHealth = McpServerHealth.Unknown
                    throw e
                } catch (e: McpTestFailure) {
                    localHealth = e.health
                } catch (e: Exception) {
                    localHealth = classifyMcpTestFailure(integrationError(e))
                }
            }
        }
    }
    val start = {
        page.run {
            val config = page.peer.mcpServerConfig(id) ?: throw RpcFailure.Http(404)
            if (config.text("transport") != "http" || config.text("name") != name) throw RpcFailure.Http(409)
            flow = page.peer.startMcpRelay(config).checked(key = "flowId").string("flowId")
        }
    }
    val test = {
        page.run {
            setHealth(McpServerHealth.Checking)
            try {
                val count = page.peer.testInstalledMcp(id)
                setHealth(McpServerHealth.Connected(count))
                page.notice = "$count tool${if (count == 1L) "" else "s"} available"
            } catch (e: McpTestFailure) {
                setHealth(e.health)
                throw e
            } catch (e: Exception) {
                setHealth(classifyMcpTestFailure(integrationError(e)))
                throw e
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        BrandLogo(name, name, 48.dp)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium)
            Text("${server.transport.uppercase()} · ${if (enabled) "Enabled" else "Disabled"}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (manage && !chat) Box {
            IconButton({ menu = true }, enabled = !page.busy && flow == null) { Icon(Icons.Rounded.MoreVert, "Manage $name") }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Test") }, { menu = false; test() })
                DropdownMenuItem({ Text(if (enabled) "Disable" else "Enable") }, {
                    menu = false
                    healthVm?.clearServer(id)
                    localHealth = McpServerHealth.Unknown
                    page.run { page.peer.changeMcp(id, !enabled) }
                })
                if (http && "mcp-sign-in-app-v1" !in page.peer.absent) {
                    DropdownMenuItem({ Text("OAuth client") }, { menu = false; configure = true })
                }
                if (signed) DropdownMenuItem({ Text("Sign out") }, {
                    menu = false
                    page.remove("Sign out of $name on this server?") {
                        healthVm?.clearServer(id)
                        localHealth = McpServerHealth.Unknown
                        page.peer.signOutMcp(id)
                    }
                })
                DropdownMenuItem({ Text("Remove", color = MaterialTheme.colorScheme.error) }, {
                    menu = false
                    page.remove("Remove $name from ${page.ws.saved.shown}?") {
                        healthVm?.clearServer(id)
                        page.peer.changeMcp(id, null)
                    }
                })
            }
        }
    }
    val verifiedConnected = currentHealth as? McpServerHealth.Connected
    val healthNeedsSignIn = currentHealth as? McpServerHealth.NeedsSignIn
    val healthError = currentHealth as? McpServerHealth.Error
    val failed = error != null || healthNeedsSignIn != null || healthError != null
    val checking = currentHealth is McpServerHealth.Checking
    val label = when {
        error != null -> "Error"
        healthNeedsSignIn != null -> "Needs sign-in"
        healthError != null -> "Error"
        status == null || page.peer.offline -> "Saved · offline"
        checking -> if (signed) "Verifying…" else "Testing…"
        verifiedConnected != null -> {
            val n = verifiedConnected.toolCount
            if (chat) status.signInLabel(id) else "Connected · $n tool${if (n == 1L) "" else "s"}"
        }
        signed -> if (chat) status.signInLabel(id) else "Signed in"
        relay -> "Needs sign-in"
        !enabled -> "Disabled"
        else -> "Installed"
    }
    val colors = MaterialTheme.colorScheme
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.padding(vertical = 8.dp),
            color = when {
                failed -> colors.errorContainer
                verifiedConnected != null -> colors.primaryContainer
                else -> colors.secondaryContainer
            }) {
            Text(
                label,
                Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                style = MaterialTheme.typography.labelMedium,
                color = when {
                    failed -> colors.onErrorContainer
                    verifiedConnected != null -> colors.onPrimaryContainer
                    else -> colors.onSecondaryContainer
                },
            )
        }
        if (manage && flow == null && !(chat && signed && healthNeedsSignIn == null && healthError == null)) {
            when {
                !enabled && !chat && (!relay || signed) -> Button({ page.run { page.peer.changeMcp(id, true) } }, enabled = !page.busy) { Text("Enable") }
                relay -> Button(start, enabled = !page.busy) {
                    Text(if (signed && healthNeedsSignIn == null) "Reconnect" else "Sign in")
                }
                !chat -> FilledTonalButton(test, enabled = !page.busy) { Text("Test") }
            }
        }
    }
    val detailError = error ?: healthNeedsSignIn?.reason ?: healthError?.reason
    when {
        detailError != null -> Text(detailError, style = MaterialTheme.typography.bodySmall, color = colors.error)
        status != null && !status.canManage(id) && !signed -> Text("Only a server manager can sign in.")
        http && !relay && !signed -> Text("The host disabled remote browser sign-in (sign-in-relay-v1).")
    }
    if (manage && configure) OAuthClient(page, server) { configure = false }
    flow?.let { active ->
        RelayReturn(page.peer, active, page.busy, page::run, { flow = null }, name, start) {
            healthVm?.clearServer(id)
            localHealth = McpServerHealth.Unknown
            page.revision++
        }
    }
}

@Composable
private fun OAuthClient(page: AppPage, server: McpRow, close: () -> Unit) {
    val id = server.id
    AppData(page, { signInApp(id) }) { state ->
        val app = state["app"] as? JsonObject
        var client by remember(app) { mutableStateOf(app?.text("clientId").orEmpty()) }
        var secret by remember(app) { mutableStateOf("") }
        var scope by remember(app) { mutableStateOf(app?.text("scope").orEmpty()) }
        HorizontalDivider()
        Text("OAuth client", style = MaterialTheme.typography.titleMedium)
        Text("Only set this up if the service requires your own OAuth app. Credentials are stored on ${page.ws.saved.shown}.")
        state.text("redirectUrl")?.let { url ->
            androidx.compose.foundation.text.selection.SelectionContainer { Text("Redirect URI · $url") }
        }
        OutlinedTextField(client, { client = it }, Modifier.fillMaxWidth(), label = { Text("Client ID") }, singleLine = true)
        SecretField(secret, { secret = it }, if (app?.get("secretSaved") == JsonPrimitive(true))
            "Client secret (blank keeps saved secret)" else "Client secret (optional)", password = true)
        OutlinedTextField(scope, { scope = it }, Modifier.fillMaxWidth(), label = { Text("Scopes (optional)") })
        FlowRow {
            Button({ page.run {
                page.peer.saveSignInApp(id, client, secret, scope)
                secret = ""
                close()
            } }, enabled = client.isNotBlank() && !page.busy) { Text("Save") }
            TextButton(close) { Text("Cancel") }
            if (app != null) TextButton({ page.remove("Remove the OAuth client for ${server.name}?") {
                page.peer.removeSignInApp(id)
                close()
            } }) { Text("Remove client") }
        }
    }
}

@Composable
internal fun ChatConnectionCard(ws: Workspace, card: JsonObject, openPlugin: (String) -> Unit) {
    val app = card.text("appId")
    val id = app ?: card.text("mcpServerId") ?: return
    val chatFlow = rememberSaveable(ws.saved.place.id, id) { mutableStateOf<String?>(null) }
    val session by ws.integrations.collectAsStateWithLifecycle()
    val revision by ws.integrationRevision.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    AppPanel {
        val peer = session
        if (peer == null) {
            Text("Reconnect to check sign-in.")
            return@AppPanel
        }
        val page = remember(ws, id) { AppPage(ws, peer, scope) }
        SideEffect { page.peer = peer }
        LaunchedEffect(revision) { page.revision++ }
        if (app != null) {
            val connector = connectorLabels[app]
            val target = if (connector != null) "connector:$app" else app
            AppData(page, {
                if (connector != null) {
                    val status = connectorStatus(app)
                    connector to (status.text("state") == "connected" ||
                        status.objects("connections").any { it.text("state") == "connected" })
                } else {
                    val plugin = plugins().find { it.slug == app } ?: throw RpcFailure.Http(404)
                    val servers = mcpServers(listOf(plugin))
                    val signed = if (offline || plugin.apps.none { it.method == "link" }) emptySet() else mcpStatus().signedIn
                    plugin.info.string("name") to plugin.apps.all { entry ->
                        servers.any { entry in it.apps && it.enabled && (entry.method != "link" || it.id in signed) }
                    }
                }
            }) { (name, connected) ->
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    BrandLogo(app, name)
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    if (connected) Text("Connected", color = MaterialTheme.colorScheme.primary)
                    else Button({ openPlugin(target) }) { Text("Connect") }
                }
            }
            return@AppPanel
        }
        page.notice?.let { Text(it) }
        AppData(page, { installedApps() }) { data ->
            val server = data.servers?.singleOrNull { it.id == id && it.transport == "http" }
            if (server == null) Text(data.error ?: "This MCP server is no longer installed.")
            else ServerControls(page, server, data.status, data.error, chatFlow)
        }
    }
}

@Composable
internal fun OpenBotMcp(page: AppPage) {
    val healthVm = viewModel<OpenBotMcpHealthViewModel>(key = "mcp-health:${page.ws.saved.place.id}")
    var lastRefreshTick by remember { mutableLongStateOf(page.refreshTick) }
    LaunchedEffect(page.refreshTick) {
        if (page.refreshTick != lastRefreshTick) {
            lastRefreshTick = page.refreshTick
            healthVm.clear()
        }
    }
    AppData(page, { installedApps() }) { data ->
        var add by rememberSaveable { mutableStateOf(false) }
        var query by rememberSaveable { mutableStateOf("") }
        val servers = data.servers.orEmpty()
        val search = servers.size > 5 || query.isNotEmpty()
        val visible = servers.filter { it.name.contains(query, true) || it.transport.contains(query, true) }
        LazyColumn(Modifier.fillMaxSize().testTag("mcp"), contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Servers · ${servers.size}", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                    FilledTonalButton({ add = !add }, Modifier.testTag("mcp.add"), enabled = !page.peer.offline) {
                        Text(if (add) "Cancel" else "Add server")
                    }
                }
            }
            if (add) item { AppPanel { CustomServer(page) { add = false } } }
            if (search) item {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    placeholder = { Text("Search servers or transport") })
            }
            if (visible.isEmpty()) item {
                AppPanel {
                    Text(when {
                        data.error != null -> "Couldn’t load servers"
                        servers.isEmpty() -> "Add your first server"
                        else -> "No matching servers"
                    }, style = MaterialTheme.typography.titleMedium)
                    Text(data.error ?: if (servers.isEmpty()) "Connect a remote HTTP service or run a command on your host."
                        else "Try a different name or transport.")
                    if (data.error != null) TextButton({ page.revision++ }) { Text("Retry") }
                }
            }
            visible.groupBy { it.enabled }.toSortedMap(reverseOrder()).forEach { (enabled, group) ->
                item { Text(if (enabled) "Enabled" else "Disabled", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary) }
                items(group, key = { it.id }) { server ->
                    AppPanel { ServerControls(page, server, data.status, data.error, healthVm = healthVm) }
                }
            }
        }
    }
}

@Composable
private fun CustomServer(page: AppPage, close: () -> Unit) {
    var http by remember { mutableStateOf(true) }
    var name by remember { mutableStateOf("") }
    var address by remember(http) { mutableStateOf("") }
    var args by remember(http) { mutableStateOf("") }
    var credentials by remember(http) { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(http,{ http = true },{ Text("HTTP") })
            FilterChip(!http,{ http = false },{ Text("stdio") })
        }
        OutlinedTextField(name,{ name = it }, Modifier.fillMaxWidth(), label = { Text("Server name") },singleLine = true)
        SecretField(address,{ address = it },if (http) "Server URL" else "Command on host")
        if (!http) SecretField(args,{ args = it },"Arguments, one per line",multiline = true)
        SecretField(credentials,{ credentials = it },if (http) "Headers, one Name: value per line" else "Environment, one KEY=value per line",multiline = true)
        val valid = !page.busy && name.isNotBlank() && address.isNotBlank()
        if (http && credentials.isBlank() && "sign-in-relay-v1" !in page.peer.absent) {
            Button({ page.run {
                page.peer.saveForSignIn(mcpConfig(name.trim(), true, address.trim(), "", emptyList(), emptyMap()))
                page.notice = "Saved disabled. Sign in from the server card, then enable it."
                close()
            } }, Modifier.fillMaxWidth(), enabled = valid) { Text("Save for browser sign-in") }
        }
        OutlinedButton({ page.run {
            val delimiter = if (http) ':' else '='
            val lines = credentials.lines().filter { it.isNotBlank() }
            val pairs = lines.associate {
                require(delimiter in it)
                it.substringBefore(delimiter).trim() to it.substringAfter(delimiter).trim()
            }
            require(pairs.size == lines.size)
            page.peer.installMcp(mcpConfig(name.trim(),http,address.trim(),address.trim(),args.lines().filter { it.isNotBlank() },pairs))
            close()
        } }, Modifier.fillMaxWidth(), enabled = valid) { Text("Test and save") }
    }
}

private val pendingMcpReturn = MutableStateFlow<String?>(null)

internal fun receiveMcpSignInReturn(address: String): Boolean {
    if (address.substringBefore('?') != "openbot://mcp-sign-in") return false
    if (address.length <= MAX_RETURN_LENGTH) pendingMcpReturn.value = address
    return true
}

/**
 * In-memory ViewModel holding active OpenBot relay state across rotation, offline reconnects,
 * and external browser switches without persisting URLs, codes, or state tokens to disk.
 */
internal class OpenBotRelayViewModel : ViewModel() {
    var flowId by mutableStateOf<String?>(null)
    var authorizeUrl by mutableStateOf<String?>(null)
    var phase by mutableStateOf("waiting")
    var failure by mutableStateOf<String?>(null)
    var opened by mutableStateOf(false)
    var showInAppAuth by mutableStateOf(false)
    var useExternalFallback by mutableStateOf(false)
    var pasteError by mutableStateOf<String?>(null)
    var completing by mutableStateOf(false)
    var pendingQuery by mutableStateOf<String?>(null)

    fun bind(id: String) {
        if (flowId == id) return
        flowId = id
        authorizeUrl = null
        phase = "waiting"
        failure = null
        opened = false
        showInAppAuth = false
        useExternalFallback = false
        pasteError = null
        completing = false
        pendingQuery = null
    }

    fun reset() {
        flowId = null
        authorizeUrl = null
        phase = "waiting"
        failure = null
        opened = false
        showInAppAuth = false
        useExternalFallback = false
        pasteError = null
        completing = false
        pendingQuery = null
    }
}

@Composable
private fun RelayButton(page: AppPage, config: JsonObject) {
    val name = config.text("name") ?: "app"
    var flow by rememberSaveable(name) { mutableStateOf<String?>(null) }
    val startRelay = {
        page.run {
            flow = page.peer.startMcpRelay(config).checked(key = "flowId").string("flowId")
        }
    }
    val id = flow
    if (id == null) {
        Button(startRelay, enabled = !page.busy, modifier = Modifier.fillMaxWidth()) { Text("Sign in and install") }
        return
    }
    RelayReturn(
        peer = page.peer,
        id = id,
        busy = page.busy,
        run = page::run,
        close = { flow = null },
        label = name,
        onRestart = startRelay,
    ) {
        page.peer.installMcp(config, signedIn = true)
        page.peer.notifyChanged()
    }
}

@Suppress("DEPRECATION")
@Composable
internal fun RelayReturn(
    peer: IntegrationSession,
    id: String,
    busy: Boolean,
    run: (suspend () -> Unit) -> Unit,
    close: () -> Unit,
    label: String = "app",
    onRestart: (() -> Unit)? = null,
    success: suspend () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val vm = viewModel<OpenBotRelayViewModel>(key = "relay:$id")
    SideEffect { vm.bind(id) }
    var address by remember(id) { mutableStateOf("") }
    var resumeTick by remember { mutableIntStateOf(0) }
    val body = remember(id) { buildJsonObject { put("flowId", id) } }
    val arrivedReturn by pendingMcpReturn.asStateFlow().collectAsState()

    LifecycleResumeEffect(id) {
        resumeTick++
        onPauseOrDispose {}
    }

    fun openExternal(link: String) {
        if (!openBrowserTab(context, link)) {
            vm.pasteError = "No browser could open the sign-in link."
        }
    }

    fun submitQuery(query: String) {
        if (vm.completing) return
        vm.pasteError = null
        vm.pendingQuery = query
    }

    LaunchedEffect(id, arrivedReturn, vm.authorizeUrl, vm.phase) {
        val incoming = arrivedReturn ?: return@LaunchedEffect
        val authorize = vm.authorizeUrl ?: return@LaunchedEffect
        if (vm.phase != "waiting") return@LaunchedEffect
        val state = authorize.toHttpUrlOrNull()?.queryParameter("state")
        if (state.isNullOrBlank()) return@LaunchedEffect
        when (val checked = validateRelayResponse(authorize, incoming, state)) {
            is CallbackValidation.Valid -> if (pendingMcpReturn.compareAndSet(incoming, null)) {
                vm.showInAppAuth = false
                submitQuery(checked.query)
            }
            is CallbackValidation.Invalid -> vm.pasteError = checked.message
        }
    }

    LaunchedEffect(peer, vm.pendingQuery, busy, vm.completing) {
        val query = vm.pendingQuery ?: return@LaunchedEffect
        if (peer.offline || busy || vm.completing || vm.phase != "waiting") return@LaunchedEffect
        run {
            vm.completing = true
            try {
                peer.mcpRelay("complete", JsonObject(body + ("query" to JsonPrimitive(query))))
                vm.pendingQuery = null
                address = ""
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is RpcFailure.Unsupported || e.reason != "retired") {
                    vm.pendingQuery = null
                    throw e
                }
            } finally {
                vm.completing = false
            }
        }
    }

    LaunchedEffect(id, peer, resumeTick) {
        if (peer.offline || vm.phase in setOf("succeeded", "failed")) return@LaunchedEffect
        try {
            var failures = 0
            while (isActive && vm.flowId == id && vm.phase == "waiting") {
                val status = try {
                    peer.mcpRelay("status", body)
                } catch (e: java.io.IOException) {
                    failures++
                    if (e is RpcFailure.Unsupported || e is RpcFailure.Malformed ||
                        e is RpcFailure.Http && e.status < 500 || failures >= 20) throw e
                    delay(3000)
                    continue
                }
                failures = 0
                val result = status["result"] as? JsonObject
                if (result != null) {
                    vm.showInAppAuth = false
                    val errText = result.text("error")?.takeIf { it.isNotBlank() }
                    if (errText != null || (result["error"] != null && result["error"] != JsonNull)) {
                        vm.phase = "failed"
                        vm.failure = (classifyMcpTestFailure(errText) as? McpServerHealth.NeedsSignIn)?.reason
                            ?: (classifyMcpTestFailure(errText) as? McpServerHealth.Error)?.reason
                            ?: "Sign-in failed."
                    } else {
                        success()
                        peer.notifyChanged()
                        vm.phase = "succeeded"
                        vm.reset()
                        close()
                    }
                    break
                }
                status.text("authorizeUrl")?.let { raw ->
                    if (safeAuthorizationUrl(raw) && vm.authorizeUrl != raw) {
                        vm.authorizeUrl = raw
                        if (!vm.opened) {
                            vm.opened = true
                            if (hasLoopback(raw) && !vm.useExternalFallback) {
                                vm.showInAppAuth = true
                            } else {
                                openExternal(raw)
                            }
                        }
                    }
                }
                delay(1500)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (e is RpcFailure.Unsupported && e.reason == "retired") return@LaunchedEffect
            vm.showInAppAuth = false
            val msg = if (e is RpcFailure.Http && e.status == 404) {
                "Sign-in expired on the server. Start again for a fresh link."
            } else if (e is McpTestFailure) {
                e.safeReason
            } else {
                integrationError(e)
            }
            vm.phase = "failed"
            vm.failure = msg
        }
    }

    val link = vm.authorizeUrl
    if (vm.showInAppAuth && link != null && vm.phase == "waiting" && safeAuthorizationUrl(link)) {
        InAppAuthSheet(
            title = "Sign in · $label",
            authorizationUrl = link,
            requireState = !link.toHttpUrlOrNull()?.queryParameter("state").isNullOrBlank(),
            onIntercepted = { valid ->
                vm.showInAppAuth = false
                submitQuery(valid.query)
            },
            onFallbackToBrowser = {
                vm.showInAppAuth = false
                vm.useExternalFallback = true
                openExternal(link)
            },
            onDismiss = {
                vm.showInAppAuth = false
                vm.useExternalFallback = true
            },
        )
    }

    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (vm.phase == "failed") {
                Text(vm.failure ?: "Sign-in expired or failed.", color = MaterialTheme.colorScheme.error)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (onRestart != null) {
                        Button(
                            onClick = {
                                vm.reset()
                                close()
                                onRestart()
                            },
                            enabled = !busy,
                        ) { Text("Start again") }
                    }
                    TextButton(onClick = {
                        vm.reset()
                        close()
                    }) { Text("Close") }
                }
                return@Column
            }

            Text(
                if (link == null) "Preparing sign-in…"
                else if (hasLoopback(link) && !vm.useExternalFallback) "Complete sign-in in the in-app window."
                else "Finish signing in with your browser, then return here.",
                style = MaterialTheme.typography.titleSmall,
            )
            LinearProgressIndicator(Modifier.fillMaxWidth())

            link?.let { auth ->
                val url = auth.toHttpUrlOrNull() ?: return@let
                val loopback = hasLoopback(auth)
                val state = url.queryParameter("state")
                if (loopback && !vm.useExternalFallback) {
                    Button(
                        onClick = { vm.showInAppAuth = true },
                        enabled = !busy && !vm.completing,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Continue in app") }
                } else {
                    Button(
                        onClick = { openExternal(auth) },
                        enabled = !busy && !vm.completing,
                        modifier = Modifier.fillMaxWidth(),
                    ) { Text("Open ${url.host}") }
                }
                if (!state.isNullOrBlank()) {
                    Text(
                        if (loopback) "If the browser stops on a localhost / 127.0.0.1 error, copy the full URL from the address bar and paste it here."
                        else "If the browser didn’t return to the app automatically, paste the callback URL below.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    SecretField(address, { address = it; vm.pasteError = null }, "Paste the callback URL")
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = {
                            address = runCatching { clipboard.getText()?.text }.getOrNull().orEmpty()
                            vm.pasteError = null
                        }) { Text("Paste") }
                        if (loopback && !vm.useExternalFallback) {
                            TextButton(onClick = {
                                vm.useExternalFallback = true
                                openExternal(auth)
                            }) { Text("Open in browser") }
                        }
                        Spacer(Modifier.weight(1f))
                        FilledTonalButton(
                            onClick = {
                                when (val validated = validateRelayResponse(auth, address, state)) {
                                    is CallbackValidation.Valid -> submitQuery(validated.query)
                                    is CallbackValidation.Invalid -> vm.pasteError = validated.message
                                }
                            },
                            enabled = !busy && !vm.completing && address.isNotBlank(),
                        ) { Text("Finish") }
                    }
                    vm.pasteError?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
                }
            }

            TextButton(
                onClick = {
                    vm.reset()
                    close()
                    run { runCatching { peer.mcpRelay("cancel", body) } }
                },
                enabled = !busy,
            ) { Text("Cancel sign-in") }
        }
    }
}
