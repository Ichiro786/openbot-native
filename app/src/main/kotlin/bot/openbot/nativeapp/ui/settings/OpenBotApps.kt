package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.theme.LocalDusk
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.*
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
    Text("$name · ${server.transport} · ${if (enabled) "Enabled" else "Disabled"}",style = MaterialTheme.typography.titleMedium)
    if (id in status.signedIn) Text("Signed in")
    if (!status.canManage(id)) {
        Text("You can use this server. Management requires additional permission.")
        return
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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

// The v1 relay uses a pasted loopback return. Keep the callback and its state in this composition only.
@Composable
private fun RelayButton(page: AppPage, config: JsonObject) {
    var flow by remember { mutableStateOf<String?>(null) }
    val id = flow
    if (id == null) {
        Button({ page.run {
            flow = page.peer.mcpRelay("mcp/start",buildJsonObject { put("config",config) }).checked(key = "flowId").string("flowId")
        } },enabled = !page.busy) { Text("Sign in and install") }
        return
    }
    RelayReturn(page.peer, id, page.busy, page::run, { flow = null }, { page.notice = it }) {
        page.peer.installMcp(config, signedIn = true)
    }
}

@Composable
internal fun RelayReturn(peer: IntegrationSession, id: String, busy: Boolean, run: (suspend () -> Unit) -> Unit,
    close: () -> Unit, issue: (String) -> Unit, success: suspend () -> Unit) {
    val browser = LocalUriHandler.current
    var authorize by remember(id) { mutableStateOf<String?>(null) }
    var address by remember(id) { mutableStateOf("") }
    var error by remember(id) { mutableStateOf<String?>(null) }
    val body = buildJsonObject { put("flowId",id) }
    LaunchedEffect(id) {
        var done = false
        try {
            while (isActive) {
                val status = peer.mcpRelay("status",body)
                val result = status["result"] as? JsonObject
                if (result != null) {
                    done = true
                    if (result["error"] != JsonNull) throw McpTestFailure()
                    success()
                    break
                }
                status.text("authorizeUrl")?.let {
                    val url = it.toHttpUrlOrNull()
                    require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty())
                    authorize = it
                }
                delay(1500)
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { issue(if (e is McpTestFailure) "Sign-in failed." else integrationError(e)) }
        finally {
            close()
            authorize = null
            address = ""
            error = null
            if (!done) withContext(NonCancellable) {
                withTimeoutOrNull(5000) { runCatching { peer.mcpRelay("cancel",body) } }
            }
        }
    }
    Text("Waiting for sign-in…")
    authorize?.let { link ->
        val url = link.toHttpUrlOrNull() ?: return@let
        Button({ run { browser.openUri(link) } }) { Text("Open ${url.host}") }
        val state = url.queryParameter("state")
        if (!state.isNullOrBlank()) {
            SecretField(address,{ address = it; error = null },"Paste the localhost return address")
            TextButton({
                val query = relayQuery(address,state)
                if (query == null) error = "The return address does not match this sign-in."
                else run {
                    peer.mcpRelay("complete",JsonObject(body + ("query" to JsonPrimitive(query))))
                    address = ""
                }
            },enabled = !busy) { Text("Complete sign-in") }
            error?.let { Text(it,color = MaterialTheme.colorScheme.error) }
        }
    }
    TextButton({ close() }) { Text("Cancel sign-in") }
}
