package bot.openbot.nativeapp.ui.settings

import bot.openbot.nativeapp.ui.common.SecretField
import bot.openbot.nativeapp.ui.common.CredentialDialog
import bot.openbot.nativeapp.ui.common.CredentialProblem
import androidx.compose.runtime.saveable.rememberSaveable
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.protocol.ConnectorConnectOutcome
import bot.openbot.nativeapp.protocol.composioConnectAppStatus
import bot.openbot.nativeapp.protocol.connectEmail
import bot.openbot.nativeapp.protocol.connectComposioApp
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.protocol.ConnectedAppsAnswer
import bot.openbot.nativeapp.protocol.ConnectorAccount
import bot.openbot.nativeapp.protocol.ConnectorCatalogAnswer
import bot.openbot.nativeapp.protocol.EmailStatus
import bot.openbot.nativeapp.protocol.EmailConnectResult
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.LoginsOverview
import bot.openbot.nativeapp.protocol.Marketplace
import bot.openbot.nativeapp.protocol.MarketplaceEntry
import bot.openbot.nativeapp.protocol.McpServer
import bot.openbot.nativeapp.protocol.PluginKind
import bot.openbot.nativeapp.protocol.RemoteMcpApp
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.protocol.XConnectorStatus
import bot.openbot.nativeapp.protocol.addMcpServer
import bot.openbot.nativeapp.protocol.authorizeConnector
import bot.openbot.nativeapp.protocol.connectOnePassword
import bot.openbot.nativeapp.protocol.connectedApps
import bot.openbot.nativeapp.protocol.connectorCatalog
import bot.openbot.nativeapp.protocol.connectorDirectory
import bot.openbot.nativeapp.protocol.deleteMcpServer
import bot.openbot.nativeapp.protocol.disconnectConnectorAccount
import bot.openbot.nativeapp.protocol.disconnectEmailAccount
import bot.openbot.nativeapp.protocol.disconnectOnePassword
import bot.openbot.nativeapp.protocol.emailStatus
import bot.openbot.nativeapp.protocol.loginsOverview
import bot.openbot.nativeapp.protocol.mcpServers
import bot.openbot.nativeapp.protocol.continueComposioApp
import bot.openbot.nativeapp.protocol.hasLoopback
import bot.openbot.nativeapp.protocol.safeAuthorizationUrl
import bot.openbot.nativeapp.protocol.refreshOnePassword
import bot.openbot.nativeapp.protocol.setMcpServerEnabled
import bot.openbot.nativeapp.protocol.signOutMcpServer
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.testMcpServer
import bot.openbot.nativeapp.protocol.updateMcpServer
import bot.openbot.nativeapp.protocol.xStatus
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.DialogField
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.common.rememberHaptic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Pure snapshot of all plugin/connector sources loaded from the workspace. */
data class MarketplaceSnapshot(
    val entries: List<MarketplaceEntry>,
    val catalogMode: String,
    val servers: List<McpServer>,
    val email: EmailStatus?,
    val x: XConnectorStatus?,
    val logins: LoginsOverview?,
    val partial: Boolean = false,
)

/** Pure draft state for creating or editing a custom MCP server. */
data class McpServerDraft(
    val name: String = "",
    val type: String = "http",
    val url: String = "",
    val command: String = "",
    val argsText: String = "",
    val headersText: String = "",
    val envText: String = "",
    val enabled: Boolean = true,
) {
    fun validate(): String? {
        val cleanName = name.trim().lowercase()
        if (cleanName.isBlank()) return "Enter a server name"
        if (!NAME_REGEX.matches(cleanName)) return "Use up to 32 characters, starting with a letter (letters, numbers, -, _)"
        if (type == "http") {
            val u = url.trim()
            if (!u.startsWith("http://") && !u.startsWith("https://")) return "Enter a valid http:// or https:// URL"
        } else {
            if (command.trim().isBlank()) return "Enter a command to run"
        }
        return null
    }

    fun parsedArgs(): List<String> = argsText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }

    fun parsedHeaders(): Map<String, String> = parseKeyValueLines(headersText, ':')

    fun parsedEnv(): Map<String, String> = parseKeyValueLines(envText, '=')

    fun toPatchJson(): JsonObject = buildJsonObject {
        put("type", type)
        put("enabled", enabled)
        if (type == "http") {
            put("url", url.trim())
            val h = parsedHeaders()
            if (h.isNotEmpty()) put("headers", buildJsonObject { h.forEach { (k, v) -> put(k, v) } })
        } else {
            put("command", command.trim())
            put("args", buildJsonArray { parsedArgs().forEach { add(JsonPrimitive(it)) } })
            val e = parsedEnv()
            if (e.isNotEmpty()) put("env", buildJsonObject { e.forEach { (k, v) -> put(k, v) } })
        }
    }

    companion object {
        private val NAME_REGEX = Regex("^[a-z][a-z0-9_-]{0,31}$")

        fun fromServer(server: McpServer): McpServerDraft = McpServerDraft(
            name = server.name,
            type = if (server.isRemote) "http" else "stdio",
            url = server.url.orEmpty(),
            command = server.command.orEmpty(),
            argsText = server.args.joinToString(" "),
            enabled = server.enabled,
        )
    }
}

fun parseKeyValueLines(raw: String, separator: Char): Map<String, String> {
    val out = linkedMapOf<String, String>()
    raw.lineSequence().forEach { line ->
        val trimmed = line.trim()
        val idx = trimmed.indexOf(separator)
        if (idx > 0) {
            val k = trimmed.substring(0, idx).trim()
            val v = trimmed.substring(idx + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty()) out[k] = v
        }
    }
    return out
}

fun categoryLabel(category: String): String = when (category) {
    "all" -> "All"
    "connected" -> "Your plugins"
    "communication" -> "Communication"
    "productivity" -> "Productivity"
    "code" -> "Code"
    "finance" -> "Finance"
    "marketing" -> "Marketing"
    "credentials" -> "Credentials"
    else -> "Other"
}

fun pluginStatusLabel(entry: MarketplaceEntry): String = when {
    entry.needsReconnect -> "Reconnect"
    entry.connected -> if (entry.accounts.size > 1) "${entry.accounts.size} accounts" else "Connected"
    else -> "Available"
}

private fun pluginError(e: Exception, what: String): String = when {
    e is HttpError -> (e.answer as? JsonObject)?.str("error") ?: if (e.status == 403) "Only the workspace owner can manage $what." else "The workspace answered ${e.status}"
    else -> e.message ?: "Couldn't load $what"
}

private suspend fun loadMarketplace(client: WorkspaceClient): MarketplaceSnapshot = coroutineScope {
    val catalogDeferred = async { runCatching { client.connectorCatalog() } }
    val connectedDeferred = async { runCatching { client.connectedApps() } }
    val directoryDeferred = async { runCatching { client.connectorDirectory() } }
    val serversDeferred = async { runCatching { client.mcpServers() } }
    val emailDeferred = async { runCatching { client.emailStatus() } }
    val xDeferred = async { runCatching { client.xStatus() } }
    val loginsDeferred = async { runCatching { client.loginsOverview() } }

    val catalogRes = catalogDeferred.await()
    val connectedRes = connectedDeferred.await()
    val directoryRes = directoryDeferred.await()
    val serversRes = serversDeferred.await()
    val emailRes = emailDeferred.await()
    val xRes = xDeferred.await()
    val loginsRes = loginsDeferred.await()

    val results = listOf(catalogRes, connectedRes, directoryRes, serversRes, emailRes, xRes, loginsRes)
    val allFailed = results.all { it.isFailure }
    if (allFailed) throw (catalogRes.exceptionOrNull() ?: IllegalStateException("Could not load apps and plugins"))

    val catalog: ConnectorCatalogAnswer? = catalogRes.getOrNull()
    val connected: ConnectedAppsAnswer? = connectedRes.getOrNull()
    val directory: List<RemoteMcpApp> = directoryRes.getOrNull().orEmpty()
    val servers: List<McpServer> = serversRes.getOrNull().orEmpty()
    val email: EmailStatus? = emailRes.getOrNull()
    val x: XConnectorStatus? = xRes.getOrNull()
    val logins: LoginsOverview? = loginsRes.getOrNull()

    val entries = Marketplace.build(
        catalog = catalog?.cards.orEmpty(),
        connected = connected,
        remoteApps = directory,
        servers = servers,
        email = email,
        x = x,
        logins = logins,
    )
    MarketplaceSnapshot(
        entries = entries,
        partial = results.any { it.isFailure },
        catalogMode = catalog?.mode ?: "unavailable",
        servers = servers,
        email = email,
        x = x,
        logins = logins,
    )
}

private sealed interface PluginLoad<out T> {
    data object Loading : PluginLoad<Nothing>
    data class Ready<T>(val value: T) : PluginLoad<T>
    data class Failed(val reason: String) : PluginLoad<Nothing>
}

private fun iconForKind(kind: PluginKind): ImageVector = when (kind) {
    PluginKind.NativeEmail -> Icons.Rounded.Mail
    PluginKind.NativeOnePassword -> Icons.Rounded.Key
    PluginKind.CustomMcp -> Icons.Rounded.Dns
    else -> Icons.Rounded.Extension
}

@Composable
fun PluginsScreen(
    model: AppModel,
    onBack: () -> Unit,
    openApp: (String) -> Unit,
    openMcp: () -> Unit,
    openTemplates: () -> Unit,
) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) return OpenBotAppPage(ws, "Apps & plugins", onBack) { OpenBotPlugins(it, openApp, openMcp, openTemplates) }
    var reload by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<PluginLoad<MarketplaceSnapshot>>(PluginLoad.Loading) }
    val reducedMotion = LocalOpenBot.current.reducedMotion
    var query by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf("all") }

    LaunchedEffect(reload, ws.client) {
        state = try {
            val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
            PluginLoad.Ready(loadMarketplace(client))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PluginLoad.Failed(pluginError(e, "apps and plugins"))
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("plugins")) {
        GlassTopBar("Apps & plugins", onBack, subtitle = ws.saved.shown) {
            IconButton(onClick = { reload++ }, Modifier.testTag("plugins.refresh")) {
                Icon(Icons.Rounded.Refresh, "Refresh")
            }
        }
        WorkspaceBanner(ws)
        val list = rememberLazyListState()
        LaunchedEffect(category) { list.scrollToItem(0) }
        val scrolling = searchHeader(list, query) {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp).testTag("plugins.search"),
                    placeholder = { Text("Search apps, connectors, MCP servers") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    trailingIcon = if (query.isNotEmpty()) ({ IconButton(onClick = { query = "" }) { Icon(Icons.Rounded.Close, "Clear") } }) else null,
                    singleLine = true,
                    shape = RoundedCornerShape(20.dp),
                )
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(Marketplace.CATEGORIES, key = { it }) { cat ->
                        FilterChip(
                            selected = category == cat,
                            onClick = { category = cat },
                            label = { Text(categoryLabel(cat)) },
                            modifier = Modifier.testTag("plugins.cat.$cat"),
                        )
                    }
                }
            }
        }

        when (val s = state) {
            PluginLoad.Loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            is PluginLoad.Failed -> Empty("Apps unavailable", s.reason, Modifier.fillMaxWidth()) {
                TextButton(onClick = { reload++ }) { Text("Try again") }
            }
            is PluginLoad.Ready -> {
                val snap = s.value
                val filtered = remember(snap.entries, query, category) { Marketplace.filter(snap.entries, query, category) }
                val connectedItems = remember(filtered) { filtered.filter { it.connected || it.needsReconnect } }
                val availableItems = remember(filtered) { filtered.filter { !it.connected && !it.needsReconnect } }
                val workspaceMcpCount = snap.servers.count { it.bot == null }

                LazyColumn(scrolling.weight(1f).testTag("plugins.list"), state = list) {
                    if (snap.partial) item(key = "partial") {
                        SettingRow("Some app statuses are unavailable", "Tap to try again", Icons.Rounded.Refresh, onClick = { reload++ })
                    }
                    if (query.isBlank() && category == "all") {
                        item(key = "mcp_entry") {
                            SettingRow(
                                title = "Custom MCP servers",
                                subtitle = if (workspaceMcpCount == 0) "Add remote HTTP or local stdio MCP servers" else "$workspaceMcpCount configured",
                                icon = Icons.Rounded.Dns,
                                onClick = openMcp,
                                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                            )
                        }
                        item(key = "templates_entry") {
                            SettingRow(
                                title = "Bot templates & team library",
                                subtitle = "Ready-made bots, organization library, and backups",
                                icon = Icons.Rounded.Groups,
                                onClick = openTemplates,
                                trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) },
                            )
                        }
                    }

                    if (filtered.isEmpty()) {
                        item(key = "empty") {
                            Empty(
                                title = if (category == "connected") "No connected plugins yet" else "No matching apps",
                                body = if (category == "connected") "Connect an app or add a custom MCP server to see it here." else "Try a different search term or category.",
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }
                    } else {
                        if (connectedItems.isNotEmpty() && category != "connected") {
                            item(key = "hdr_connected") { SectionLabel("Your plugins") }
                        }
                        items(if (category == "connected") filtered else connectedItems, key = { "c.${it.id}" }) { entry ->
                            MarketplaceRow(ws.client, entry, modifier = if (reducedMotion) Modifier else Modifier.animateItem(), onClick = { if (entry.kind == PluginKind.CustomMcp) openMcp() else openApp(entry.id) })
                        }
                        if (availableItems.isNotEmpty() && category != "connected") {
                            item(key = "hdr_available") { SectionLabel("Directory") }
                            items(availableItems, key = { "a.${it.id}" }) { entry ->
                                MarketplaceRow(ws.client, entry, modifier = if (reducedMotion) Modifier else Modifier.animateItem(), onClick = { openApp(entry.id) })
                            }
                        }
                    }
                    item { Spacer(Modifier.height(28.dp)) }
                }
            }
        }
    }
}

@Composable
private fun MarketplaceRow(client: WorkspaceClient?, entry: MarketplaceEntry, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp).testTag("plugin.row.${entry.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PluginIcon(
            client = client,
            slug = entry.id,
            label = entry.label,
            kind = entry.kind,
            domain = entry.domain,
            remoteUrl = entry.remoteUrl,
            connected = entry.connected,
            size = 44.dp,
        )
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.label, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (entry.description.isNotBlank()) {
                Text(entry.description, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
        Spacer(Modifier.width(10.dp))
        val badgeBg = when {
            entry.needsReconnect -> scheme.errorContainer
            entry.connected -> scheme.primaryContainer
            else -> scheme.surfaceContainerHigh
        }
        val badgeFg = when {
            entry.needsReconnect -> scheme.onErrorContainer
            entry.connected -> scheme.onPrimaryContainer
            else -> scheme.onSurfaceVariant
        }
        Box(Modifier.clip(CircleShape).background(badgeBg).padding(horizontal = 10.dp, vertical = 4.dp)) {
            Text(pluginStatusLabel(entry), style = MaterialTheme.typography.labelSmall, color = badgeFg, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
fun PluginDetailScreen(
    model: AppModel,
    appId: String,
    onBack: () -> Unit,
    openMcp: () -> Unit,
) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) return OpenBotAppPage(ws, "App details", onBack) { OpenBotPluginDetail(it, appId, openMcp) }
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()

    var reload by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<PluginLoad<MarketplaceSnapshot>>(PluginLoad.Loading) }
    var busy by remember { mutableStateOf(false) }
    var showAliasDialog by remember { mutableStateOf(false) }
    var disconnectingAccount by remember { mutableStateOf<ConnectorAccount?>(null) }
    var confirmDisconnectOp by remember { mutableStateOf(false) }
    var showOpConnectDialog by remember { mutableStateOf(false) }
    var statusNotice by remember { mutableStateOf<String?>(null) }
    var awaitingOAuth by rememberSaveable(ws.saved.place.id, appId) { mutableStateOf<String?>(null) }
    var inAppAuthUrl by remember { mutableStateOf<String?>(null) }
    var inAppAuthServer by remember { mutableStateOf<String?>(null) }
    fun toast(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }

    fun refreshConnection() {
        val name = awaitingOAuth
        if (name.isNullOrEmpty()) {
            awaitingOAuth = null
            statusNotice = null
            reload++
            return
        }
        if (busy) return
        busy = true
        scope.launch {
            try {
                val client = checkNotNull(ws.client)
                val result = client.composioConnectAppStatus(appId)
                when (result.status) {
                    "connected" -> {
                        client.setMcpServerEnabled(name, true)
                        awaitingOAuth = null
                        statusNotice = null
                        toast("Connected $appId")
                    }
                    "waiting" -> statusNotice = result.message ?: "Waiting for approval. Refresh after signing in."
                    else -> {
                        awaitingOAuth = null
                        statusNotice = result.message ?: "Connection didn’t finish. Try Connect again."
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { statusNotice = (e as? HttpError)?.signInMessage() ?: "Couldn’t check the connection. Try refreshing." }
            finally { busy = false; reload++ }
        }
    }

    LaunchedEffect(awaitingOAuth, ws.client) {
        val name = awaitingOAuth ?: return@LaunchedEffect
        if (name.isEmpty()) return@LaunchedEffect
        val client = ws.client ?: return@LaunchedEffect
        while (awaitingOAuth == name) {
            kotlinx.coroutines.delay(3_000)
            val result = runCatching { client.composioConnectAppStatus(appId) }.getOrNull() ?: continue
            if (result.status == "connected") {
                runCatching { client.setMcpServerEnabled(name, true) }
                awaitingOAuth = null
                statusNotice = null
                toast("Connected $appId")
                reload++
                break
            } else if (result.status !in setOf("waiting", "started")) {
                awaitingOAuth = null
                statusNotice = result.message ?: "Connection didn’t finish. Try Connect again."
                reload++
                break
            }
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, ws.client) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && awaitingOAuth != null) refreshConnection()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(reload, ws.client) {
        state = try {
            val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
            PluginLoad.Ready(loadMarketplace(client))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PluginLoad.Failed(pluginError(e, "this app"))
        }
    }

    fun openExternalUrl(url: String?): Boolean {
        if (url == null || !safeAuthorizationUrl(url)) {
            toast("The workspace did not return an authorization link.")
            return false
        }
        return openBrowserTab(context, url).also { ok ->
            if (!ok) toast("No browser could open the authorization link.")
        }
    }

    fun showOutcome(outcome: ConnectorConnectOutcome, label: String) {
        when (outcome) {
            is ConnectorConnectOutcome.OpenAuthUrl -> {
                if (hasLoopback(outcome.url)) {
                    inAppAuthUrl = outcome.url
                    inAppAuthServer = outcome.mcpServerName.orEmpty()
                    awaitingOAuth = outcome.mcpServerName.orEmpty()
                    statusNotice = "Complete sign-in for $label in the in-app window."
                } else if (openExternalUrl(outcome.url)) {
                    awaitingOAuth = outcome.mcpServerName.orEmpty()
                    statusNotice = "Finish signing in to $label in your browser, then return here."
                }
            }
            is ConnectorConnectOutcome.Waiting -> {
                awaitingOAuth = outcome.serverName
                statusNotice = outcome.message
            }
            ConnectorConnectOutcome.AlreadyConnected -> {
                toast("Connected $label")
                reload++
            }
            is ConnectorConnectOutcome.HostOnly -> {
                statusNotice = outcome.reason
            }
            is ConnectorConnectOutcome.NeedsComposioSignIn -> error("Composio sign-in still required")
        }
    }

    val signIn = signInReturnDialog(ws.saved.place.id, ws.signInClient()) { completed ->
        reload++
        if (completed.composio) {
            busy = true
            scope.launch {
                try {
                    showOutcome(checkNotNull(ws.client).continueComposioApp(appId, completed.name), appId)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { statusNotice = (e as? HttpError)?.signInMessage() ?: "Couldn’t start the app connection. Try Connect again." }
                finally { busy = false }
            }
        }
    }

    fun startComposioConnect(slug: String, label: String, catalogMode: String?, alias: String? = null) {
        if (busy) return
        busy = true
        statusNotice = null
        haptic(Haptic.CONFIRM)
        scope.launch {
            try {
                val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
                val outcome = client.connectComposioApp(slug, alias = alias, catalogMode = catalogMode)
                if (outcome is ConnectorConnectOutcome.NeedsComposioSignIn) {
                    signIn.start(client, outcome.serverName, outcome.flow, composio = true)
                } else showOutcome(outcome, label)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val msg = (e as? HttpError)?.signInMessage() ?: "Couldn’t start sign-in for $label. Check the workspace and retry."
                statusNotice = msg
                toast(msg)
            } finally {
                busy = false
            }
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("plugin.detail")) {
        val entry = (state as? PluginLoad.Ready)?.value?.entries?.firstOrNull { it.id == appId }
        GlassTopBar(entry?.label ?: appId, onBack) {
            IconButton(onClick = ::refreshConnection) { Icon(Icons.Rounded.Refresh, "Refresh") }
        }
        when (val s = state) {
            PluginLoad.Loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            is PluginLoad.Failed -> Empty("App unavailable", s.reason, Modifier.fillMaxWidth()) {
                TextButton(onClick = { reload++ }) { Text("Try again") }
            }
            is PluginLoad.Ready -> {
                val snap = s.value
                val item = snap.entries.firstOrNull { it.id == appId }
                    ?: return@Column Empty("App not found", "This plugin isn't listed on ${ws.saved.shown}.", Modifier.fillMaxWidth())

                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp), modifier = Modifier.padding(top = 4.dp)) {
                        PluginIcon(
                            client = ws.client,
                            slug = item.id,
                            label = item.label,
                            kind = item.kind,
                            domain = item.domain,
                            remoteUrl = item.remoteUrl,
                            connected = item.connected,
                            size = 56.dp,
                        )
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            if (item.description.isNotBlank()) {
                                Text(item.description, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(
                                    if (item.needsReconnect) Icons.Rounded.Warning else if (item.connected) Icons.Rounded.CheckCircle else Icons.Rounded.Extension,
                                    null,
                                    tint = if (item.needsReconnect) MaterialTheme.colorScheme.error else if (item.connected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(pluginStatusLabel(item), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                    statusNotice?.let { notice ->
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f))
                                .padding(14.dp).testTag("plugin.notice"),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text(notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer)
                            TextButton(onClick = ::refreshConnection, modifier = Modifier.align(Alignment.End)) {
                                Text("Refresh status")
                            }
                        }
                    }

                    when (item.kind) {
                        PluginKind.Composio -> {
                            SectionLabel("Accounts")
                            if (item.accounts.isEmpty()) {
                                Text("No account connected yet.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                item.accounts.forEach { acc ->
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(acc.alias ?: acc.email ?: acc.id, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(if (acc.needsReconnect) "Needs reconnection" else acc.status, style = MaterialTheme.typography.bodySmall, color = if (acc.needsReconnect) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (acc.needsReconnect) {
                                            TextButton(
                                                enabled = !busy,
                                                onClick = {
                                                    startComposioConnect(item.id, item.label, snap.catalogMode, alias = acc.alias)
                                                },
                                            ) { Text("Reconnect") }
                                        }
                                        TextButton(enabled = !busy, onClick = { disconnectingAccount = acc }) { Text("Disconnect") }
                                    }
                                }
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    enabled = !busy,
                                    onClick = {
                                        if (item.accounts.isNotEmpty()) {
                                            showAliasDialog = true
                                        } else {
                                            startComposioConnect(item.id, item.label, snap.catalogMode)
                                        }
                                    },
                                    modifier = Modifier.weight(1f).height(50.dp).testTag("plugin.connect"),
                                ) {
                                    Icon(Icons.Rounded.OpenInBrowser, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(8.dp))
                                    Text(if (item.accounts.isEmpty()) "Connect ${item.label}" else "Add another account")
                                }
                            }
                        }

                        PluginKind.HostedMcp, PluginKind.RemoteMcp -> {
                            val serverName = item.mcpServerName
                            val server = serverName?.let { n -> snap.servers.firstOrNull { it.name == n } }
                            if (server == null) {
                                Button(
                                    enabled = !busy && !item.remoteUrl.isNullOrBlank(),
                                    onClick = {
                                        busy = true
                                        haptic(Haptic.CONFIRM)
                                        scope.launch {
                                            try {
                                                val client = ws.client ?: throw IllegalStateException("Not connected")
                                                val name = item.id.removePrefix("remote:")
                                                client.addMcpServer(name = name, type = "http", url = item.remoteUrl, enabled = true)
                                                if (item.requiresOAuth) signIn.start(client, name) else toast("Added ${item.label}")
                                                reload++
                                            } catch (e: CancellationException) { throw e }
                                            catch (e: Exception) { toast(pluginError(e, item.label)) }
                                            finally { busy = false }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("plugin.mcp.connect"),
                                ) { Text(if (busy) "Connecting…" else "Connect ${item.label}") }
                            } else {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text("Enabled", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                                    Switch(
                                        checked = server.enabled,
                                        onCheckedChange = { next ->
                                            scope.launch {
                                                try { checkNotNull(ws.client).setMcpServerEnabled(server.name, next); reload++ }
                                                catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { toast(pluginError(e, item.label)) }
                                            }
                                        },
                                    )
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (item.requiresOAuth) Button(
                                        enabled = !busy,
                                        onClick = {
                                            ws.client?.let { signIn.start(it, server.name) } ?: toast("Not connected")
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text(if (server.needsSignIn) "Sign in" else "Reconnect") }
                                    OutlinedButton(
                                        enabled = !busy,
                                        onClick = {
                                            busy = true
                                            scope.launch {
                                                try {
                                                    checkNotNull(ws.client).deleteMcpServer(server.name)
                                                    toast("Disconnected ${item.label}")
                                                    reload++
                                                } catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { toast(pluginError(e, item.label)) }
                                                finally { busy = false }
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text("Disconnect") }
                                }
                            }
                        }

                        PluginKind.NativeEmail -> {
                            val email = snap.email
                            SectionLabel("Mailboxes")
                            if (email == null || email.accounts.isEmpty()) {
                                Text(if (email == null) "Email status unavailable. Refresh to try again." else "No email account connected.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            } else {
                                email.accounts.forEach { acc ->
                                    Row(
                                        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(14.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Column(Modifier.weight(1f)) {
                                            Text(acc.address, style = MaterialTheme.typography.titleSmall)
                                            acc.host?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                                        }
                                        TextButton(
                                            enabled = !busy,
                                            onClick = {
                                                busy = true
                                                scope.launch {
                                                    try { checkNotNull(ws.client).disconnectEmailAccount(acc.address); reload++ }
                                                    catch (e: CancellationException) { throw e }
                                                    catch (e: Exception) { toast(pluginError(e, "Email")) }
                                                    finally { busy = false }
                                                }
                                            },
                                        ) { Text("Disconnect") }
                                    }
                                }
                            }
                            if (email?.sealedConnect == true) {
                                var setup by remember(ws) { mutableStateOf(false) }
                                Button(onClick = { setup = true }) { Text("Connect email") }
                                if (setup) {
                                    EmailSetup({ setup = false }, { answer ->
                                        if (answer.sending == false) toast("Email connected for reading. Sending is unavailable.")
                                        reload++
                                    }) { address, password, fields ->
                                        checkNotNull(ws.client).connectEmail(email, address, password, fields)
                                    }
                                }
                            } else Text("Direct setup requires sealed password support. Connect on the computer or use a secure email request card in chat.",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }

                        PluginKind.NativeOnePassword -> {
                            val op = snap.logins?.onePassword
                            if (op?.connected == true) {
                                Text("Connected · ${op.vaultCount} vault${if (op.vaultCount == 1) "" else "s"}", style = MaterialTheme.typography.bodyMedium)
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    FilledTonalButton(
                                        enabled = !busy,
                                        onClick = {
                                            busy = true
                                            scope.launch {
                                                try { checkNotNull(ws.client).refreshOnePassword(); toast("Refreshed 1Password vaults"); reload++ }
                                                catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { toast(pluginError(e, "1Password")) }
                                                finally { busy = false }
                                            }
                                        },
                                        modifier = Modifier.weight(1f),
                                    ) { Text("Refresh vaults") }
                                    OutlinedButton(enabled = !busy, onClick = { confirmDisconnectOp = true }, modifier = Modifier.weight(1f)) { Text("Disconnect") }
                                }
                            } else {
                                Text(
                                    op?.error ?: "Connect a 1Password service account token (starts with ops_). The token is HPKE-sealed for ${ws.saved.shown} before sending.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Button(
                                    enabled = !busy,
                                    onClick = { showOpConnectDialog = true },
                                    modifier = Modifier.fillMaxWidth().height(50.dp).testTag("op.connect"),
                                ) { Text("Connect 1Password token") }
                            }
                        }

                        PluginKind.NativeX -> {
                            val x = snap.x
                            Text(
                                if (x?.connected == true) "Connected using ${x.using}" else "Not connected. Configure X credentials in Settings on the host computer.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }

                        PluginKind.CustomMcp -> {
                            Button(onClick = openMcp, modifier = Modifier.fillMaxWidth()) { Text("Manage in Custom MCP servers") }
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                }
            }
        }
    }

    val authUrl = inAppAuthUrl
    if (authUrl != null) {
        InAppAuthSheet(
            title = "Sign in · $appId",
            authorizationUrl = authUrl,
            requireState = false,
            onIntercepted = {
                inAppAuthUrl = null
                refreshConnection()
            },
            onFallbackToBrowser = {
                val url = authUrl
                inAppAuthUrl = null
                if (openExternalUrl(url)) {
                    awaitingOAuth = inAppAuthServer.orEmpty()
                    statusNotice = "Finish signing in in your browser, then return here."
                }
            },
            onDismiss = {
                inAppAuthUrl = null
                refreshConnection()
            },
        )
    }

    if (showAliasDialog) {
        var alias by remember { mutableStateOf("") }
        GlassDialog(
            title = "Add another account",
            onDismiss = { showAliasDialog = false },
            confirm = DialogAction("Authorize", "plugin.alias.confirm") {
                showAliasDialog = false
                val snapMode = (state as? PluginLoad.Ready)?.value?.catalogMode
                val lbl = (state as? PluginLoad.Ready)?.value?.entries?.firstOrNull { it.id == appId }?.label ?: appId
                startComposioConnect(appId, lbl, snapMode, alias = alias.takeIf { it.isNotBlank() })
            },
            dismiss = DialogAction("Cancel") { showAliasDialog = false },
            tag = "plugin.alias",
        ) {
            Text("Optional label to tell accounts apart (for example, Work or Personal).", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            DialogField(alias, { alias = it.take(40) }, "Account label (optional)")
        }
    }

    disconnectingAccount?.let { acc ->
        GlassDialog(
            title = "Disconnect ${acc.alias ?: acc.email ?: "account"}?",
            message = "Bots will no longer be able to use this account until you connect it again.",
            onDismiss = { disconnectingAccount = null },
            confirm = DialogAction("Disconnect", "plugin.disconnect.confirm", destructive = true) {
                disconnectingAccount = null
                busy = true
                scope.launch {
                    try {
                        checkNotNull(ws.client).disconnectConnectorAccount(appId, acc.id)
                        toast("Disconnected")
                        reload++
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { toast(pluginError(e, appId)) }
                    finally { busy = false }
                }
            },
            dismiss = DialogAction("Cancel") { disconnectingAccount = null },
            tag = "plugin.disconnect",
        )
    }

    if (showOpConnectDialog) {
        CredentialDialog("Connect 1Password", "Service account token", "op.connect",
            onDismiss = { showOpConnectDialog = false }, action = "Connect",
            validate = { if (it.trim().startsWith("ops_") && it.trim().length > 4) null else "Enter a token starting with ops_." },
        ) { token ->
            check(ws.client?.connectOnePassword(token)?.connected == true)
            reload++
        }
    }

    if (confirmDisconnectOp) {
        GlassDialog(
            title = "Disconnect 1Password?",
            message = "Bots will lose access to logins from your 1Password vaults.",
            onDismiss = { confirmDisconnectOp = false },
            confirm = DialogAction("Disconnect", "op.disconnect.confirm", destructive = true) {
                confirmDisconnectOp = false
                busy = true
                scope.launch {
                    try { checkNotNull(ws.client).disconnectOnePassword(); reload++ }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { toast(pluginError(e, "1Password")) }
                    finally { busy = false }
                }
            },
            dismiss = DialogAction("Cancel") { confirmDisconnectOp = false },
            tag = "op.disconnect",
        )
    }
}

@Composable
fun McpServersScreen(model: AppModel, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) return OpenBotAppPage(ws, "Custom MCP servers", onBack, collapsing = true) { OpenBotMcp(it) }
    val snackbar = LocalSnackbar.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()

    var reload by remember { mutableIntStateOf(0) }
    var state by remember { mutableStateOf<PluginLoad<List<McpServer>>>(PluginLoad.Loading) }
    var editing by remember { mutableStateOf<Pair<Boolean, McpServerDraft>?>(null) } // isNew to draft
    var deleting by remember { mutableStateOf<McpServer?>(null) }
    val signIn = signInReturnDialog(ws.saved.place.id, ws.signInClient()) { reload++ }
    var busyServer by remember { mutableStateOf<String?>(null) }
    fun toast(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }

    LaunchedEffect(reload, ws.client) {
        state = try {
            val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
            PluginLoad.Ready(client.mcpServers())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PluginLoad.Failed(pluginError(e, "MCP servers"))
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("mcp.servers")) {
        GlassTopBar("Custom MCP servers", onBack, subtitle = ws.saved.shown) {
            IconButton(onClick = { editing = true to McpServerDraft() }, Modifier.testTag("mcp.add")) {
                Icon(Icons.Rounded.Add, "Add MCP server")
            }
        }
        when (val s = state) {
            PluginLoad.Loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            is PluginLoad.Failed -> Empty("MCP servers unavailable", s.reason, Modifier.fillMaxWidth()) {
                TextButton(onClick = { reload++ }) { Text("Try again") }
            }
            is PluginLoad.Ready -> {
                val list = s.value.filter { it.bot == null }
                if (list.isEmpty()) {
                    Empty("No MCP servers", "Add a remote HTTP or local stdio MCP server to give your bots extra tools.", Modifier.fillMaxWidth()) {
                        Button(onClick = { editing = true to McpServerDraft() }) { Text("Add MCP server") }
                    }
                } else {
                    LazyColumn(Modifier.weight(1f).testTag("mcp.list")) {
                        items(list, key = { it.name }) { srv ->
                            val isBusy = busyServer == srv.name
                            Column(
                                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                                    .clip(RoundedCornerShape(22.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                                    .padding(16.dp).testTag("mcp.item.${srv.name}"),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) {
                                        Text(srv.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(
                                            listOfNotNull(
                                                srv.type.uppercase(),
                                                srv.url ?: srv.command?.let { "$it ${srv.args.joinToString(" ")}".trim() },
                                            ).joinToString(" · "),
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                    Switch(
                                        checked = srv.enabled,
                                        onCheckedChange = { next ->
                                            haptic(Haptic.TAP)
                                            scope.launch {
                                                try {
                                                    val updated = checkNotNull(ws.client).setMcpServerEnabled(srv.name, next)
                                                    if (updated != null) state = PluginLoad.Ready(updated)
                                                } catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { toast(pluginError(e, srv.name)) }
                                            }
                                        },
                                        modifier = Modifier.testTag("mcp.toggle.${srv.name}"),
                                    )
                                }
                                if (srv.needsSignIn) {
                                    Text("Needs OAuth sign-in", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
                                } else if (!srv.error.isNullOrBlank()) {
                                    Text(srv.error!!, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(
                                        enabled = !isBusy,
                                        onClick = {
                                            busyServer = srv.name
                                            scope.launch {
                                                try {
                                                    val res = checkNotNull(ws.client).testMcpServer(srv.name)
                                                    val err = res?.str("error")
                                                    snackbar.showSnackbar(err ?: "Connected to ${srv.name}")
                                                } catch (e: CancellationException) { throw e }
                                                catch (e: Exception) { toast(pluginError(e, srv.name)) }
                                                finally { busyServer = null }
                                            }
                                        },
                                    ) { Icon(Icons.Rounded.PlayArrow, null, Modifier.size(16.dp)); Spacer(Modifier.width(4.dp)); Text("Test") }
                                    if (srv.isRemote) {
                                        TextButton(
                                            enabled = !isBusy,
                                            onClick = {
                                                ws.client?.let { signIn.start(it, srv.name) } ?: toast("Not connected")
                                            },
                                        ) { Text(if (srv.needsSignIn) "Sign in" else "Reconnect") }
                                        if (srv.auth == "signed-in" || srv.auth == "connected") {
                                            TextButton(
                                                enabled = !isBusy,
                                                onClick = {
                                                    busyServer = srv.name
                                                    scope.launch {
                                                        try {
                                                            val updated = checkNotNull(ws.client).signOutMcpServer(srv.name)
                                                            if (updated != null) state = PluginLoad.Ready(updated)
                                                            snackbar.showSnackbar("Signed out of ${srv.name}")
                                                        } catch (e: CancellationException) { throw e }
                                                        catch (e: Exception) { toast(pluginError(e, srv.name)) }
                                                        finally { busyServer = null }
                                                    }
                                                },
                                            ) { Text("Sign out") }
                                        }
                                    }
                                    Spacer(Modifier.weight(1f))
                                    IconButton(onClick = { editing = false to McpServerDraft.fromServer(srv) }) {
                                        Icon(Icons.Rounded.Edit, "Edit ${srv.name}")
                                    }
                                    IconButton(onClick = { deleting = srv }) {
                                        Icon(Icons.Rounded.Delete, "Delete ${srv.name}")
                                    }
                                }
                            }
                        }
                        item { Spacer(Modifier.height(28.dp)) }
                    }
                }
            }
        }
    }

    editing?.let { (isNew, initial) ->
        var saving by remember { mutableStateOf(false) }
        var draft by remember(isNew, initial.name) { mutableStateOf(initial) }
        var err by remember(isNew, initial.name) { mutableStateOf<String?>(null) }
        GlassDialog(
            title = if (isNew) "Add MCP server" else "Edit ${initial.name}",
            onDismiss = { editing = null },
            dismissible = !saving, scrollBody = true,
            confirm = DialogAction(if (saving) "Saving…" else if (isNew) "Add" else "Save", "mcp.editor.save", enabled = !saving) {
                val validation = draft.validate()
                if (validation != null) {
                    err = validation
                    return@DialogAction
                }
                val savedDraft = draft
                saving = true
                scope.launch {
                    try {
                        val client = ws.client ?: throw IllegalStateException("Not connected")
                        val updated = if (isNew) {
                            client.addMcpServer(
                                name = savedDraft.name,
                                type = savedDraft.type,
                                url = savedDraft.url.takeIf { savedDraft.type == "http" },
                                command = savedDraft.command.takeIf { savedDraft.type == "stdio" },
                                args = if (savedDraft.type == "stdio") savedDraft.parsedArgs() else emptyList(),
                                headers = if (savedDraft.type == "http") savedDraft.parsedHeaders() else emptyMap(),
                                env = if (savedDraft.type == "stdio") savedDraft.parsedEnv() else emptyMap(),
                                enabled = savedDraft.enabled,
                            )
                        } else {
                            client.updateMcpServer(savedDraft.name, savedDraft.toPatchJson())
                        }
                        state = PluginLoad.Ready(updated)
                        editing = null
                        snackbar.showSnackbar(if (isNew) "Added ${savedDraft.name}" else "Saved ${savedDraft.name}")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { err = "Could not save the server. Check the fields and connection." }
                    finally { saving = false }
                }
            },
            dismiss = DialogAction("Cancel", enabled = !saving) { editing = null },
            tag = "mcp.editor",
        ) {
            if (saving) {
                Loading(Modifier.fillMaxWidth())
                return@GlassDialog
            }
            if (isNew) {
                OutlinedTextField(draft.name, { draft = draft.copy(name = it.take(64)); err = null }, Modifier.fillMaxWidth(), label = { Text("Server name (e.g. linear)") }, singleLine = true)
            }
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf("http" to "Remote HTTP", "stdio" to "Local stdio").forEachIndexed { idx, (value, label) ->
                    SegmentedButton(
                        selected = draft.type == value,
                        onClick = { draft = draft.copy(type = value); err = null },
                        shape = SegmentedButtonDefaults.itemShape(idx, 2),
                    ) { Text(label, maxLines = 1) }
                }
            }
            if (draft.type == "http") {
                OutlinedTextField(draft.url, { draft = draft.copy(url = it); err = null }, Modifier.fillMaxWidth(), label = { Text("Endpoint URL") }, placeholder = { Text("https://...") }, singleLine = true)
                SecretField(draft.headersText, { draft = draft.copy(headersText = it) }, "Headers (Key: Value per line, optional)", multiline = true)
            } else {
                OutlinedTextField(draft.command, { draft = draft.copy(command = it); err = null }, Modifier.fillMaxWidth(), label = { Text("Command (e.g. npx)") }, singleLine = true)
                OutlinedTextField(draft.argsText, { draft = draft.copy(argsText = it) }, Modifier.fillMaxWidth(), label = { Text("Arguments (space-separated)") }, singleLine = true)
                SecretField(draft.envText, { draft = draft.copy(envText = it) }, "Env (KEY=VALUE per line, optional)", multiline = true)
            }
            err?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }
        }
    }

    deleting?.let { srv ->
        GlassDialog(
            title = "Delete ${srv.name}?",
            message = "This removes the MCP server configuration from ${ws.saved.shown}.",
            onDismiss = { deleting = null },
            confirm = DialogAction("Delete", "mcp.delete.confirm", destructive = true) {
                deleting = null
                scope.launch {
                    try {
                        val updated = checkNotNull(ws.client).deleteMcpServer(srv.name)
                        if (updated != null) state = PluginLoad.Ready(updated)
                        snackbar.showSnackbar("Deleted ${srv.name}")
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { toast(pluginError(e, srv.name)) }
                }
            },
            dismiss = DialogAction("Cancel") { deleting = null },
            tag = "mcp.delete",
        )
    }
}

@Composable
internal fun EmailSetup(
    dismiss: () -> Unit,
    connected: (EmailConnectResult) -> Unit,
    connect: suspend (String, String, Map<String, String>) -> EmailConnectResult,
) {
    var address by remember { mutableStateOf("") }
    var manual by remember { mutableStateOf(false) }
    val fields = remember { androidx.compose.runtime.mutableStateMapOf<String, String>() }
    CredentialDialog("Connect email", "App password", "email.connect",
        onDismiss = dismiss, action = "Connect", password = true,
        before = { enabled ->
            OutlinedTextField(address, { address = it }, enabled = enabled,
                label = { Text("Email address") }, singleLine = true)
            if (manual) {
                for ((key, label) in listOf("imapHost" to "IMAP host", "imapPort" to "IMAP port",
                    "smtpHost" to "SMTP host", "smtpPort" to "SMTP port", "username" to "Username")) {
                    OutlinedTextField(fields[key].orEmpty(), { fields[key] = it }, enabled = enabled,
                        label = { Text(label) }, singleLine = true)
                }
            }
        },
        validate = { when {
            address.trim().length !in 3..320 || !android.util.Patterns.EMAIL_ADDRESS.matcher(address.trim()).matches() -> "Check the email address."
            it.length !in 1..1024 -> "Enter an app password of up to 1,024 characters."
            fields.any { (key, value) -> key.endsWith("Port") && value.isNotBlank() &&
                (value.trim().toIntOrNull() ?: 0) !in 1..65535 } -> "Use ports from 1 to 65535."
            else -> null
        } },
    ) { password ->
        val answer = try {
            connect(address, password, fields.mapValues { it.value.trim() })
        } catch (_: IllegalArgumentException) {
            throw CredentialProblem("Check the length of the mailbox settings and app password.")
        }
        if (!answer.ok) {
            if (answer.needsServer) manual = true
            throw CredentialProblem(answer.error ?: "Could not connect this mailbox.")
        }
        connected(answer)
    }
}
