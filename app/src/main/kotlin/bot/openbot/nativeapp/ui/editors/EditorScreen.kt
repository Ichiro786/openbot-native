package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.settings.AccountPage
import bot.openbot.nativeapp.ui.settings.SkillManager
import bot.openbot.nativeapp.ui.settings.accountPages
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*

internal const val EDITOR_ROUTE = "workspace/{page}/{subject}/{child}"
internal fun editorRoute(page: String, id: String = "", child: String = "") =
    "workspace/$page/i${android.net.Uri.encode(id)}/i${android.net.Uri.encode(child)}"

private fun problem(e: Exception) = when {
    e is RpcFailure.Unsupported || e is RpcFailure.Http && e.status in listOf(401,403,404) ->
        "Unavailable for this account or host. Check administrator access and host support."
    e is RpcFailure.Http && e.status == 409 -> "Changed on the host. Reload before saving again."
    // The host says in words what is wrong with a request.
    e is RpcFailure.Http && e.status in 400..499 && e.detail != null -> e.detail
    e is IllegalArgumentException -> "Check the entered values and selection."
    else -> "Could not confirm the result. Check the host before retrying."
}

internal class Panel(val api: Editors, val form: AgentForm, val back: () -> Unit, val navigate: (String) -> Unit,
    val reload: () -> Unit, private val scope: CoroutineScope, private val haptic: (Int) -> Unit,
    /** Survives the reload after a save, for what the host shows only once. */
    val once: MutableState<WebhookSecret?>) {
    var updates by mutableLongStateOf(0L)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var confirm by mutableStateOf<Pair<String, () -> Unit>?>(null)

    fun open(page: String, id: String = "", child: String = "") {
        if (!busy) navigate(editorRoute(page,id,child))
    }

    fun change(warning: String? = null, close: Boolean = false, run: suspend Editors.() -> Unit) {
        if (busy || confirm != null) return
        val submit: () -> Unit = {
            if (!busy) {
                busy = true
                error = null
                scope.launch {
                    try {
                        api.run()
                        ensureActive()
                        haptic(Haptic.CONFIRM)
                        if (close) back() else reload()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        if (e is ColorSaveFailed) form.partial = e else error = problem(e)
                        haptic(Haptic.REJECT)
                    } finally {
                        busy = false
                    }
                }
            }
        }
        if (warning == null) submit() else confirm = warning to submit
    }

    @Composable
    fun action(label: String, enabled: Boolean = true, warning: String? = null, close: Boolean = false,
        run: suspend Editors.() -> Unit) {
        Button(onClick = { change(warning, close, run) }, enabled = enabled && !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(28.dp)) {
            Text(label)
        }
    }

    /** A button that only changes the page. */
    @Composable
    fun press(label: String, enabled: Boolean = true, run: () -> Unit) {
        FilledTonalButton(onClick = run, enabled = enabled && !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp), shape = RoundedCornerShape(28.dp)) { Text(label) }
    }

    @Composable
    fun <T : Any> load(read: suspend Editors.() -> T, show: @Composable (T) -> Unit) {
        var value by remember { mutableStateOf<T?>(null) }
        LaunchedEffect(updates) {
            try {
                value = api.read()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = problem(e)
            }
        }
        val ready = value
        if (ready != null) show(ready) else if (error == null) SettingsSkeleton(1)
    }
}

@Composable
internal fun EditorScreen(workspace: Workspace?, page: String, id: String, child: String,
    back: () -> Unit, navigate: (String) -> Unit) {
    val original = remember { workspace }
    val peer = workspace?.integrations?.collectAsStateWithLifecycle()?.value
    val updates = workspace?.integrationRevision?.collectAsStateWithLifecycle()?.value
    var revision by remember { mutableIntStateOf(0) }
    val once = remember(original, page, id) { mutableStateOf<WebhookSecret?>(null) }
    val form = remember(original, page, id, if (page == "new-agent") 0 else revision) { AgentForm() }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        val title = when (page) {
            "new-agent" -> "New bot"
            "agent" -> "Bot profile"
            "agent-voice" -> "Voice"
            "agent-memory" -> "Memory"
            "agent-skills" -> "Skills"
            "agent-advanced" -> "Advanced"
            "agent-folders" -> "Folders"
            "agent-files" -> "Files"
            "browser-profiles" -> "Browser profiles"
            "deleted-chats" -> "Deleted channels"
            "agent-permissions" -> "Tools & permissions"
            "instructions" -> "Instructions"
            "editors" -> "Editors"
            "notifications" -> "Notifications"
            "calendar" -> "Calendar"
            "library" -> "Library"
            "vault" -> "Vault"
            "server" -> "Server settings"
            "screen-control" -> "Screen control"
            "skill-defaults" -> "Skills"
            "provider-accounts" -> "Provider accounts"
            "member-roles" -> "Roles of this member"
            "openbot-mcp" -> "OpenBot for other apps"
            "google-apps" -> "Google apps"
            "github-repositories" -> "GitHub repositories"
            "transfer-server" -> "Copy or import"
            "import-hermes" -> "Import from Hermes"
            "workflow-edit" -> "Edit workflow"
            "workflow-step" -> "Step"
            "workflow-ask" -> "Change by asking"
            "workflow-queue" -> "Waiting starts"
            in memberPages -> if (page == "mail-thread") id.ifBlank { "No subject" } else memberPages.getValue(page)
            in accountPages -> accountPages.getValue(page)
            else -> page.replace('-', ' ').replaceFirstChar { it.uppercase() }
        }
        GlassTopBar(title, back, subtitle = workspace?.saved?.shown)
        if (original == null || original !== workspace || !original.isOpenBot) {
            Empty("Workspace changed","Reopen this editor from the active OpenBot workspace.")
        } else if (page == "notifications") {
            NotificationSettings(original, peer)
        } else if (page in accountPages) {
            AccountPage(original, page, id, navigate)
        } else if (peer == null && page != "new-agent") {
            Empty("Reconnecting…","This page will open when the server connects.",action = {
                FilledTonalButton(onClick = { original.retry() }) { Text("Reconnect now") }
            })
        } else if (page in memberPages && peer != null) {
            MemberPage(original, peer, page, id, child, updates ?: 0L, back, navigate)
        } else if (page == "agent-skills" && peer != null) {
            val model = bot.openbot.nativeapp.ui.LocalModel.current
            val state by original.state.collectAsStateWithLifecycle()
            val name = state.bots.find { it.id == id }?.name ?: "this bot"
            Column(Modifier.verticalScroll(rememberScrollState())) {
                SkillManager(peer, listOf(MarketAgent(id, name, null, null)), updates ?: 0L,
                    openBot = { back() }, create = {
                        state.bots.find { it.id == id }?.let { bot ->
                            model.composer(original.saved.place.id, bot.id, null, bot.threadId).insert("Help me make a new skill. Ask me what it should do before you make it.")
                            navigate(Routes.chat(bot.id))
                        }
                    }, browse = { navigate("${Routes.TEMPLATES}?skills=true") })
            }
        } else key(original, page, id, child, revision) {
            val scope = key(peer) { rememberCoroutineScope() }
            val haptic = rememberHaptic()
            var panel by remember(peer) { mutableStateOf<Panel?>(null) }
            var failure by remember(peer) { mutableStateOf<String?>(null) }
            LaunchedEffect(peer) {
                if (peer == null) return@LaunchedEffect
                try {
                    panel = Panel(peer.editors(),form,back,navigate,{ revision++ },scope,haptic,once)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = problem(e)
                }
            }
            val ui = panel
            // Keep the original expected content/revision for forms with conflict checks.
            if (ui != null && page in setOf("library", "calendar", "workflows", "agent-routines", "channel-routines",
                    "editors", "dashboard", "usage", "vault", "models", "backups", "runs", "run", "workflow", "workflow-queue", "tables", "memories", "channel-folders",
                    "updates", "programs", "machine", "server", "agent-folders", "deleted-chats", "browser-profiles", "provider-accounts"))
                SideEffect { ui.updates = updates ?: 0L }
            val message = failure ?: ui?.error
            if (message != null) SettingRow(message, if (page == "new-agent") "Retry connection" else "Reload and discard local edits",
                Icons.Rounded.Refresh, onClick = { revision++ })
            if (page == "new-agent" && form.partial == null) {
                val state by original.state.collectAsStateWithLifecycle()
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(8.dp)) {
                    if (peer == null) SettingRow("Editing offline", "Reconnect to create this bot", Icons.Rounded.CloudOff, original::retry)
                    newAgent(form, ui, state.bots)
                }
            } else if (ui == null || peer == null) {
                if (message == null) SettingsSkeleton(3)
            } else {
                if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                CompositionLocalProvider(bot.openbot.nativeapp.ui.common.LocalTeam provides peer) { Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    with(ui) {
                        when (page) {
                            "editors" -> directory()
                            "agent","new-agent" -> agent(id)
                            "channel","new-channel" -> channel(id,child)
                            "models","backups" -> modelsPage(id,page == "backups")
                            "instructions" -> filePage(id)
                            "agent-memory" -> agentMemory(id)
                            "agent-voice" -> agentVoicePage(id)
                            "agent-permissions" -> agentPermissions(id, peer)
                            "template" -> template(id)
                            "memories","channel-folders" -> channelRecords(id,page)
                            "usage","library","local-servers" -> serverPage(page,id)
                            "agent-routines","channel-routines","calendar" -> routinePage(page,id)
                            "vault" -> vaultPage(id)
                            "roles" -> rolesPage()
                            "role" -> rolePage(id)
                            "member-roles" -> memberRoles(id)
                            "server", "identity", "updates", "audit", "programs", "sites", "machine", "storage", "behavior", "voice-models", "browser-profiles" -> serverAdminPage(page)
                            "screen-control", "skill-defaults", "provider-accounts" -> hostSettingPage(page)
                            "new-agents", "agent-programs", "provider-environment", "google-apps", "openbot-mcp", "github-repositories", "account-sharing" -> providerAdminPage(page, id)
                            "activity" -> activityPage()
                            "agent-advanced" -> agentAdvancedPage(id)
                            "agent-folders" -> agentFoldersPage(id)
                            "agent-files" -> agentFilesPage(id)
                            "archived-memories" -> archivedMemoriesPage(id)
                            "tables" -> tablesPage(id)
                            "table" -> tablePage(child)
                            "deleted-chats" -> deletedChatsPage()
                            "transfer-server" -> serverCopyPage()
                            "import-hermes" -> hermesPage()
                            "workflows","workflow","workflow-edit","workflow-step","workflow-ask","workflow-queue","versions","version","runs","run","github-events" -> workflowPage(page,id,child)
                            else -> Empty("Nothing here","This page is not part of this workspace.",action = { FilledTonalButton(onClick = back) { Text("Go back") } })
                        }
                    }
                } }
                ui.confirm?.let { (message, submit) ->
                    GlassDialog("Confirm change",message,{ ui.confirm = null },
                        DialogAction("Continue") { ui.confirm = null; submit() },
                        DialogAction("Cancel") { ui.confirm = null })
                }
            }
        }
    }
}

@Composable
internal fun field(label: String, value: String, max: Int, multi: Boolean = false, change: (String) -> Unit) {
    OutlinedTextField(value,change,Modifier.fillMaxWidth(),label = { Text(label) },
        shape = RoundedCornerShape(24.dp),
        keyboardOptions = KeyboardOptions(imeAction = if (multi) ImeAction.Default else ImeAction.Next),
        isError = value.length > max, singleLine = !multi, maxLines = if (multi) 10 else 1)
}

@Composable
internal fun toggle(label: String, selected: Boolean, change: (Boolean) -> Unit) {
    SettingRow(label,onClick = { change(!selected) },trailing = { Switch(selected,change) })
}

@Composable
internal fun <T> records(rows: List<T>, content: @Composable (T) -> Unit) {
    var limit by remember(rows) { mutableIntStateOf(30) }
    if (rows.isEmpty()) SettingRow("Nothing here yet", icon = Icons.Rounded.Inbox)
    rows.take(limit).forEach { content(it) }
    if (rows.size > limit) TextButton(onClick = { limit += 30 }) { Text("Show more (${rows.size - limit})") }
}
