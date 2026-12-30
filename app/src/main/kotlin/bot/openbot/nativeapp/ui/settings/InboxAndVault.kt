package bot.openbot.nativeapp.ui.settings

import androidx.lifecycle.compose.LifecycleResumeEffect
import bot.openbot.nativeapp.data.Push
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Feedback
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.BuildConfig
import bot.openbot.nativeapp.OpenBotApp
import bot.openbot.nativeapp.data.Phase3Prefs
import bot.openbot.nativeapp.protocol.ChangelogEntry
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.NotificationInbox
import bot.openbot.nativeapp.protocol.NotificationLogItem
import bot.openbot.nativeapp.protocol.SavedLoginItem
import bot.openbot.nativeapp.protocol.SavedSecretItem
import bot.openbot.nativeapp.protocol.UpdateCheckResult
import bot.openbot.nativeapp.protocol.deleteSavedLogin
import bot.openbot.nativeapp.protocol.deleteSavedSecret
import bot.openbot.nativeapp.protocol.markAllNotificationsRead
import bot.openbot.nativeapp.protocol.markNotificationRead
import bot.openbot.nativeapp.protocol.notifications
import bot.openbot.nativeapp.protocol.savedLogins
import bot.openbot.nativeapp.protocol.savedSecrets
import bot.openbot.nativeapp.protocol.sendFeedback
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.updateChangelog
import bot.openbot.nativeapp.protocol.updateCheck
import bot.openbot.nativeapp.protocol.SyncedVoiceInput
import bot.openbot.nativeapp.protocol.putVoiceInput
import bot.openbot.nativeapp.protocol.voiceInput
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.common.whenText
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private fun p3Err(e: Exception, what: String): String = when (e) {
    is HttpError -> (e.answer as? JsonObject)?.str("error") ?: "Workspace answered ${e.status}"
    else -> e.message ?: "Couldn't load $what"
}

@Composable
fun NotificationsInboxScreen(
    model: AppModel,
    onBack: () -> Unit,
    openTarget: (botId: String?, roomId: String?, threadId: String?) -> Unit,
) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) return OpenBotInbox(ws, onBack, openTarget)
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()

    var reload by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var items by remember { mutableStateOf<List<NotificationLogItem>>(emptyList()) }

    LaunchedEffect(reload, ws.client) {
        val client = ws.client
        if (client == null) {
            error = "${ws.saved.shown} isn't connected"
            loading = false
            return@LaunchedEffect
        }
        loading = true; error = null
        try {
            items = client.notifications()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = p3Err(e, "notifications")
        } finally {
            loading = false
        }
    }

    val grouped = remember(items) { NotificationInbox.groupByDay(items) }
    val hasUnread = remember(items) { items.any { !it.read } }

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("inbox")) {
        GlassTopBar("Notifications", onBack, subtitle = ws.saved.shown) {
            if (hasUnread) {
                IconButton(onClick = {
                    scope.launch {
                        try {
                            checkNotNull(ws.client).markAllNotificationsRead()
                            items = items.map { it.copy(read = true) }
                            snackbar.showSnackbar("All notifications marked read")
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { snackbar.showSnackbar(p3Err(e, "notifications")) }
                    }
                }, Modifier.testTag("inbox.readAll")) {
                    Icon(Icons.Rounded.DoneAll, "Mark all read")
                }
            }
            IconButton(onClick = { reload++ }) { Icon(Icons.Rounded.Refresh, "Refresh") }
        }
        when {
            loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            error != null -> Empty("Notifications unavailable", error!!, Modifier.fillMaxWidth()) {
                TextButton(onClick = { reload++ }) { Text("Try again") }
            }
            items.isEmpty() -> Empty("All caught up", "Notifications from your bots and routines appear here.", Modifier.fillMaxWidth())
            else -> LazyColumn(Modifier.weight(1f).testTag("inbox.list")) {
                grouped.forEach { (day, dayItems) ->
                    item(key = "day.$day") { SectionLabel(day) }
                    items(dayItems, key = { it.id }) { n ->
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                if (!n.read) {
                                    items = items.map { if (it.id == n.id) it.copy(read = true) else it }
                                    scope.launch { runCatching { ws.client?.markNotificationRead(n.id) } }
                                }
                                openTarget(n.botId, n.groupId, n.threadId)
                            }.padding(horizontal = 20.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            Box(
                                Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape)
                                    .background(if (!n.read) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant),
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Row {
                                    Text(n.title, style = MaterialTheme.typography.titleSmall, fontWeight = if (!n.read) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    if (n.createdAt > 0L) Text(whenText(n.createdAt), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (n.body.isNotBlank()) Text(n.body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}

@Composable
fun VaultScreen(model: AppModel, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    if (ws.isOpenBot) return bot.openbot.nativeapp.ui.editors.EditorScreen(ws, "vault", ws.saved.place.id, "", onBack) {}
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()

    var tab by remember { mutableIntStateOf(0) } // 0=Logins, 1=Secrets
    var reload by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var logins by remember { mutableStateOf<List<SavedLoginItem>>(emptyList()) }
    var secrets by remember { mutableStateOf<List<SavedSecretItem>>(emptyList()) }
    var deletingLogin by remember { mutableStateOf<SavedLoginItem?>(null) }
    var deletingSecret by remember { mutableStateOf<SavedSecretItem?>(null) }

    LaunchedEffect(reload, ws.client) {
        val client = ws.client
        if (client == null) {
            error = "${ws.saved.shown} isn't connected"; loading = false; return@LaunchedEffect
        }
        loading = true; error = null
        try {
            logins = client.savedLogins()
            secrets = client.savedSecrets()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            error = p3Err(e, "vault")
        } finally {
            loading = false
        }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("vault")) {
        GlassTopBar("Vault", onBack, subtitle = "Values stay encrypted on ${ws.saved.shown}") {
            IconButton(onClick = { reload++ }) { Icon(Icons.Rounded.Refresh, "Refresh") }
        }
        WorkspaceBanner(ws)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
            (if (loading || error != null) listOf("Saved logins", "Saved secrets") else listOf("Saved logins (${logins.size})", "Saved secrets (${secrets.size})")).forEachIndexed { i, label ->
                SegmentedButton(selected = tab == i, onClick = { tab = i }, shape = SegmentedButtonDefaults.itemShape(i, 2)) {
                    Text(label, maxLines = 1)
                }
            }
        }
        when {
            loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            error != null -> Empty("Vault unavailable", error!!, Modifier.fillMaxWidth()) { TextButton(onClick = { reload++ }) { Text("Try again") } }
            tab == 0 -> if (logins.isEmpty()) Empty("No saved logins", "Site logins saved for your bots appear here.", Modifier.fillMaxWidth())
            else LazyColumn(Modifier.weight(1f)) {
                items(logins, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Lock, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.site, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(item.username.takeIf { it.isNotBlank() }, if (item.hasTotp) "2FA" else null, if (item.readOnly) "1Password" else null).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!item.readOnly) {
                            IconButton(onClick = { deletingLogin = item }) { Icon(Icons.Rounded.Delete, "Delete ${item.site}") }
                        }
                    }
                }
            }
            else -> if (secrets.isEmpty()) Empty("No saved secrets", "API keys and secrets saved through chat cards appear here.", Modifier.fillMaxWidth())
            else LazyColumn(Modifier.weight(1f)) {
                items(secrets, key = { it.id }) { item ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Rounded.Key, null, tint = MaterialTheme.colorScheme.tertiary)
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.label, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(
                                listOfNotNull(item.site, "${item.botIds.size} bot${if (item.botIds.size == 1) "" else "s"}").joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { deletingSecret = item }) { Icon(Icons.Rounded.Delete, "Delete ${item.label}") }
                    }
                }
            }
        }
    }

    deletingLogin?.let { login ->
        GlassDialog(
            "Delete login for ${login.site}?",
            "Bots will no longer be able to sign in with this saved credential.",
            onDismiss = { deletingLogin = null },
            confirm = DialogAction("Delete", "vault.login.delete", destructive = true) {
                deletingLogin = null
                scope.launch {
                    try { checkNotNull(ws.client).deleteSavedLogin(login.id); logins = logins.filterNot { it.id == login.id }; snackbar.showSnackbar("Deleted login") }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { snackbar.showSnackbar(p3Err(e, "login")) }
                }
            },
            dismiss = DialogAction("Cancel") { deletingLogin = null },
        )
    }

    deletingSecret?.let { secret ->
        GlassDialog(
            "Delete secret ${secret.label}?",
            "This removes the stored secret from the workspace vault.",
            onDismiss = { deletingSecret = null },
            confirm = DialogAction("Delete", "vault.secret.delete", destructive = true) {
                deletingSecret = null
                scope.launch {
                    try { checkNotNull(ws.client).deleteSavedSecret(secret.id); secrets = secrets.filterNot { it.id == secret.id }; snackbar.showSnackbar("Deleted secret") }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { snackbar.showSnackbar(p3Err(e, "secret")) }
                }
            },
            dismiss = DialogAction("Cancel") { deletingSecret = null },
        )
    }
}

@Composable
fun AdvancedSettingsScreen(model: AppModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by model.settings.phase3.collectAsStateWithLifecycle(Phase3Prefs())
    val pushStatus by model.pushStatus.collectAsStateWithLifecycle()
    val workspace by model.workspace.collectAsStateWithLifecycle()
    LaunchedEffect(workspace?.client) {
        val client = workspace?.client ?: return@LaunchedEffect
        runCatching { client.voiceInput() }.getOrNull()?.let { remote ->
            val local = model.settings.voiceInputSynced()
            if (local == null || remote.at >= local.at) model.settings.applySyncedVoiceInput(remote)
        }
    }
    fun syncVoice(change: (SyncedVoiceInput) -> SyncedVoiceInput) {
        scope.launch {
            val base = model.settings.voiceInputSynced() ?: SyncedVoiceInput(
                language = prefs.voiceLanguage, cleanupOn = prefs.voiceCleanup,
                engine = if (prefs.voiceInlineDictation) "system" else "provider",
            )
            val next = change(base).copy(at = System.currentTimeMillis())
            model.settings.applySyncedVoiceInput(next)
            runCatching { workspace?.client?.putVoiceInput(next) }
        }
    }
    var granted by remember { mutableStateOf(false) }
    var importance by remember { mutableIntStateOf(-1) }
    LifecycleResumeEffect(context) {
        granted = androidx.core.app.NotificationManagerCompat.from(context).areNotificationsEnabled()
        importance = context.getSystemService(NotificationManager::class.java)?.getNotificationChannel(OpenBotApp.CHANNEL_MESSAGES)?.importance ?: -1
        onPauseOrDispose {}
    }

    fun openUrl(url: String) = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("settings.advanced")) {
        GlassTopBar("Advanced", onBack)
        SectionLabel("Voice & dictation")
        SettingRow(
            "Inline streaming dictation",
            "Show speech as you dictate with Android speech recognition",
            trailing = { Switch(prefs.voiceInlineDictation, { on -> syncVoice { it.copy(engine = if (on) "system" else "provider") } }) },
        )
        SettingRow(
            "Clean up dictated text",
            "Send dictated text to your workspace AI for punctuation and cleanup",
            trailing = { Switch(prefs.voiceCleanup, { on -> syncVoice { it.copy(cleanupOn = on) } }) },
        )
        SettingRow(
            "Auto-read bot replies",
            "Read new replies with Android speech while the chat is open",
            trailing = { Switch(prefs.voiceAutoRead, { scope.launch { model.settings.setVoiceAutoRead(it) } }) },
        )

        SectionLabel("Chat & navigation")
        SettingRow(
            "Restore last-opened chat",
            "Remember the last conversation opened in each workspace",
            trailing = { Switch(prefs.restoreLastChat, { scope.launch { model.settings.setRestoreLastChat(it) } }) },
        )
        SettingRow(
            "Drag-to-reveal timestamps",
            "Drag a message left to see its send time",
            trailing = { Switch(prefs.dragTimestamps, { scope.launch { model.settings.setDragTimestamps(it) } }) },
        )

        SectionLabel("Push diagnostics")
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
                .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(if (granted) "Notifications allowed by Android" else "Android notifications are off")
            Text(when (importance) {
                -1 -> "Messages channel unavailable"
                0 -> "Messages channel blocked"
                else -> "Messages channel importance $importance"
            }, style = MaterialTheme.typography.bodySmall)
            Text(when {
                !Push.configured -> "Firebase push is not configured for this build."
                else -> pushStatus
            }, style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("settings.pushStatus"))
        }

        bot.openbot.nativeapp.LocalPrivacy.current?.Controls()

        SectionLabel("Legal & support")
        SettingRow("Project & source", "github.com/Ichiro786/openbot-native", Icons.AutoMirrored.Rounded.OpenInNew, onClick = { openUrl("https://openbot.run/m/open?bot=b1") })
        SettingRow("Report an issue", "github.com/Ichiro786/openbot-native/issues", Icons.AutoMirrored.Rounded.OpenInNew, onClick = { openUrl("https://github.com/Ichiro786/openbot-native/issues") })
        SettingRow("Support & docs", "github.com/Ichiro786/openbot-native", Icons.AutoMirrored.Rounded.OpenInNew, onClick = { openUrl("https://openbot.run/m/open?bot=b1") })
        Spacer(Modifier.height(28.dp))
    }
}

@Composable
fun FeedbackScreen(model: AppModel, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val account by model.account.collectAsStateWithLifecycle()
    val prefs by model.settings.phase3.collectAsStateWithLifecycle(Phase3Prefs())
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()

    var text by remember { mutableStateOf("") }
    var sending by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("feedback")) {
        GlassTopBar("Send feedback", onBack)
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Tell the OpenBot team what happened or what could work better.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it.take(5_000) },
                modifier = Modifier.fillMaxWidth().testTag("feedback.input"),
                label = { Text("Your feedback") },
                minLines = 5,
                shape = RoundedCornerShape(18.dp),
            )
            Button(
                enabled = text.isNotBlank() && !sending && workspace?.client != null,
                onClick = {
                    sending = true
                    scope.launch {
                        try {
                            val id = checkNotNull(workspace?.client).sendFeedback(text, account.profile?.email)
                            model.settings.recordFeedback("${id ?: "sent"} · ${text.trim().take(120)}")
                            text = ""
                            snackbar.showSnackbar("Feedback sent${id?.let { " (#$it)" }.orEmpty()}")
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { snackbar.showSnackbar(p3Err(e, "feedback")) }
                        finally { sending = false }
                    }
                },
                modifier = Modifier.fillMaxWidth().testTag("feedback.send"),
            ) { Text(if (sending) "Sending…" else "Send feedback") }
        }
        if (prefs.sentFeedback.isNotEmpty()) {
            SectionLabel("Sent feedback")
            prefs.sentFeedback.forEach { entry ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Feedback, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(12.dp))
                    Text(entry, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
fun UpdatesScreen(model: AppModel, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return MissingWorkspace(onBack)
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    var check by remember { mutableStateOf<UpdateCheckResult?>(null) }
    var changelog by remember { mutableStateOf<List<ChangelogEntry>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }

    LaunchedEffect(reload, ws.client) {
        val client = ws.client
        if (client == null) { error = "${ws.saved.shown} isn't connected"; loading = false; return@LaunchedEffect }
        loading = true; error = null
        try {
            check = client.updateCheck()
            changelog = client.updateChangelog()
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = p3Err(e, "updates") }
        finally { loading = false }
    }

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("updates")) {
        GlassTopBar("Updates & what's new", onBack) {
            IconButton(onClick = { reload++ }) { Icon(Icons.Rounded.Refresh, "Check again") }
        }
        WorkspaceBanner(ws)
        when {
            loading -> Loading(Modifier.fillMaxWidth().padding(32.dp))
            error != null -> Empty("Updates unavailable", error!!, Modifier.fillMaxWidth()) { TextButton(onClick = { reload++ }) { Text("Try again") } }
            else -> LazyColumn(Modifier.weight(1f)) {
                item(key = "status") {
                    Column(
                        Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)
                            .clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.SystemUpdate, null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.width(10.dp))
                            Text(
                                when {
                                    check?.available == true -> "Update available" + check?.latest?.let { " · $it" }.orEmpty()
                                    check?.latest == null -> "No newer version reported"
                                    else -> "Workspace up to date"
                                },
                                style = MaterialTheme.typography.titleMedium,
                            )
                        }
                        Text("Android app: ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        check?.current?.let { Text("Workspace server: $it", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    }
                }
                if (changelog.isNotEmpty()) {
                    item(key = "hdr") { SectionLabel("What's new") }
                    items(changelog, key = { it.version }) { rel ->
                        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(listOfNotNull(rel.version, rel.date).joinToString(" · "), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            rel.notes.forEach { note ->
                                Text("• $note", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(24.dp)) }
            }
        }
    }
}
