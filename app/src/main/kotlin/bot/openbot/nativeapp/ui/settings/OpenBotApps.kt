package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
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
import bot.openbot.nativeapp.ui.theme.LocalDusk
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class AppPage(val ws: Workspace, peer: IntegrationSession, private val scope: CoroutineScope) {
    var peer by mutableStateOf(peer)
    var revision by mutableLongStateOf(0)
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
            catch (e: McpTestFailure) { notice = "Connection test failed. Check the address and credentials." }
            catch (e: Exception) { notice = integrationError(e) }
            finally { busy = false }
        }
    }

    fun remove(message: String, block: suspend () -> Unit) {
        warning = message
        confirm = DialogAction("Remove", destructive = true) { confirm = null; run(block) }
    }
}

@Composable
internal fun OpenBotAppPage(ws: Workspace, title: String, onBack: () -> Unit, content: @Composable (AppPage) -> Unit) {
    IntegrationPage(ws, title, onBack, showCache = true) { peer, revision ->
        val scope = rememberCoroutineScope()
        val page = remember { AppPage(ws,peer,scope).also { it.upstream = revision } }
        SideEffect { page.peer = peer }
        LaunchedEffect(revision, peer) {
            if (page.upstream != revision) { page.upstream = revision; page.revision++ }
        }
        Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
            GlassTopBar(title, onBack, subtitle = ws.saved.shown) {
                IconButton({ page.revision++ }, enabled = !page.busy) { Icon(Icons.Rounded.Refresh,"Refresh") }
            }
            if (peer.offline) Text("Offline · saved data", Modifier.padding(horizontal = 20.dp),
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (page.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            page.notice?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.primary) }
            content(page)
        }
        page.confirm?.let { action ->
            GlassDialog("Confirm removal", { page.confirm = null }, action, DialogAction("Cancel") { page.confirm = null }) {
                Text(page.warning)
            }
        }
    }
}

@Composable
internal fun <T : Any> AppData(page: AppPage, load: suspend IntegrationSession.() -> T, content: @Composable (T) -> Unit) {
    var data by remember { mutableStateOf<T?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(page.revision, page.peer) {
        error = null
        val peer = page.peer
        if (data == null && !peer.offline) {
            try { data = peer.cached?.let { load(it) } }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { }
        }
        try { data = load(peer) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            if (e is RpcFailure.Http && e.status in setOf(401, 403, 404)) data = null
            error = integrationError(e)
        }
    }
    val value = data
    when {
        value != null -> content(value)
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
    val reduced = LocalDusk.current.reducedMotion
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
    AppData<Triple<CatalogPlugin?, List<McpRow>?, McpStatus?>>(page, {
        coroutineScope {
            val directory = async { plugins().find { it.slug == appId } }
            val status = async { optionalAppRead { mcpStatus() } }
            val servers = optionalAppRead { mcpConfigs() }
            val plugin = directory.await()
            Triple(plugin, servers?.map { McpRow(it, listOfNotNull(plugin)) }, status.await())
        }
    }) { (plugin, servers, status) ->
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
                Text(app.info.string("name"),style = MaterialTheme.typography.titleLarge)
                app.info.text("description")?.let { Text(it) }
                if (servers == null || status == null) {
                    SettingRow("Installation unavailable", "Refresh to check installed servers and permissions.")
                    return@forEach
                }
                val installed = servers.filter { app in it.apps }
                if (installed.isEmpty()) key(app.info) { InstallApp(page,app) }
                else installed.forEach { server -> key(server.id) { ServerControls(page,server,status) } }
            }
            TextButton(openMcp) { Text("Manage MCP servers") }
        }
    }
}

@Composable
private fun InstallApp(page: AppPage, app: PluginApp) {
    val values = remember { mutableStateMapOf<String,String>() }
    val link = app.method == "link" && "sign-in-relay-v1" !in page.peer.absent
    if (app.method == "local" || app.method == "link" && !link && app.fields.isEmpty()) {
        Text("Finish setup in OpenBot on the host, then refresh.")
        return
    }
    if ((app.info["macAutomation"] as? JsonArray)?.isNotEmpty() == true) Text("Requires a Mac host.")
    if (!app.http) Text("The host will run ${app.server.string("command")} " +
        app.server.getValue("args").jsonArray.joinToString(" ") { it.jsonPrimitive.content })
    else Text("Server · ${app.server.string("url").toHttpUrlOrNull()?.host}")
    if (link) {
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

@Composable
private fun ServerControls(page: AppPage, server: McpRow, status: McpStatus) {
    val id = server.id
    val name = server.name
    val enabled = server.enabled
    val canRelay = server.transport == "http" && "sign-in-relay-v1" !in page.peer.absent
    var relayFlowId by rememberSaveable(id) { mutableStateOf<String?>(null) }
    Text("$name · ${server.transport} · ${if (enabled) "Enabled" else "Disabled"}", style = MaterialTheme.typography.titleMedium)
    if (id in status.signedIn) Text("Signed in", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
    if (!status.canManage(id)) {
        Text("You can use this server. Management requires additional permission.")
        return
    }
    val startServerRelay = {
        page.run {
            val cfg = page.peer.mcpServerConfig(id) ?: malformed()
            relayFlowId = page.peer.startMcpRelay(cfg).checked(key = "flowId").string("flowId")
        }
    }
    val activeFlow = relayFlowId
    if (activeFlow != null) {
        RelayReturn(
            peer = page.peer,
            id = activeFlow,
            busy = page.busy,
            run = page::run,
            close = { relayFlowId = null },
            issue = { page.notice = it },
            label = name,
            onRestart = startServerRelay,
        ) {
            page.peer.notifyChanged()
            page.revision++
        }
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (canRelay) {
            Button(startServerRelay, enabled = !page.busy) {
                Text(if (id in status.signedIn) "Reconnect" else "Sign in")
            }
        }
        if (id in status.signedIn) TextButton({ page.remove("Sign out of $name on this server?") { page.peer.signOutMcp(id) } }) { Text("Sign out") }
        OutlinedButton({ page.run { page.notice = "${page.peer.testInstalledMcp(id)} tools available" } }, enabled = !page.busy) { Text("Test") }
        OutlinedButton({ page.run { page.peer.changeMcp(id,!enabled) } },enabled = !page.busy) { Text(if (enabled) "Disable" else "Enable") }
        TextButton({ page.remove("Remove $name from ${page.ws.saved.shown}?") { page.peer.changeMcp(id,null) } },
            enabled = !page.busy) { Text("Remove",color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
internal fun OpenBotMcp(page: AppPage) {
    AppData(page,{ mcpServers() to mcpStatus() }) { (servers,status) ->
        var add by remember { mutableStateOf(false) }
        LazyColumn(Modifier.fillMaxSize().testTag("mcp"),contentPadding = PaddingValues(20.dp),verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item { Button({ add = !add }, Modifier.testTag("mcp.add")) { Text(if (add) "Cancel" else "Add MCP server") } }
            if (add) item { CustomServer(page) { add = false } }
            if (servers.isEmpty()) item { Text("No MCP servers configured.") }
            items(servers,key = { it.id }) { server -> ServerControls(page,server,status) }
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
        OutlinedTextField(name,{ name = it },label = { Text("Server name") },singleLine = true)
        SecretField(address,{ address = it },if (http) "Server URL" else "Command on host")
        if (!http) SecretField(args,{ args = it },"Arguments, one per line",multiline = true)
        SecretField(credentials,{ credentials = it },if (http) "Headers, one Name: value per line" else "Environment, one KEY=value per line",multiline = true)
        Button({ page.run {
            val delimiter = if (http) ':' else '='
            val lines = credentials.lines().filter { it.isNotBlank() }
            val pairs = lines.associate {
                require(delimiter in it)
                it.substringBefore(delimiter).trim() to it.substringAfter(delimiter).trim()
            }
            require(pairs.size == lines.size)
            page.peer.installMcp(mcpConfig(name.trim(),http,address.trim(),address.trim(),args.lines().filter { it.isNotBlank() },pairs))
            close()
        } },enabled = !page.busy && name.isNotBlank() && address.isNotBlank()) { Text("Test and save") }
    }
}

private val pendingMcpReturn = MutableStateFlow<String?>(null)

internal fun receiveMcpSignInReturn(address: String): Boolean {
    if (!address.startsWith("openbot://mcp-sign-in", ignoreCase = true)) return false
    if (address.length <= MAX_RETURN_LENGTH) pendingMcpReturn.value = address
    return true
}

internal fun consumeMcpSignInReturn(): String? {
    val value = pendingMcpReturn.value
    if (value != null) pendingMcpReturn.compareAndSet(value, null)
    return value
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
        issue = { page.notice = it },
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
    issue: (String) -> Unit,
    label: String = "app",
    onRestart: (() -> Unit)? = null,
    success: suspend () -> Unit,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val vm = viewModel<OpenBotRelayViewModel>()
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
        vm.completing = true
        vm.pasteError = null
        run {
            try {
                peer.mcpRelay("complete", JsonObject(body + ("query" to JsonPrimitive(query))))
                address = ""
            } finally {
                vm.completing = false
            }
        }
    }

    LaunchedEffect(id, arrivedReturn, vm.authorizeUrl, peer) {
        val incoming = arrivedReturn ?: return@LaunchedEffect
        val authorize = vm.authorizeUrl ?: return@LaunchedEffect
        if (peer.offline || vm.phase != "waiting") return@LaunchedEffect
        val state = authorize.toHttpUrlOrNull()?.queryParameter("state")
        when (val checked = validateRelayResponse(authorize, incoming, state)) {
            is CallbackValidation.Valid -> {
                consumeMcpSignInReturn()
                vm.showInAppAuth = false
                submitQuery(checked.query)
            }
            is CallbackValidation.Invalid -> {
                consumeMcpSignInReturn()
                vm.pasteError = checked.message
            }
        }
    }

    LaunchedEffect(id, peer, resumeTick) {
        if (peer.offline || vm.phase in setOf("succeeded", "failed")) return@LaunchedEffect
        try {
            while (isActive && vm.flowId == id && vm.phase == "waiting") {
                val status = peer.mcpRelay("status", body)
                val result = status["result"] as? JsonObject
                if (result != null) {
                    vm.showInAppAuth = false
                    if (result["error"] != JsonNull) {
                        val errText = result.text("error")?.takeIf { it.isNotBlank() } ?: "Sign-in failed."
                        vm.phase = "failed"
                        vm.failure = errText
                        issue(errText)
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
            vm.showInAppAuth = false
            val msg = if (e is RpcFailure.Http && e.status == 404) {
                "Sign-in expired on the server. Start again for a fresh link."
            } else if (e is McpTestFailure) {
                "Sign-in failed."
            } else {
                integrationError(e)
            }
            vm.phase = "failed"
            vm.failure = msg
            issue(msg)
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
                if (!state.isNullOrBlank() && (loopback || vm.useExternalFallback)) {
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
