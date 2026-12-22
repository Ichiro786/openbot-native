package bot.openbot.nativeapp.ui.settings

import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.Image
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import bot.openbot.nativeapp.R
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

// No replay. A callback is only useful while the matching account screen is still waiting for it.
private val messagingReturns = MutableSharedFlow<String>(extraBufferCapacity = 1)

internal fun receiveMessagingReturn(address: String): Boolean {
    if (!address.startsWith("openbot://slack-workspace") && !address.startsWith("openbot://discord-guild")) return false
    if (address.length <= 65536) messagingReturns.tryEmit(address)
    return true
}

@Composable
internal fun connectorSummaries(page: AppPage): Map<String,ConnectorSummary> {
    val rows = remember { mutableStateMapOf<String,ConnectorSummary>() }
    val state by page.ws.state.collectAsStateWithLifecycle()
    val bots = remember(state.bots) { state.bots.map { it.id }.toSet() }
    LaunchedEffect(page.peer, page.revision, bots) {
        connectorLabels.keys.filter(page.peer::hasConnector).forEach { id ->
            launch {
                val peer = page.peer
                if (rows[id] == null && !peer.offline) {
                    try { rows[id] = connectorSummary(peer.connectorRead(id), id, bots) }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { }
                }
                rows[id] = try { connectorSummary(peer.connectorStatus(id), id, bots) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) {
                    if (e is RpcFailure.Http && e.status == 403) ConnectorSummary("Admin access required", false)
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
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, address.toUri()).apply {
                putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
                putExtra("android.support.customtabs.extra.TITLE_VISIBILITY", 1)
            })
        } catch (_: android.content.ActivityNotFoundException) {
            android.widget.Toast.makeText(context, "Install a browser to continue sign-in.", android.widget.Toast.LENGTH_LONG).show()
        }
    }
}

@Composable
internal fun OpenBotChatApps(page: AppPage, target: String) {
    val bot = target.takeUnless { it.startsWith("connector:") }
    var id by remember(target) { mutableStateOf(if (bot == null) target.removePrefix("connector:") else "telegram") }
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
            AppData(page, { connectorStatus(platform) }) { status ->
                if (page.peer.offline) {
                    SettingRow(connectorSummary(status, platform).label, "Connect to the server to manage this account")
                } else when (platform) {
                    "github" -> GitHubAccount(page,status)
                    "protonpass" -> ProtonPass(page,status)
                    "onepassword","bitwarden" -> PasswordManager(page,platform,status.string("state"))
                    else -> MessagingAccount(page,platform,status,bot)
                }
            }
        }
    }
}

@Composable
private fun GitHubAccount(page: AppPage, status: JsonObject) {
    val browser = connectorBrowser()
    val state = status.string("state")
    Text(state.replaceFirstChar { it.uppercase() })
    if (state == "pending") {
        LaunchedEffect(page.revision) { delay(3000); page.revision++ }
        status.text("userCode")?.let { Text(it,style = MaterialTheme.typography.headlineSmall) }
        platformPage("github",status.text("verificationUri"))?.let { address ->
            Button({ page.run { browser(address) } }) { Text("Enter code on GitHub") }
        }
        TextButton({ page.run { page.peer.connector("github","cancel") } }) { Text("Cancel sign-in") }
        return
    }
    val accounts = (status["accounts"] as? JsonArray)?.filterIsInstance<JsonObject>().orEmpty()
    if ("github-accounts-v1" in page.peer.offered && accounts.isNotEmpty()) {
        accounts.forEach { account ->
            val login = account.text("login") ?: return@forEach
            SettingRow(login,account.text("state")?.takeIf { it in listOf("connected","expired") }) {
                TextButton({ page.remove("Disconnect GitHub account $login?") {
                    page.peer.connector("github","disconnect-account",buildJsonObject { put("login",login) })
                } }) { Text("Disconnect") }
            }
        }
    } else if (state == "connected" || state == "expired") {
        Text(status.text("login").orEmpty())
        TextButton({ page.remove("Disconnect GitHub from this server?") { page.peer.connector("github","disconnect") } }) {
            Text("Disconnect")
        }
    }
    if (state != "connected" || "github-accounts-v1" in page.peer.offered) {
        Button({ page.run { page.peer.connector("github","connect") } },enabled = !page.busy) {
            Text(if (state == "connected") "Add account" else "Connect GitHub")
        }
    }
}

@Composable
private fun PasswordManager(page: AppPage, id: String, state: String) {
    Text(state.replaceFirstChar { it.uppercase() })
    if (state == "connecting") LaunchedEffect(page.revision) { delay(3000); page.revision++ }
    if (state != "disconnected") {
        TextButton({ page.remove("Disconnect ${connectorLabels[id]} from this server?") { page.peer.connector(id,"disconnect") } }) {
            Text("Disconnect")
        }
        return
    }
    val values = remember { mutableStateMapOf<String,String>() }
    val fields = if (id == "onepassword") mapOf("token" to "Service account token")
        else mapOf("serverUrl" to "Bitwarden server URL","clientId" to "Client ID","clientSecret" to "Client secret",
            "masterPassword" to "Master password")
    Text("Credentials will be sent to ${page.ws.saved.shown}. Only connect to a server you trust.")
    fields.forEach { (key,label) ->
        if (key == "serverUrl") OutlinedTextField(values[key].orEmpty(),{ values[key] = it },label = { Text(label) },singleLine = true)
        else SecretField(values[key].orEmpty(),{ values[key] = it },label,enabled = !page.busy,password = key == "masterPassword")
    }
    Button({ page.run {
        if (id == "bitwarden") require(values["serverUrl"]?.toHttpUrlOrNull()?.isHttps == true)
        val result = page.peer.connector(id,"connect", buildJsonObject { values.forEach { (key,value) -> put(key,value) } })
        values.clear()
        if (result.text("state") !in listOf("connected","connecting")) page.notice = "Connection failed. Check the credentials."
    } },enabled = !page.busy && fields.keys.all { !values[it].isNullOrBlank() }) { Text("Connect") }
}

@Composable
private fun MessagingAccount(page: AppPage, id: String, status: JsonObject, botId: String?) {
    val host by page.ws.state.collectAsStateWithLifecycle()
    val accounts = status.rows("connections")
    val whatsapp = id == "whatsapp"
    val agent = id == "whatsapp-agent"
    val browser = connectorBrowser()
    var nonce by remember(page.ws, id) { mutableStateOf<String?>(null) }
    LaunchedEffect(page.ws, id) {
        messagingReturns.collect { address ->
            val pending = nonce
            val grant = pending?.let { messagingGrant(id, it, address) }
            if (pending != null && grant != null) {
                nonce = null
                try {
                    val result = page.peer.connector(id, "complete", buildJsonObject {
                        put("nonce", pending)
                        put("grant", grant)
                    })
                    if (!result.flag("accepted")) page.notice = "The server declined this connection."
                    page.revision++
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { page.notice = integrationError(e) }
            }
        }
    }
    fun connect(place: String? = null, workspace: String? = null) = page.run {
        val result = page.peer.connector(id, if (workspace == null) "connect" else "reconnect", buildJsonObject {
            if (workspace != null) put("workspaceId", workspace) else put("place", place)
        })
        result.text("url")?.let { address ->
            val safe = platformPage(id, address) ?: malformed()
            if (id != "telegram") nonce = result.checked(key = "nonce").string("nonce")
            browser(safe)
        }
    }
    val shared = id == "telegram" || whatsapp
    val sharedBot = if (shared) host.bots.find { bot -> accounts.any { it.text("orchestratorAgentId") == bot.id } } else null
    if (accounts.isEmpty()) Text("No connected accounts.")
    accounts.forEach { account ->
        val workspace = account.string("workspaceId")
        val name = account.string("workspaceName").ifBlank { workspace }
        val enabled = account.flag("enabled")
        val assigned = sharedBot ?: host.bots.find { it.id == account.text("orchestratorAgentId") }
        Text(name,style = MaterialTheme.typography.titleMedium)
        Text(listOfNotNull(account.text("state")?.replace('_',' '),if (enabled) "Enabled" else "Disabled",assigned?.name ?: "No assigned bot").joinToString(" · "))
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
            TextButton({ page.remove("Disconnect $name? This may also delete the bot that handles messages for this account.") {
                page.peer.chatAccount(id,workspace,null)
            } },enabled = !page.busy) { Text("Disconnect",color = MaterialTheme.colorScheme.error) }
        }
        if (whatsapp) WhatsAppRequests(page,status,workspace)
    }
    when {
        agent -> WhatsAppAgent(page,botId)
        whatsapp -> WhatsAppLink(page)
        id == "telegram" -> {
            Button({ connect("direct") }, enabled = !page.busy) { Text("Connect direct chat") }
            OutlinedButton({ connect("group") },enabled = !page.busy) { Text("Connect group") }
        }
        nonce == null -> Button({ connect() }, enabled = !page.busy) { Text("Connect ${connectorLabels[id]}") }
        else -> TextButton({ nonce = null }) { Text("Cancel pending connection") }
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

@Composable
private fun WhatsAppLink(page: AppPage) {
    var phone by remember { mutableStateOf("") }
    var own by remember { mutableStateOf(true) }
    var link by remember { mutableStateOf<JsonObject?>(null) }
    if (link?.text("status") == "waiting") {
        LaunchedEffect(Unit) {
            try {
                while (link?.text("status") == "waiting") {
                    delay(2500)
                    link = page.peer.connector("whatsapp","link/state")
                }
                if (link?.text("status") == "linked") page.revision++ else page.notice = "Couldn’t link WhatsApp."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { page.notice = integrationError(e) }
        }
        Text("Enter this code in WhatsApp under Linked devices.")
        Text(link?.text("code") ?: "Waiting for code…",style = MaterialTheme.typography.headlineMedium)
        TextButton({ page.run { page.peer.connector("whatsapp","link/cancel"); link = null } }) { Text("Cancel linking") }
    } else {
        SecretField(phone,{ phone = it },"Number including country code")
        SettingRow("My own number") { Switch(own,{ own = it }) }
        Button({ page.run {
            val number = phone.filterNot { it.isWhitespace() || it in "()+-" }
            require(number.matches(Regex("[0-9]{5,20}")))
            link = page.peer.connector("whatsapp","link/start",buildJsonObject {
                put("method","code"); put("phoneNumber",number); put("ownNumber",own)
            })
            if (link?.text("status") == "failed") page.notice = "Couldn’t start WhatsApp linking."
            phone = ""
        } },enabled = !page.busy && phone.isNotBlank()) { Text("Link number") }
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

@Composable
private fun ProtonPass(page: AppPage, status: JsonObject) {
    val browser = connectorBrowser()
    val state = status.string("state")
    val step = status.text("step")
    val methods = status["methods"] as? JsonArray
    var value by remember(step) { mutableStateOf("") }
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
    Text(if (status.text("errorCode") == "expired") "Expired" else state.replace('-',' '))
    if (state == "connected") {
        TextButton({ page.remove("Disconnect Proton Pass?") { page.peer.connector("protonpass","disconnect") } }) { Text("Disconnect") }
        return
    }
    val waiting = state == "signing-in"
    if (waiting) {
        if (step != "extra-password") LaunchedEffect(page.revision) { delay(3000); page.revision++ }
        if (step == "browser") platformPage("protonpass",status.text("signInUrl"))?.let {
            Button({ page.run { browser(it) } }) { Text("Open Proton Pass") }
        }
        TextButton({ page.run { page.peer.connector("protonpass","cancel") } }) { Text("Cancel sign-in") }
    } else if (methods?.contains(JsonPrimitive("browser")) == true) {
        Button({ connect("browser") },enabled = !page.busy) { Text("Sign in with browser") }
    }
    if (step == "extra-password" || !waiting && methods?.contains(JsonPrimitive("key")) == true) {
        val extra = step == "extra-password"
        SecretField(value,{ value = it },if (extra) "Extra password" else "Access key",password = extra)
        Button({ connect(if (extra) "extra-password" else "key") },enabled = !page.busy && value.isNotBlank()) { Text("Connect") }
    }
}
