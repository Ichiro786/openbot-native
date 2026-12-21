package bot.openbot.nativeapp.ui.settings

import bot.openbot.nativeapp.ui.common.SecretField
import bot.openbot.nativeapp.data.emailError
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.autofill.ContentType
import androidx.compose.ui.semantics.contentType
import androidx.compose.ui.semantics.semantics
import android.Manifest
import android.content.Intent
import androidx.core.net.toUri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Contacts
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.LocationOn
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.PhoneRefusal
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.MessengerPerson
import bot.openbot.nativeapp.protocol.MessengerStatus
import bot.openbot.nativeapp.protocol.allowMessenger
import bot.openbot.nativeapp.protocol.connectMessenger
import bot.openbot.nativeapp.protocol.disallowMessenger
import bot.openbot.nativeapp.protocol.disconnectMessenger
import bot.openbot.nativeapp.protocol.messengers
import bot.openbot.nativeapp.protocol.str
import kotlinx.serialization.json.put
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.protocol.Messengers
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.theme.glass
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** One place for everything a bot can reach beyond the workspace: this phone's apps, each bot's chat apps, connected apps. */
@Composable
fun ConnectorsScreen(model: AppModel, onBack: () -> Unit, openPhoneApps: () -> Unit, openChatApps: (String) -> Unit, openPlugins: () -> Unit, openPhones: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace
    if (ws?.isOpenBot == true) return OpenBotAppPage(ws, "Connectors", onBack) {
        OpenBotConnectors(it, openPhoneApps, openChatApps, openPlugins)
    }
    val phone by model.phone.state.collectAsStateWithLifecycle()
    val state = ws?.state?.collectAsStateWithLifecycle()
    val bots = state?.value?.bots.orEmpty()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("connectors")) {
        GlassTopBar("Connectors", onBack, subtitle = ws?.saved?.shown)
        ws?.let { WorkspaceBanner(it) }
        SectionLabel("On this phone")
        SettingRow(
            "Phone apps",
            when {
                !phone.enabled -> "Off · let bots use this phone's calendar, contacts, location and messages"
                phone.registered == null -> phone.error ?: "Connecting…"
                else -> listOf("Offered to ${ws?.saved?.shown ?: "the workspace"}", phone.registered?.capabilities?.keys?.joinToString(", ")?.ifBlank { "no apps yet" }).joinToString(" · ")
            },
            Icons.Rounded.PhoneAndroid, onClick = openPhoneApps, modifier = Modifier.testTag("connectors.phoneApps"),
        )
        if (ws != null) {
            SectionLabel("Chat apps")
            if (bots.isEmpty() && state?.value?.loaded == true) Empty("No bots yet", "Create a bot on Home to connect a chat app.", Modifier.fillMaxWidth())
            bots.forEach { bot ->
                SettingRow(bot.name, "Telegram, Discord, SMS and Email accounts it answers on", Icons.Rounded.SmartToy, onClick = { openChatApps(bot.id) }, modifier = Modifier.testTag("connectors.chat.${bot.id}"))
            }
            SectionLabel("Workspace")
            SettingRow("Apps & plugins", "Connected apps, marketplace, and custom MCP servers", Icons.Rounded.Extension, onClick = openPlugins)
            SettingRow("Paired phones", "Phones that can reach ${ws.saved.shown}", Icons.Rounded.PhoneAndroid, onClick = openPhones)
        }
    }
}

private data class PhoneApp(val key: String, val title: String, val body: String, val icon: androidx.compose.ui.graphics.vector.ImageVector, val permissions: Array<String>)

private val PHONE_APPS = listOf(
    PhoneApp("calendar", "Calendar", "Read events, find free time, add and change events", Icons.Rounded.CalendarMonth, arrayOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)),
    PhoneApp("contacts", "Contacts", "Search, read, add and update contacts", Icons.Rounded.Contacts, arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.WRITE_CONTACTS)),
    PhoneApp("location", "Location", "Where this phone is, while dusk bot is open", Icons.Rounded.LocationOn, arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)),
    PhoneApp("messages", "Messages & WhatsApp", "Prepare a text; you approve it, then tap Send yourself", Icons.Rounded.Sms, emptyArray()),
)

/** Phone apps: what this phone offers the workspace's bots, with the OS permission each needs, a test, and disconnect. */
@Composable
fun PhoneAppsScreen(model: AppModel, onBack: () -> Unit) {
    val bridge = model.phone
    val state by bridge.state.collectAsStateWithLifecycle()
    val workspace by model.workspace.collectAsStateWithLifecycle()
    workspace?.takeIf { it.isOpenBot }?.let {
        return OpenBotAppPage(it, "Phone apps", onBack) {
            Empty("Phone apps unavailable", "OpenBot does not offer this phone’s calendar, contacts, location or messaging apps to bots. Manage messaging accounts in Connectors.")
        }
    }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var pending by remember { mutableStateOf<String?>(null) }
    var tick by remember { mutableIntStateOf(0) }
    val tests = remember { mutableStateMapOf<String, String>() }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        pending?.let { key -> bridge.setOffered(key, results.values.any { it }) }
        pending = null
        tick++
    }
    val ws = workspace
    val bots = ws?.state?.collectAsStateWithLifecycle()?.value?.bots.orEmpty()
    var editing by remember(ws, state.enabled) { mutableStateOf<String?>(null) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    @Suppress("UNUSED_EXPRESSION") tick
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("phoneApps")) {
        GlassTopBar("Phone apps", onBack, subtitle = workspace?.saved?.shown)
        SettingRow(
            "Offer this phone's apps",
            "Bots on ${workspace?.saved?.shown ?: "the workspace"} can use the apps below while dusk bot is open. Choose which bots may use them below.",
            Icons.Rounded.PhoneAndroid,
            trailing = { Switch(state.enabled, { bridge.setEnabled(it) }, Modifier.testTag("phoneApps.enabled")) },
        )
        if (state.enabled) {
            Text(
                when {
                    state.error != null -> state.error!!
                    state.registered == null -> "Connecting to ${workspace?.saved?.shown ?: "the workspace"}…"
                    state.listening -> "Ready" + (state.lastJob?.let { " · last used: $it" } ?: "")
                    else -> "Registered · waits while dusk bot is in the background"
                },
                Modifier.padding(horizontal = 24.dp, vertical = 4.dp).testTag("phoneApps.status"),
                style = MaterialTheme.typography.bodyMedium,
                color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SectionLabel("Apps")
            PHONE_APPS.forEach { app ->
                val granted = app.permissions.isEmpty() || app.permissions.any { bridge.tools.granted(it) }
                val on = app.key in state.offered && granted
                Column(Modifier.animateContentSize()) {
                    SettingRow(
                        app.title,
                        if (app.key in state.offered && !granted) "Needs permission · tap the switch" else app.body,
                        app.icon,
                        trailing = {
                            Switch(on, { want ->
                                if (want && !granted) { pending = app.key; ask.launch(app.permissions) } else bridge.setOffered(app.key, want)
                            }, Modifier.testTag("phoneApps.${app.key}"))
                        },
                    )
                    if (on) Row(Modifier.padding(start = 72.dp, end = 24.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            tests[app.key] = "Checking…"
                            scope.launch {
                                tests[app.key] = try { bridge.tools.check(app.key) } catch (e: PhoneRefusal) { e.message ?: "Refused" } catch (e: Exception) { e.message ?: "Didn't work" }
                            }
                        }, modifier = Modifier.testTag("phoneApps.${app.key}.test")) { Text("Test") }
                        tests[app.key]?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
            }
            BotPhoneAccess(bots) { editing = it }
            Text(
                "Reminders and Home aren't offered: Android has no system app for them. Messages never send by themselves.",
                Modifier.padding(horizontal = 24.dp, vertical = 12.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { confirmDisconnect = true }, Modifier.padding(horizontal = 24.dp).testTag("phoneApps.disconnect")) { Text("Disconnect this phone") }
            Spacer(Modifier.padding(12.dp))
        }
    }
    if (ws != null) bots.firstOrNull { it.id == editing }?.let { bot ->
        BotPhoneAccessSheet(ws, bot) { editing = null }
    }
    if (confirmDisconnect) GlassDialog(
        "Disconnect this phone?",
        "Bots can no longer reach its apps. Turn Phone apps on again to offer them.",
        onDismiss = { confirmDisconnect = false },
        confirm = DialogAction("Disconnect", "phoneApps.disconnect.confirm", destructive = true) { confirmDisconnect = false; bridge.setEnabled(false) },
        dismiss = DialogAction("Cancel") { confirmDisconnect = false },
    )
    LaunchedEffect(context) { bridge.refresh() }
}

private val GRANT_LABELS = listOf("off" to "Off", "read" to "Read", "write" to "Read & change")

/** Each bot's own access to this phone's apps (PATCH /api/bots/:id phoneApps). The workspace's default is every app. */
@Composable
private fun BotPhoneAccess(bots: List<Bot>, edit: (String) -> Unit) {
    if (bots.isEmpty()) return
    SectionLabel("Which bots can use them")
    bots.forEach { bot ->
        val apps = bot.phoneApps
        SettingRow(
            bot.name,
            when {
                apps == null -> "Every app this phone offers"
                apps.isEmpty() -> "None"
                else -> apps.entries.joinToString(", ") { (k, v) -> PHONE_APPS.firstOrNull { it.key == k }?.title.orEmpty().ifEmpty { k } + if (v == "read") " (read)" else "" }
            },
            Icons.Rounded.SmartToy, onClick = { edit(bot.id) }, modifier = Modifier.testTag("phoneApps.bot.${bot.id}"),
        )
    }
}

@Composable
private fun BotPhoneAccessSheet(ws: Workspace, bot: Bot, onDismiss: () -> Unit) {
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val draft = remember(bot.id) { mutableStateMapOf<String, String>().apply { PHONE_APPS.forEach { put(it.key, bot.phoneApps?.get(it.key) ?: if (bot.phoneApps == null) "write" else "off") } } }
    var saving by remember(bot.id) { mutableStateOf(false) }
    GlassSheet(onDismiss, tag = "phoneApps.botSheet") { sheet ->
        Text("${bot.name} on this phone", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 24.dp))
        PHONE_APPS.forEach { app ->
            Text(app.title, Modifier.padding(start = 24.dp, top = 12.dp), style = MaterialTheme.typography.labelLarge)
            FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                GRANT_LABELS.forEach { (grant, label) ->
                    androidx.compose.material3.FilterChip(
                        selected = draft[app.key] == grant, onClick = { draft[app.key] = grant }, label = { Text(label) },
                        modifier = Modifier.testTag("phoneApps.grant.${app.key}.$grant"),
                    )
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.End) {
            Button(enabled = !saving, onClick = {
                val client = ws.client ?: return@Button
                saving = true
                val grants = kotlinx.serialization.json.JsonObject(draft.filterValues { it != "off" }.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) })
                scope.launch {
                    try {
                        client.patchBot(bot.id, kotlinx.serialization.json.buildJsonObject { put("phoneApps", grants) })
                        ws.refresh()
                        sheet.close {}
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                        saving = false; snackbar.showSnackbar(chatReason(e))
                    }
                }
            }, modifier = Modifier.testTag("phoneApps.grant.save")) { Text("Save") }
        }
    }
}

/** Shown over any screen when a bot prepared a message: nothing is opened unless the person says so. */
@Composable
fun PreparedMessagePrompt(model: AppModel) {
    val message by model.phone.prepared.collectAsStateWithLifecycle()
    val m = message ?: return
    val app = if (m.app == "whatsapp") "WhatsApp" else "Messages"
    GlassDialog(
        "Open a message to ${m.to}?",
        onDismiss = { model.phone.answer(m, false) },
        confirm = DialogAction("Open in $app", "phone.prepared.open") { model.phone.answer(m, true) },
        dismiss = DialogAction("Don't send", "phone.prepared.cancel") { model.phone.answer(m, false) },
        tag = "phone.prepared",
        dismissible = false,
    ) {
        m.number?.takeIf { it != m.to }?.let { Text(it, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Text(m.text, Modifier.glass(RoundedCornerShape(16.dp)).padding(14.dp).fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
        Text("A bot wrote this. $app opens with it filled in; it goes only when you tap Send there.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A bot's chat-app accounts: connect with a token, pair, let people in, test, disconnect. */
@Composable
fun ChatAppsScreen(model: AppModel, botId: String, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) return OpenBotAppPage(ws, "Connect accounts", onBack) {
        OpenBotChatApps(it, botId)
    }
    val state by ws.state.collectAsStateWithLifecycle()
    val bot = state.bots.firstOrNull { it.id == botId }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var reload by remember { mutableIntStateOf(0) }
    var statuses by remember { mutableStateOf<List<MessengerStatus>?>(null) }
    var failure by remember { mutableStateOf<String?>(null) }
    var connecting by remember { mutableStateOf<String?>(null) }
    var removing by remember { mutableStateOf<MessengerStatus?>(null) }
    LaunchedEffect(reload, ws.client) {
        try {
            statuses = (ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")).messengers(botId); failure = null
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failure = chatReason(e) }
    }
    fun act(label: String, block: suspend (WorkspaceClient) -> Unit) {
        val client = ws.client ?: return
        scope.launch {
            try { block(client); reload++ } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar("$label: ${chatReason(e)}") }
        }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("chatApps")) {
        GlassTopBar("Chat apps", onBack, subtitle = bot?.name)
        WorkspaceBanner(ws)
        val list = statuses
        when {
            failure != null -> Empty("Chat apps unavailable", failure!!, Modifier.fillMaxWidth()) { TextButton(onClick = { reload++ }) { Text("Try again") } }
            list == null -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            list.isEmpty() -> Empty("No chat apps", "This workspace offers no chat apps for this bot.", Modifier.fillMaxWidth())
            else -> LazyColumn {
                items(list, key = { it.platform }) { s ->
                    Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().glass(RoundedCornerShape(24.dp)).padding(16.dp).animateContentSize().testTag("chatApps.${s.platform}")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(if (s.platform == "sms") Icons.Rounded.Sms else Icons.AutoMirrored.Rounded.Chat, null)
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text(s.label, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    when (s.state) {
                                        "online" -> "Online" + (s.handle?.let { " · $it" } ?: "")
                                        "connecting" -> "Connecting…"
                                        "error" -> s.error ?: "Not working"
                                        else -> "Not connected"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = if (s.state == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.testTag("chatApps.${s.platform}.state"),
                                )
                            }
                            if (!s.connected) Button(onClick = { connecting = s.platform }, Modifier.testTag("chatApps.${s.platform}.connect")) { Text("Connect") }
                        }
                        if (s.connected) {
                            s.pairCode?.let { Text("Pair: send $it to the bot from your own ${if (s.platform == "email") "address" else "account"}.", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium) }
                            s.owner?.let { Text("Owner: ${it.shown}", Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyMedium) }
                            if (s.allowed.isNotEmpty()) {
                                Text("Let in", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
                                s.allowed.forEach { p ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(p.shown + if (p.kind == "chat") " (group)" else "", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                        TextButton(onClick = { act("Remove") { it.disallowMessenger(botId, s.platform, p.id) } }) { Text("Remove") }
                                    }
                                }
                            }
                            if (s.knocked.isNotEmpty()) {
                                Text("Turned away recently", Modifier.padding(top = 8.dp), style = MaterialTheme.typography.labelLarge)
                                s.knocked.forEach { p ->
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(p.shown, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                                        TextButton(onClick = { act("Let in") { it.allowMessenger(botId, s.platform, MessengerPerson(p.id, p.kind, p.name)) } }, Modifier.testTag("chatApps.letIn.${p.id}")) { Text("Let in") }
                                    }
                                }
                            }
                            FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                (s.pairUrl ?: s.openUrl)?.let { url ->
                                    OutlinedButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri())) } }) { Text(if (s.pairUrl != null) "Pair in ${s.label}" else "Open in ${s.label}") }
                                }
                                TextButton(onClick = { reload++ }, Modifier.testTag("chatApps.${s.platform}.test")) { Text("Check status") }
                                TextButton(onClick = { removing = s }, Modifier.testTag("chatApps.${s.platform}.disconnect")) { Text("Disconnect", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
            }
        }
    }
    connecting?.let { platform ->
        ConnectChatSheet(platform, onDismiss = { connecting = null }) { fields, done ->
            val client = ws.client ?: return@ConnectChatSheet done("${ws.saved.shown} isn't connected")
            scope.launch {
                try { client.connectMessenger(botId, platform, fields); reload++; done(null) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { done(chatReason(e)) }
            }
        }
    }
    removing?.let { s ->
        GlassDialog(
            "Disconnect ${s.label}?",
            "${bot?.name ?: "The bot"} stops answering there, and the token is forgotten.",
            onDismiss = { removing = null },
            confirm = DialogAction("Disconnect", "chatApps.disconnect.confirm", destructive = true) { removing = null; act("Disconnect") { it.disconnectMessenger(botId, s.platform) } },
            dismiss = DialogAction("Cancel") { removing = null },
        )
    }
}

@Composable
private fun ConnectChatSheet(platform: String, onDismiss: () -> Unit, submit: (Map<String, String>, (String?) -> Unit) -> Unit) {
    val fields = when (platform) {
        "telegram" -> listOf("token" to "Bot token from @BotFather")
        "discord" -> listOf("token" to "Bot token from the Discord developer portal")
        "sms" -> listOf("accountSid" to "Twilio account SID", "authToken" to "Twilio auth token", "phoneNumber" to "Number (optional, +E.164)")
        else -> listOf("mailbox" to "Mailbox to reply from (optional)")
    }
    val values = remember { mutableStateMapOf<String, String>() }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val close = { values.clear(); onDismiss() }
    GlassDialog("Connect ${Messengers.label(platform)}", onDismiss = close, tag = "chatApps.connectSheet",
        dismissible = !busy, scrollBody = true, dismiss = DialogAction("Cancel", enabled = !busy, onClick = close),
        confirm = DialogAction(if (busy) "Working…" else "Connect", "chatApps.connect.submit", enabled = !busy) {
            val missing = fields.firstOrNull { !it.second.contains("optional") && values[it.first].isNullOrBlank() }
            val mailbox = values["mailbox"].orEmpty()
            error = when {
                missing != null -> "Enter ${missing.second}."
                mailbox.isNotEmpty() -> emailError(mailbox)
                else -> null
            }
            if (error == null) {
                busy = true
                submit(values.toMap()) { problem -> busy = false; if (problem == null) close() else error = problem }
            }
        },
    ) {
        Text(
            when (platform) {
                "telegram" -> "Create a bot with @BotFather, then paste its token. Open the pairing link after to become its owner."
                "discord" -> "Create an application and bot, paste its token, then add it to a server with the link shown."
                "sms" -> "Uses your Twilio account. The token goes to your workspace only."
                else -> "Uses the email account already connected in Apps & plugins."
            },
            Modifier.padding(horizontal = 24.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        fields.forEachIndexed { index, (key, label) ->
            val next = index < fields.lastIndex
            val modifier = Modifier.fillMaxWidth().testTag("chatApps.field.$key")
            val change: (String) -> Unit = { values[key] = it.trim(); error = null }
            if (key == "token" || key == "authToken") {
                SecretField(values[key].orEmpty(), change, label, modifier, enabled = !busy, next = next)
            } else OutlinedTextField(
                values[key].orEmpty(), change, singleLine = true, label = { Text(label) }, enabled = !busy,
                keyboardOptions = KeyboardOptions(keyboardType = when (key) {
                    "phoneNumber" -> KeyboardType.Phone
                    "mailbox" -> KeyboardType.Email
                    else -> KeyboardType.Text
                }, imeAction = if (next) ImeAction.Next else ImeAction.Done),
                shape = RoundedCornerShape(18.dp),
                modifier = modifier.semantics { if (key == "mailbox") contentType = ContentType.EmailAddress },
            )
        }
        error?.let { Text(it, Modifier.testTag("chatApps.connect.error"), color = MaterialTheme.colorScheme.error) }
    }
}

private fun chatReason(e: Exception) = when {
    e is HttpError -> (e.answer as? JsonObject)?.str("error") ?: "The workspace answered ${e.status}"
    else -> e.message ?: "Something went wrong"
}
