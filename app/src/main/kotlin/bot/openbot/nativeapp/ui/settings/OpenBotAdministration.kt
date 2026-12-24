package bot.openbot.nativeapp.ui.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ReceiptLong
import androidx.compose.material.icons.rounded.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.platform.panels
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.openbot.AccountClient
import bot.openbot.nativeapp.protocol.openbot.MobileDevice
import bot.openbot.nativeapp.protocol.openbot.RemoteDirectory
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Date

// Account and directory requests use the paired account issuer, even if Team is reconnecting.
@Composable
private fun <T : Any> AccountRows(title: String, version: Any?, read: suspend () -> T, rows: @Composable (T) -> Unit) {
    var reload by remember { mutableIntStateOf(0) }
    var data by remember(version) { mutableStateOf<T?>(null) }
    var problem by remember(version) { mutableStateOf<String?>(null) }
    LaunchedEffect(version, reload) {
        problem = null
        try { data = read() }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { data = null; problem = integrationError(e) }
    }
    SectionLabel(title)
    val value = data
    when {
        value != null -> rows(value)
        problem != null -> SettingRow(problem.orEmpty(), "Tap to retry", Icons.Rounded.Refresh, onClick = { reload++ })
        else -> SettingsSkeleton(1)
    }
}

@Composable
internal fun OpenBotAccount(model: AppModel, ws: Workspace, current: String) = key(ws) {
    val client = remember { AccountClient() }
    val peer by ws.integrations.collectAsStateWithLifecycle()
    val revision by ws.integrationRevision.collectAsStateWithLifecycle()
    var version by remember { mutableIntStateOf(0) }
    var editing by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    fun profile(name: String?) {
        if (busy) return
        busy = true
        issue = null
        scope.launch {
            try { model.refreshProfile(ws, name) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { issue = integrationError(e) }
            finally { busy = false }
        }
    }
    SettingRow("Edit profile name", current, Icons.Rounded.Edit, onClick = { if (!busy) editing = true })
    SettingRow("Refresh account", ws.saved.shown, Icons.Rounded.Refresh, onClick = { if (!busy) { version++; profile(null) } })
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    issue?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
    if (editing) {
        var name by remember { mutableStateOf(current) }
        GlassDialog("Edit profile", { editing = false }, DialogAction("Save") {
            editing = false
            profile(name)
        }, DialogAction("Cancel") { editing = false }) {
            DialogField(name, { name = it.take(120) }, "Name (3–20 characters)")
        }
    }
    AccountRows("Billing", version, { model.mobileRequest(ws, client::billing) }) {
        SettingRow(if (!it.available) "Billing unavailable" else if (it.customer) "Billing account" else "No billing account",
            if (it.available) "${it.servers} servers · Read only" else null, Icons.AutoMirrored.Rounded.ReceiptLong)
    }
    val creditRevision = peer?.creditRevision?.collectAsStateWithLifecycle()?.value
    AccountRows("Credits", version to creditRevision, { model.mobileRequest(ws, client::credits)?.toString() ?: "Unavailable" }) {
        SettingRow("Balance", it, Icons.Rounded.Paid)
    }
    val connected = peer
    if (connected != null) key(connected) {
        AccountRows("Server roles", version.toLong() + revision, { connected.summary(AdminPage.Roles) }) { rows ->
            if (rows.isEmpty()) SettingRow("No roles", icon = Icons.Rounded.Badge)
            rows.forEach { SettingRow(it.title, it.detail, Icons.Rounded.Badge) }
        }
    } else SettingRow("Server roles", "Waiting for the server connection")
    AccountRows("Invitations", version, { model.mobileRequest(ws) { RemoteDirectory(it).invitations() } }) { invites ->
        if (invites.isEmpty()) SettingRow("No invitations", icon = Icons.Rounded.Mail)
        invites.forEach { invite ->
            SettingRow(invite.role, when {
                invite.revoked -> "Revoked"
                invite.used -> "Used"
                invite.permanent -> "Permanent"
                else -> "Expiry · ${Date(invite.expires)}"
            }, Icons.Rounded.Mail)
        }
    }
    AccountRows("Ownership", version, { model.mobileRequest(ws) { RemoteDirectory(it).transferExpiry() }
        ?.let { "Transfer expiry · ${Date(it)}" } ?: "No pending transfer" }) { SettingRow(it, icon = Icons.Rounded.AdminPanelSettings) }
}

@Composable
internal fun MobileDevices(model: AppModel, ws: Workspace, back: () -> Unit) { key(ws) {
    val client = remember { AccountClient() }
    var version by remember { mutableIntStateOf(0) }
    var remove by remember { mutableStateOf<MobileDevice?>(null) }
    var busy by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState())) {
        GlassTopBar("Account sessions", back, subtitle = ws.saved.shown) {
            TextButton({ version++ }, enabled = !busy) { Text("Refresh") }
        }
        issue?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        AccountRows("Devices", version, { model.mobileRequest(ws, client::devices) }) { devices ->
            if (devices.isEmpty()) SettingRow("No registered devices")
            devices.forEach { device ->
                SettingRow(device.name, if (device.current) "This device" else device.kind, trailing = {
                    if (device.revocable) TextButton({ remove = device }, enabled = !busy) { Text("Revoke") }
                })
            }
        }
    }
    remove?.let { device ->
        GlassDialog("Revoke session?", device.name, { remove = null }, DialogAction("Revoke", destructive = true) {
            remove = null
            busy = true
            issue = null
            scope.launch {
                try { model.mobileRequest(ws) { client.disconnect(it, device) }; version++ }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { issue = integrationError(e) }
                finally { busy = false }
            }
        }, DialogAction("Cancel") { remove = null })
    }
} }

@Composable
internal fun OpenBotInbox(ws: Workspace, back: () -> Unit, open: (String?, String?, String?) -> Unit) {
    IntegrationPage(ws, "Needs you", back) { session, revision ->
        val state by ws.state.collectAsStateWithLifecycle()
        Column(Modifier.fillMaxSize().navigationBarsPadding().verticalScroll(rememberScrollState())) {
            GlassTopBar("Needs you", back, subtitle = ws.saved.shown)
            val active by panels.collectAsStateWithLifecycle()
            val panel = active?.takeIf { it.scope == ws.saved.place.id && it.calendar }
            if (panel != null && CALENDAR in session.offered) {
                val now = System.currentTimeMillis()
                val upcoming = panel.view?.rows(Panel.ROUTINES).orEmpty().filter { it.time >= now }.take(10)
                for ((title, rows) in listOf("Coming up" to upcoming, "Recent routine runs" to panel.recentRuns)) {
                    if (rows.isNotEmpty()) SectionLabel(title)
                    for (row in rows) {
                        val bot = state.bots.find { it.threadId == row.thread }
                        val room = state.rooms.find { it.threadId == row.thread }
                        val owner = bot?.name ?: room?.name ?: continue
                        val time = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT,
                            java.text.DateFormat.SHORT).format(Date(row.time))
                        SettingRow(row.name, "$time · Open $owner", Icons.Rounded.Schedule,
                            onClick = { open(bot?.id, room?.id, row.thread) })
                    }
                }
            }
            if ("attention-queue-v1" !in session.offered) {
                Empty("Attention queue unavailable", "This server does not offer an attention queue. Review requests in chat.")
                return@Column
            }
            AccountRows("Requests and replies", revision, {
                session.call(Route("POST", "/v1/attention-queue/list"), emptyBody).obj().rows("items").map {
                    Triple(segment(it.string("agentId")), it.string("title"), it.string("summary"))
                }
            }) { items ->
                if (items.isEmpty()) SettingRow("Nothing needs your attention")
                items.forEach { (id, title, detail) ->
                    val known = state.bots.any { it.id == id }
                    SettingRow(title, detail, onClick = if (known) ({ open(id, null, "AGENT:$id") }) else null)
                }
            }
        }
    }
}

@Composable
internal fun OpenBotVault(ws: Workspace, back: () -> Unit) {
    IntegrationPage(ws, "Vault", back) { session, revision ->
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            GlassTopBar("Vault", back, subtitle = ws.saved.shown)
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                AccountRows("Saved item counts", revision, { session.summary(AdminPage.Vault) }) { rows ->
                    if (rows.isEmpty()) SettingRow("No saved items", "Use a form below to add your first item.", Icons.Rounded.Lock)
                    rows.forEach { SettingRow(it.title, it.detail, Icons.Rounded.Lock) }
                }
                SectionLabel("Add to the server vault")
                key(ws, session) {
                    for (form in listOf(VaultForm.LOGIN, VaultForm.CARD)) key(form) { PrivateForm(ws, form) }
                }
                SettingRow("Existing items", "View or edit individual credentials on the host.", Icons.Rounded.Info)
            }
        }
    }
}

@Composable
internal fun ServerCapabilities(ws: Workspace) {
    val peer by ws.integrations.collectAsStateWithLifecycle()
    val session = peer
    if (session == null) {
        SettingRow("Server capabilities", "Offline · Connect to check", Icons.Rounded.Info)
        return
    }
    val admin by session.adminChecked.collectAsStateWithLifecycle()
    val push by bot.openbot.nativeapp.platform.DevicePush.status.collectAsStateWithLifecycle()
    val registered = push[ws.saved.place.id]?.startsWith("Registered")
    val summary = remember(session, admin, registered) {
        session.diagnostics(admin, bot.openbot.nativeapp.platform.DevicePush.configured, registered)
    }
    var visible by remember(session) { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    SettingRow("Server capabilities", summary.lineSequence().first(), Icons.Rounded.Info, onClick = { visible = true })
    if (visible) GlassDialog("Server capabilities", { visible = false },
        DialogAction("Copy summary") {
            context.getSystemService(android.content.ClipboardManager::class.java)
                .setPrimaryClip(android.content.ClipData.newPlainText("Server capabilities", summary))
            visible = false
        }, DialogAction("Close") { visible = false }, scrollBody = true) {
        Text(summary, style = MaterialTheme.typography.bodyMedium)
    }
}
