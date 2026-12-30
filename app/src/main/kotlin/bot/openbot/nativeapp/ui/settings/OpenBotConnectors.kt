package bot.openbot.nativeapp.ui.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.Image
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import bot.openbot.nativeapp.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// Buffer latest unconsumed messaging install callback in memory across Activity pause/resume.
private val pendingMessagingReturn = MutableStateFlow<String?>(null)

internal fun receiveMessagingReturn(address: String): Boolean {
    if (!address.startsWith("openbot://slack-workspace") && !address.startsWith("openbot://discord-guild")) return false
    if (address.length <= 65536) pendingMessagingReturn.value = address
    return true
}

private fun consumeMessagingReturn(expected: String): Boolean =
    pendingMessagingReturn.compareAndSet(expected, null)

internal class MessagingReturnViewModel : ViewModel() {
    var scopeKey by mutableStateOf<String?>(null)
    var nonce by mutableStateOf<String?>(null)
    var awaitingTelegram by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var completing by mutableStateOf(false)

    fun bind(key: String) {
        if (scopeKey == key) return
        scopeKey = key
        nonce = null
        awaitingTelegram = false
        error = null
        completing = false
    }
}

internal class WhatsAppLinkViewModel : ViewModel() {
    var scopeKey by mutableStateOf<String?>(null)
    var link by mutableStateOf<JsonObject?>(null)
    var error by mutableStateOf<String?>(null)
    var checkedInitial by mutableStateOf(false)

    fun bind(key: String) {
        if (scopeKey == key) return
        scopeKey = key
        link = null
        error = null
        checkedInitial = false
    }
}

@Composable
internal fun connectorSummaries(page: AppPage): Map<String,ConnectorSummary> {
    val rows = remember { mutableStateMapOf<String,ConnectorSummary>() }
    val state by page.ws.state.collectAsStateWithLifecycle()
    val bots = remember(state.bots) { state.bots.map { it.id }.toSet() }
    ResumedReadEffect(page.peer, page.revision, bots) {
        connectorLabels.keys.filter(page.peer::hasConnector).forEach { id ->
            launch {
                val peer = page.peer
                if (rows[id] == null && !peer.offline) {
                    try { rows[id] = connectorSummary(peer.connectorRead(id), id, bots) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { }
                }
                try {
                    peer.pollConnector(id) { rows[id] = connectorSummary(it, id, bots) }
                }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    rows[id] = if (e is RpcFailure.Http && e.status == 403) ConnectorSummary("Admin access required", false)
                    else rows[id] ?: ConnectorSummary("Status unavailable", false)
                }
            }
        }
    }
    return rows
}

@Composable
internal fun OpenBotConnectors(page: AppPage, openPhone: () -> Unit, openChat: (String) -> Unit, openPlugins: () -> Unit) {
    val summaries = connectorSummaries(page)
    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf("All") }
    val categories = listOf("All", "Connected") + connectorBrands.values.map { it.category }.distinct()
    val rows = connectorBrands.entries.filter { (id, brand) ->
        (category == "All" || category == brand.category || category == "Connected" && summaries[id]?.installed == true) &&
            (connectorLabels.getValue(id).contains(query.trim(), ignoreCase = true) || brand.category.contains(query.trim(), ignoreCase = true))
    }.sortedByDescending { (id, _) -> summaries[id]?.installed == true }
    Column(Modifier.fillMaxSize().testTag("connectors")) {
        val list = androidx.compose.foundation.lazy.rememberLazyListState()
        val scrolling = searchHeader(list, query) {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    label = { Text("Search connectors") }, leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    singleLine = true, shape = MaterialTheme.shapes.large)
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(categories) { name -> FilterChip(category == name, { category = name }, { Text(name) }) }
                }
            }
        }
        LazyColumn(scrolling.weight(1f), state = list, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            items(rows, key = { it.key }) { (id, brand) ->
                val enabled = page.peer.hasConnector(id)
                val summary = summaries[id]
                val status = when {
                    !enabled -> "Unavailable on this server"
                    summary?.label in setOf("No accounts", "Disconnected", "Not linked") -> "Set up"
                    else -> summary?.label ?: "Checking status…"
                }
                Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                    SettingRow(connectorLabels.getValue(id), status, onClick = if (enabled) ({ openChat("connector:$id") }) else null,
                        modifier = Modifier.testTag("connectors.$id"), leading = { ConnectorLogo(brand) })
                }
            }
            if (rows.isEmpty()) item { Empty("No matching connectors", "Try another search or category.") }
            if (query.isBlank() && category == "All") {
                item { SettingRow("Apps & plugins", "Plugin directory and MCP servers", Icons.Rounded.Extension, openPlugins) }
                item { SettingRow("Phone apps", icon = Icons.Rounded.PhoneAndroid, onClick = openPhone) }
            }
        }
    }
}

internal fun connectorMark(logo: String): Int? = when (logo) {
        "github" -> R.drawable.connector_github
        "slack" -> R.drawable.connector_slack
        "discord" -> R.drawable.connector_discord
        "telegram" -> R.drawable.connector_telegram
        "whatsapp" -> R.drawable.connector_whatsapp
        "onepassword" -> R.drawable.connector_onepassword
        "bitwarden" -> R.drawable.connector_bitwarden
        "protonpass" -> R.drawable.connector_protonpass
        else -> null
}

@Composable
internal fun ConnectorLogo(brand: ConnectorBrand, size: androidx.compose.ui.unit.Dp = 44.dp) {
    val mark = checkNotNull(connectorMark(brand.logo))
    Surface(Modifier.size(size), shape = MaterialTheme.shapes.medium, color = Color(brand.color)) {
        Box(contentAlignment = Alignment.Center) { Image(painterResource(mark), null, Modifier.size(size * (24f / 44))) }
    }
}

// Browser-owned sign-in keeps credentials out of the app while preserving the return intent.
@Composable
private fun connectorBrowser(): (String) -> Unit {
    val context = LocalContext.current
    return { address ->
        if (!openBrowserTab(context, address)) {
            android.widget.Toast.makeText(context, "Install a browser to continue sign-in.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
private fun ConnectorStatusCard(message: String, error: Boolean = false, content: @Composable ColumnScope.() -> Unit = {}) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = if (error) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (error) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            content()
        }
    }
}

@Composable
internal fun OpenBotChatApps(page: AppPage, target: String) {
    val bot = target.takeUnless { it.startsWith("connector:") }
    var id by rememberSaveable(target) { mutableStateOf(if (bot == null) target.removePrefix("connector:") else "telegram") }
    if (id !in connectorLabels) return Empty("Connector unavailable", "Choose a connector in settings.")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp).testTag("chatApps"),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (bot != null) {
            Text("Chat accounts belong to the server. Each account shows which bot handles messages.")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                connectorLabels.filterKeys { it in setOf("telegram","slack","discord","whatsapp","whatsapp-agent") }.forEach { (key,label) ->
                    FilterChip(id == key,{ id = key },{ Text(label) },enabled = !page.busy)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            ConnectorLogo(connectorBrands.getValue(id))
            Text(connectorLabels.getValue(id), style = MaterialTheme.typography.headlineMedium)
        }
        key(id) {
            val platform = id
            AppData(page, { connectorStatus(platform) }, observe = { update -> pollConnector(platform, update) }) { status ->
                if (page.peer.offline) {
                    SettingRow(connectorSummary(status, platform).label, "Connect to the server to manage this account")
                } else when (platform) {
                    "github" -> GitHubAccount(page,status)
                    "protonpass" -> ProtonPass(page,status)
                    "onepassword","bitwarden" -> PasswordManager(page,platform,status)
                    else -> MessagingAccount(page,platform,status,bot)
                }
            }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun GitHubAccount(page: AppPage, status: JsonObject) {
    val browser = connectorBrowser()
    val clipboard = LocalClipboardManager.current
    val available = status["available"] != JsonPrimitive(false)
    val state = status.string("state")
    val errorText = status.text("error")
    var previousState by remember { mutableStateOf(state) }

    LaunchedEffect(state) {
        if (previousState == "pending" && state != "pending") {
            page.peer.notifyChanged()
        }
        previousState = state
    }

    Text(
        when {
            !available -> "Not configured on host"
            state == "pending" -> "Waiting for GitHub authorization"
            state == "expired" -> "Expired · reconnect needed"
            else -> state.replaceFirstChar { it.uppercase() }
        },
        style = MaterialTheme.typography.titleSmall,
        color = if (state == "expired") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )

    if (!errorText.isNullOrBlank()) {
        ConnectorStatusCard(errorText, error = true)
    }

    if (!available) {
        ConnectorStatusCard("GitHub sign-in isn’t configured on this host server yet. Configure the GitHub App credentials on the host to connect GitHub.")
        return
    }

    if (state == "pending") {
        val userCode = status.text("userCode")
        val verifyUrl = platformPage("github", status.text("verificationUri"))
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "1. Copy this one-time code and open GitHub.\n2. Approve access in your browser.\n3. Return here — status updates automatically.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (userCode != null) {
                    Surface(
                        shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                userCode,
                                style = MaterialTheme.typography.headlineSmall,
                                fontFamily = FontFamily.Monospace,
                                modifier = Modifier.weight(1f).testTag("github.userCode"),
                            )
                            TextButton(onClick = { clipboard.setText(AnnotatedString(userCode)) }) {
                                Text("Copy")
                            }
                        }
                    }
                } else {
                    Text("Requesting device code from GitHub…", style = MaterialTheme.typography.bodySmall)
                }
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if (verifyUrl != null) {
                    Button(
                        onClick = {
                            if (userCode != null) clipboard.setText(AnnotatedString(userCode))
                            browser(verifyUrl)
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (userCode != null) "Copy code & open GitHub" else "Open GitHub")
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton({ page.revision++ }, enabled = !page.busy) { Text("Check now") }
                    TextButton({ page.run { page.peer.connector("github", "cancel") } }, enabled = !page.busy) {
                        Text("Cancel sign-in")
                    }
                }
            }
        }
        return
    }

    val accounts = (status["accounts"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    if ("github-accounts-v1" in page.peer.offered && accounts.isNotEmpty()) {
        accounts.forEach { account ->
            val login = account.text("login") ?: return@forEach
            val accState = account.text("state")?.takeIf { it in listOf("connected","expired") }
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                SettingRow(login, accState?.replaceFirstChar { it.uppercase() }) {
                    TextButton({ page.remove("Disconnect GitHub account $login?") {
                        page.peer.connector("github","disconnect-account",buildJsonObject { put("login",login) })
                    } }) { Text("Disconnect") }
                }
            }
        }
    } else if (state == "connected" || state == "expired") {
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            SettingRow(status.text("login") ?: "GitHub", if (state == "expired") "Expired" else "Connected") {
                TextButton({ page.remove("Disconnect GitHub from this server?") { page.peer.connector("github","disconnect") } }) {
                    Text("Disconnect")
                }
            }
        }
    }
    if (state == "connected") {
        platformPage("github", status.text("installUrl"))?.let { installUrl ->
            OutlinedButton({ browser(installUrl) }, modifier = Modifier.fillMaxWidth()) {
                Text("Choose repositories on GitHub")
            }
        }
    }
    if (state != "connected" || "github-accounts-v1" in page.peer.offered) {
        Button({ page.run { page.peer.connector("github","connect") } }, enabled = !page.busy, modifier = Modifier.fillMaxWidth()) {
            Text(if (state == "connected") "Add account" else if (state == "expired") "Reconnect GitHub" else "Connect GitHub")
        }
    }
}

@Composable
private fun PasswordManager(page: AppPage, id: String, status: JsonObject) {
    val state = status.string("state")
    val errorText = status.text("error")
    var prevState by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (prevState == "connecting" && state != "connecting") page.peer.notifyChanged()
        prevState = state
    }
    Text(state.replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleSmall)
    if (!errorText.isNullOrBlank()) {
        ConnectorStatusCard(errorText, error = true)
    }
    if (state == "connecting") {
        ConnectorStatusCard("Connecting to ${connectorLabels[id]}…") {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
    if (state != "disconnected") {
        if (id == "onepassword" && state == "connected") {
            val vaults = (status["vaultNames"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
            val count = (status["loginCount"] as? JsonPrimitive)?.intOrNull
            if (vaults.isNotEmpty() || count != null) {
                ConnectorStatusCard(
                    listOfNotNull(
                        count?.let { "$it login${if (it == 1) "" else "s"}" },
                        if (vaults.isNotEmpty()) "${vaults.size} vault${if (vaults.size == 1) "" else "s"}: ${vaults.joinToString()}" else null,
                    ).joinToString(" · "),
                )
            }
        } else if (id == "bitwarden" && state == "connected") {
            status.text("serverUrl")?.let { ConnectorStatusCard("Server · $it") }
        }
        TextButton({ page.remove("Disconnect ${connectorLabels[id]} from this server?") { page.peer.connector(id,"disconnect") } }) {
            Text("Disconnect")
        }
        return
    }
    val values = remember(id) {
        mutableStateMapOf<String, String>().apply {
            if (id == "bitwarden") put("serverUrl", "https://vault.bitwarden.com")
        }
    }
    var validationError by remember(id) { mutableStateOf<String?>(null) }
    val fields = if (id == "onepassword") mapOf("token" to "Service account token")
        else mapOf("serverUrl" to "Bitwarden server URL","clientId" to "Client ID","clientSecret" to "Client secret",
            "masterPassword" to "Master password")
    Text("Credentials will be sent to ${page.ws.saved.shown}. Only connect to a server you trust.")
    fields.forEach { (key,label) ->
        if (key == "serverUrl") OutlinedTextField(
            values[key].orEmpty(),
            { values[key] = it; validationError = null },
            Modifier.fillMaxWidth(),
            label = { Text(label) },
            singleLine = true,
        )
        else SecretField(values[key].orEmpty(),{ values[key] = it; validationError = null },label,enabled = !page.busy,password = key == "masterPassword")
    }
    validationError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    Button({
        if (id == "bitwarden" && values["serverUrl"]?.trim()?.toHttpUrlOrNull()?.isHttps != true) {
            validationError = "Enter a valid https:// Bitwarden server URL."
            return@Button
        }
        page.run {
            val result = page.peer.connector(id, "connect", buildJsonObject {
                values.forEach { (key, value) -> put(key, if (key == "masterPassword") value else value.trim()) }
            })
            values.clear()
            if (id == "bitwarden") values["serverUrl"] = "https://vault.bitwarden.com"
            if (result.text("state") !in listOf("connected", "connecting")) {
                page.notice = result.text("error") ?: "Connection failed. Check the credentials."
            }
        }
    }, enabled = !page.busy && fields.keys.all { !values[it].isNullOrBlank() }, modifier = Modifier.fillMaxWidth()) { Text("Connect") }
}

@Composable
private fun MessagingAccount(page: AppPage, id: String, status: JsonObject, botId: String?) {
    val host by page.ws.state.collectAsStateWithLifecycle()
    val accounts = status.rows("connections")
    val whatsapp = id == "whatsapp"
    val agent = id == "whatsapp-agent"
    val browser = connectorBrowser()
    val vm = viewModel<MessagingReturnViewModel>(key = "${page.ws.saved.place.id}:$id")
    val scopeKey = "${page.ws.saved.place.id}:$id"
    SideEffect { vm.bind(scopeKey) }
    val arrivedReturn by pendingMessagingReturn.asStateFlow().collectAsState()

    LaunchedEffect(page.ws, id, arrivedReturn, vm.nonce, page.peer) {
        val address = arrivedReturn ?: return@LaunchedEffect
        if (page.peer.offline || vm.completing) return@LaunchedEffect
        val expectedPlatform = when {
            address.startsWith("openbot://slack-workspace") -> "slack"
            address.startsWith("openbot://discord-guild") -> "discord"
            else -> return@LaunchedEffect
        }
        if (expectedPlatform != id) return@LaunchedEffect
        val pending = vm.nonce
        if (pending == null) {
            consumeMessagingReturn(address)
            vm.error = "No pending ${connectorLabels[id]} sign-in was active. Tap Connect to start again."
            return@LaunchedEffect
        }
        // Both the nonce and incoming URL key this effect. Keep them until the RPC finishes.
        vm.completing = true
        vm.error = null
        try {
            if (!page.peer.completeMessaging(id, pending, address)) {
                vm.error = "The server declined this ${connectorLabels[id]} connection."
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            consumeMessagingReturn(address)
            vm.error = "That return belongs to another sign-in attempt. Finish the latest one."
            return@LaunchedEffect
        } catch (e: Exception) {
            vm.error = integrationError(e)
        } finally {
            vm.completing = false
        }
        consumeMessagingReturn(address)
        vm.nonce = null
        page.revision++
    }

    if (id == "telegram" && vm.awaitingTelegram) {
        val initialCount = remember(scopeKey) { accounts.size }
        LaunchedEffect(accounts.size) {
            if (accounts.size > initialCount) {
                vm.awaitingTelegram = false
                page.peer.notifyChanged()
            }
        }
        ResumedReadEffect(vm.awaitingTelegram, scopeKey) {
            repeat(40) {
                delay(if (it == 0) 400 else 3000)
                page.revision++
            }
            vm.awaitingTelegram = false
        }
    }

    fun connect(place: String? = null, workspace: String? = null) = page.run {
        vm.error = null
        val result = page.peer.connector(id, if (workspace == null) "connect" else "reconnect", buildJsonObject {
            if (workspace != null) put("workspaceId", workspace) else put("place", place)
        })
        val rawUrl = result.text("url")
        if (rawUrl == null) {
            vm.error = "${connectorLabels[id]} isn’t configured on this host yet. Configure the ${connectorLabels[id]} integration on the host server first."
            return@run
        }
        val safe = platformPage(id, rawUrl)
        if (safe == null) {
            vm.error = "The host returned an unexpected ${connectorLabels[id]} authorization link."
            return@run
        }
        if (id == "telegram") {
            vm.awaitingTelegram = true
        } else {
            vm.nonce = result.checked(key = "nonce").string("nonce")
        }
        browser(safe)
    }

    val shared = id == "telegram" || whatsapp
    val sharedBot = if (shared) host.bots.find { bot -> accounts.any { it.text("orchestratorAgentId") == bot.id } } else null
    if (id == "discord") ConnectorStatusCard("Choose a server on Discord’s authorization page. If the list is empty, switch to an account with Manage Server permission or ask a server admin to grant it.")
    if (accounts.isEmpty()) Text("No connected accounts.", color = MaterialTheme.colorScheme.onSurfaceVariant)
    accounts.forEach { account ->
        val workspace = account.string("workspaceId")
        val name = account.string("workspaceName").ifBlank { workspace }
        val enabled = account.flag("enabled")
        val assigned = sharedBot ?: host.bots.find { it.id == account.text("orchestratorAgentId") }
        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(listOfNotNull(account.text("state")?.replace('_',' '),if (enabled) "Enabled" else "Disabled",assigned?.name ?: "No assigned bot").joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!agent) {
                        OutlinedButton({ page.run { page.peer.chatAccount(id,workspace,!enabled) } },enabled = !page.busy) {
                            Text(if (enabled) "Disable" else "Enable")
                        }
                        TextButton({ connect(workspace = workspace) },enabled = !page.busy) { Text("Reconnect") }
                        if (assigned == null) TextButton({ page.run {
                            page.peer.connector(id,"orchestrator",buildJsonObject {
                                if (!whatsapp) put("workspaceId", workspace.takeUnless { id == "telegram" })
                            })
                        } },enabled = !page.busy) { Text("Add bot") }
                    }
                    if (whatsapp && "whatsapp-unlink-v1" in page.peer.offered) TextButton({ page.remove("Sign the server out of WhatsApp for $name? Its settings stay, and you can link the phone again.") {
                        page.peer.unlinkWhatsApp(workspace)
                    } },enabled = !page.busy) { Text("Unlink phone") }
                    TextButton({ page.remove("Disconnect $name? This may also delete the bot that handles messages for this account.") {
                        page.peer.chatAccount(id,workspace,null)
                    } },enabled = !page.busy) { Text("Disconnect",color = MaterialTheme.colorScheme.error) }
                }
                if (whatsapp) WhatsAppRequests(page,status,workspace)
                if (whatsapp) WhatsAppNotices(page,workspace)
            }
        }
    }

    vm.error?.let { ConnectorStatusCard(it, error = true) }

    if (vm.completing) {
        ConnectorStatusCard("Finishing ${connectorLabels[id]} connection…") {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    } else if (vm.nonce != null) {
        ConnectorStatusCard("Complete authorization in ${connectorLabels[id]} in your browser, then return here.") {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton({ vm.nonce = null; vm.error = null }) { Text(if (id == "discord") "Cancel and choose another account" else "Cancel pending connection") }
        }
    } else if (id == "telegram" && vm.awaitingTelegram) {
        ConnectorStatusCard("Tap Start in Telegram (or add the bot to your group), then return here. Status checks automatically.") {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton({ page.revision++ }) { Text("Check now") }
                TextButton({ vm.awaitingTelegram = false }) { Text("Done") }
            }
        }
    }

    when {
        agent -> WhatsAppAgent(page,botId)
        whatsapp -> WhatsAppLink(page)
        id == "telegram" -> {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ connect("direct") }, enabled = !page.busy) { Text("Connect direct chat") }
                OutlinedButton({ connect("group") },enabled = !page.busy) { Text("Connect group") }
            }
        }
        vm.nonce == null && !vm.completing -> Button({ connect() }, enabled = !page.busy, modifier = Modifier.fillMaxWidth()) {
            Text("Connect ${connectorLabels[id]}")
        }
    }
}

@Composable
private fun WhatsAppAgent(page: AppPage, botId: String?) {
    val state by page.ws.state.collectAsStateWithLifecycle()
    var bot by remember { mutableStateOf(botId) }
    var token by remember { mutableStateOf("") }
    Text("Choose the bot that will handle this WhatsApp account.")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        state.bots.forEach { item -> FilterChip(bot == item.id,{ bot = item.id },{ Text(item.name) }) }
    }
    SecretField(token,{ token = it },"WhatsApp agent token")
    Button({ page.run {
        page.peer.connector("whatsapp-agent","connect",buildJsonObject { put("token",token.trim()); put("agentId",bot) })
        token = ""
    } },enabled = !page.busy && token.trim().length in 1..2048 && state.bots.any { it.id == bot }) { Text("Connect account") }
}

@Suppress("DEPRECATION")
@Composable
private fun WhatsAppLink(page: AppPage) {
    val clipboard = LocalClipboardManager.current
    val vm = viewModel<WhatsAppLinkViewModel>()
    val scopeKey = page.ws.saved.place.id
    SideEffect { vm.bind(scopeKey) }
    var phone by remember { mutableStateOf("") }
    var own by remember { mutableStateOf(true) }

    LaunchedEffect(page.peer, scopeKey) {
        if (!vm.checkedInitial && !page.peer.offline) {
            vm.checkedInitial = true
            runCatching { page.peer.connector("whatsapp", "link/state") }.getOrNull()?.let { existing ->
                if (existing.text("status") == "waiting") vm.link = existing
            }
        }
    }

    val linkStatus = vm.link?.text("status")
    ResumedReadEffect(linkStatus, page.peer, scopeKey) {
        if (linkStatus != "waiting" || page.peer.offline) return@ResumedReadEffect
        while (isActive && vm.link?.text("status") == "waiting") {
            delay(2500)
            val next = try {
                page.peer.connector("whatsapp", "link/state")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is RpcFailure.Http && e.status in setOf(401, 403, 404)) {
                    vm.error = integrationError(e)
                    vm.link = null
                    break
                }
                continue
            }
            vm.link = next
            when (next.text("status")) {
                "linked" -> {
                    vm.link = null
                    vm.error = null
                    page.peer.notifyChanged()
                    page.revision++
                    break
                }
                "failed" -> {
                    vm.error = next.text("error") ?: "Couldn’t link WhatsApp. Try starting again."
                    vm.link = null
                    break
                }
            }
        }
    }

    vm.error?.let { ConnectorStatusCard(it, error = true) }

    if (linkStatus == "waiting") {
        val rawCode = vm.link?.text("code")
        val formattedCode = rawCode?.let { if (it.length == 8 && '-' !in it) "${it.take(4)}-${it.drop(4)}" else it }
        Surface(
            shape = RoundedCornerShape(22.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Open WhatsApp → Linked devices → Link a device → Link with phone number instead, and enter this code:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            formattedCode ?: "Waiting for code…",
                            style = MaterialTheme.typography.headlineMedium,
                            fontFamily = FontFamily.Monospace,
                            modifier = Modifier.weight(1f),
                        )
                        if (rawCode != null) {
                            TextButton(onClick = { clipboard.setText(AnnotatedString(rawCode)) }) { Text("Copy") }
                        }
                    }
                }
                LinearProgressIndicator(Modifier.fillMaxWidth())
                TextButton({ page.run { page.peer.connector("whatsapp", "link/cancel"); vm.link = null } }) {
                    Text("Cancel linking")
                }
            }
        }
    } else {
        SecretField(phone,{ phone = it; vm.error = null },"Number including country code")
        SettingRow("My own number") { Switch(own,{ own = it }) }
        Button({ page.run {
            vm.error = null
            val number = phone.filterNot { it.isWhitespace() || it in "()+-" }
            if (!number.matches(Regex("[0-9]{5,20}"))) {
                vm.error = "Enter a valid phone number including country code (5–20 digits)."
                return@run
            }
            val started = page.peer.connector("whatsapp","link/start",buildJsonObject {
                put("method","code"); put("phoneNumber",number); put("ownNumber",own)
            })
            if (started.text("status") == "failed") {
                vm.error = started.text("error") ?: "Couldn’t start WhatsApp linking."
            } else {
                vm.link = started
                phone = ""
            }
        } }, enabled = !page.busy && phone.isNotBlank(), modifier = Modifier.fillMaxWidth()) { Text("Link number") }
    }
}

/** Whether the agent tells a private group that something failed, and in which language. */
@Composable
private fun WhatsAppNotices(page: AppPage, workspace: String) {
    if ("whatsapp-failure-notices-v1" !in page.peer.offered) return
    val notices by produceState<FailureNotices?>(null, page.revision, workspace) {
        value = try { page.peer.failureNotices().find { it.workspace == workspace } } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    val row = notices ?: return
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("Say in private groups when a reply failed", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(row.privateGroups, { on -> page.run { page.peer.setFailureNotices(workspace, privateGroups = on) } }, enabled = !page.busy)
    }
    if ("whatsapp-notice-language-v1" in page.peer.offered) {
        var open by remember { mutableStateOf(false) }
        fun name(code: String) = if (code == "system") "Same as the server" else java.util.Locale.forLanguageTag(code).let { it.getDisplayName(it).replaceFirstChar(Char::uppercase) }
        Box {
            TextButton({ open = true }, enabled = !page.busy) { Text("Notices in ${name(row.language)}") }
            DropdownMenu(open, { open = false }) {
                noticeLanguages.forEach { code -> DropdownMenuItem({ Text(name(code)) }, { open = false; page.run { page.peer.setFailureNotices(workspace, language = code) } }) }
            }
        }
    }
}

@Composable
private fun WhatsAppRequests(page: AppPage, status: JsonObject, workspace: String) {
    val details = (status["accounts"] as? JsonArray)?.filterIsInstance<JsonObject>()?.find { it.text("workspaceId") == workspace } ?: return
    (details["pendingRequests"] as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach { request ->
        val code = request.text("code") ?: return@forEach
        Text("Pairing request · ${request.text("name").orEmpty()} · $code")
        Row {
            listOf(true,false).forEach { approve ->
                TextButton({ page.run {
                    page.peer.connector("whatsapp","requests/answer",buildJsonObject {
                        put("workspaceId",workspace); put("code",code); put("approve",approve)
                    })
                } },enabled = !page.busy) { Text(if (approve) "Approve" else "Decline") }
            }
        }
    }
    (details["allowedSenders"] as? JsonArray)?.filterIsInstance<JsonObject>()?.forEach { sender ->
        val senderId = sender.text("id") ?: return@forEach
        val name = sender.text("name") ?: senderId
        SettingRow(name,"Allowed sender") {
            TextButton({ page.remove("Remove $name from allowed senders?") {
                page.peer.connector("whatsapp","senders/remove",buildJsonObject {
                    put("workspaceId",workspace); put("senderId",senderId)
                })
            } }) { Text("Remove") }
        }
    }
}

@Suppress("DEPRECATION")
@Composable
private fun ProtonPass(page: AppPage, status: JsonObject) {
    val browser = connectorBrowser()
    val clipboard = LocalClipboardManager.current
    val state = status.string("state")
    val step = status.text("step")
    val errorCode = status.text("errorCode")
    val errorText = when (errorCode) {
        "plan" -> "Your Proton account plan doesn’t support Proton Pass integration on this host."
        "extra-password" -> "Incorrect extra password. Check your Proton Pass extra password and try again."
        "expired" -> "Your Proton Pass session expired. Sign in again."
        else -> status.text("error")
    }
    val methods = status["methods"] as? JsonArray
    var value by remember(step) { mutableStateOf("") }
    var prevState by remember { mutableStateOf(state) }
    LaunchedEffect(state) {
        if (prevState == "signing-in" && state == "connected") page.peer.notifyChanged()
        prevState = state
    }
    fun connect(kind: String) = page.run {
        page.peer.connector("protonpass","connect",buildJsonObject {
            putJsonObject("method") {
                put("kind",kind)
                if (kind == "key") put("key",value.trim())
                if (kind == "extra-password") put("password",value)
            }
        })
        value = ""
    }
    Text(if (errorCode == "expired") "Expired" else state.replace('-',' ').replaceFirstChar { it.uppercase() },
        style = MaterialTheme.typography.titleSmall)
    if (!errorText.isNullOrBlank()) {
        ConnectorStatusCard(errorText, error = true)
    }
    if (state == "connected") {
        val vaults = (status["vaultNames"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty()
        val count = (status["loginCount"] as? JsonPrimitive)?.intOrNull
        if (vaults.isNotEmpty() || count != null) {
            ConnectorStatusCard(
                listOfNotNull(
                    count?.let { "$it login${if (it == 1) "" else "s"}" },
                    if (vaults.isNotEmpty()) "${vaults.size} vault${if (vaults.size == 1) "" else "s"}: ${vaults.joinToString()}" else null,
                ).joinToString(" · "),
            )
        }
        TextButton({ page.remove("Disconnect Proton Pass?") { page.peer.connector("protonpass","disconnect") } }) { Text("Disconnect") }
        return
    }
    val waiting = state == "signing-in"
    if (waiting) {
        if (step == "browser") {
            val signInUrl = platformPage("protonpass", status.text("signInUrl"))
            ConnectorStatusCard(
                if (signInUrl != null) "Open Proton Pass in your browser to finish signing in, then return here."
                else "Preparing Proton Pass sign-in link on the host…",
            ) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
                if (signInUrl != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ browser(signInUrl) }, modifier = Modifier.weight(1f)) { Text("Open Proton Pass") }
                        OutlinedButton({ clipboard.setText(AnnotatedString(signInUrl)) }) { Text("Copy link") }
                    }
                }
            }
        }
        TextButton({ page.run { page.peer.connector("protonpass","cancel") } }) { Text("Cancel sign-in") }
    } else if (methods?.contains(JsonPrimitive("browser")) == true) {
        Button({ connect("browser") }, enabled = !page.busy, modifier = Modifier.fillMaxWidth()) { Text("Sign in with browser") }
    }
    if (step == "extra-password" || !waiting && methods?.contains(JsonPrimitive("key")) == true) {
        val extra = step == "extra-password"
        SecretField(value,{ value = it },if (extra) "Extra password" else "Access key",password = extra)
        Button({ connect(if (extra) "extra-password" else "key") }, enabled = !page.busy && value.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text("Connect")
        }
    }
}
