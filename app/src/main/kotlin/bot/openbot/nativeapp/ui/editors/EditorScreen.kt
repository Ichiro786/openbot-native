package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Workspace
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
    e is IllegalArgumentException -> "Check the entered values and selection."
    else -> "Could not confirm the result. Check the host before retrying."
}

internal class Panel(val api: Editors, val form: AgentForm, val back: () -> Unit, val navigate: (String) -> Unit,
    val reload: () -> Unit, private val scope: CoroutineScope, private val haptic: (Int) -> Unit) {
    var updates by mutableLongStateOf(0L)
    var busy by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var confirm by mutableStateOf<Pair<String, () -> Unit>?>(null)

    fun open(page: String, id: String = "", child: String = "") {
        if (!busy) navigate(editorRoute(page,id,child))
    }

    @Composable
    fun action(label: String, enabled: Boolean = true, warning: String? = null, close: Boolean = false,
        run: suspend Editors.() -> Unit) {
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
        FilledTonalButton(onClick = {
            if (warning == null) submit() else confirm = warning to submit
        },enabled = enabled && !busy, modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(26.dp)) { Text(label, maxLines = 1) }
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
        if (ready != null) show(ready) else if (error == null) Loading(Modifier.fillMaxWidth())
    }
}

@Composable
internal fun EditorScreen(workspace: Workspace?, page: String, id: String, child: String,
    back: () -> Unit, navigate: (String) -> Unit) {
    val original = remember { workspace }
    val peer = workspace?.integrations?.collectAsStateWithLifecycle()?.value
    val updates = workspace?.integrationRevision?.collectAsStateWithLifecycle()?.value
    var revision by remember { mutableIntStateOf(0) }
    val form = remember(original, page, id, revision) { AgentForm() }
    Column(Modifier.fillMaxSize().navigationBarsPadding().imePadding()) {
        val title = when (page) {
            "new-agent" -> "New bot"
            "agent" -> "Bot profile"
            "agent-voice" -> "Voice"
            "agent-memory" -> "Memory"
            "agent-skills" -> "Skills"
            "agent-permissions" -> "Tools & permissions"
            "instructions" -> "Instructions"
            "editors" -> "Editors"
            "calendar" -> "Calendar"
            "library" -> "Library"
            else -> page.replace('-', ' ').replaceFirstChar { it.uppercase() }
        }
        GlassTopBar(title, back, subtitle = workspace?.saved?.shown)
        if (original == null || original !== workspace || !original.isOpenBot) {
            Empty("Workspace changed","Reopen this editor from the active OpenBot workspace.")
        } else if (peer == null) {
            LaunchedEffect(page) { original.retry() }
            Empty("Reconnecting…","Your draft and cached bots stay put. This screen opens by itself when the server answers.",action = {
                FilledTonalButton(onClick = { original.retry() }) { Text("Reconnect now") }
            })
        } else key(original,peer,page,id,child,revision) {
            val scope = rememberCoroutineScope()
            val haptic = rememberHaptic()
            var panel by remember { mutableStateOf<Panel?>(null) }
            var failure by remember { mutableStateOf<String?>(null) }
            LaunchedEffect(Unit) {
                try {
                    panel = Panel(peer.editors(),form,back,navigate,{ revision++ },scope,haptic)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    failure = problem(e)
                }
            }
            val ui = panel
            // Keep the original expected content/revision for forms with conflict checks.
            if (ui != null && page in setOf("library", "calendar", "workflows", "agent-routines", "channel-routines",
                    "editors", "dashboard", "usage", "models", "backups", "runs", "run", "tables", "memories", "channel-folders"))
                SideEffect { ui.updates = updates ?: 0L }
            val message = failure ?: ui?.error
            if (message != null) SettingRow(message,"Tap to reload and discard local edits",onClick = { revision++ })
            if (ui == null) {
                if (message == null) Loading(Modifier.fillMaxSize())
            } else {
                if (ui.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    with(ui) {
                        when (page) {
                            "editors" -> directory()
                            "agent","new-agent" -> agent(id)
                            "channel","new-channel" -> channel(id,child)
                            "models","backups" -> modelsPage(id,page == "backups")
                            "instructions" -> filePage(id)
                            "agent-memory" -> agentMemory(id)
                            "agent-skills" -> agentSkillsPage(id, peer)
                            "agent-voice" -> agentVoicePage(id)
                            "agent-permissions" -> agentPermissions(id, peer)
                            "template" -> template(id)
                            "memories","channel-folders" -> channelRecords(id,page)
                            "usage","dashboard","library","tables","local-servers" -> serverPage(page,id)
                            "agent-routines","channel-routines","calendar" -> routinePage(page,id)
                            "workflows","workflow","versions","version","runs","run","github-events" -> workflowPage(page,id,child)
                            else -> Empty("Nothing here","This page is not part of this workspace.",action = { FilledTonalButton(onClick = back) { Text("Go back") } })
                        }
                    }
                }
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
        shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        isError = value.length > max, singleLine = !multi, maxLines = if (multi) 10 else 1)
}

@Composable
internal fun toggle(label: String, selected: Boolean, change: (Boolean) -> Unit) {
    SettingRow(label,onClick = { change(!selected) },trailing = { Switch(selected,change) })
}

@Composable
internal fun <T> records(rows: List<T>, content: @Composable (T) -> Unit) {
    var limit by remember(rows) { mutableIntStateOf(30) }
    if (rows.isEmpty()) androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
        .background(MaterialTheme.colorScheme.surfaceContainerLow, androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
        .padding(20.dp)) { Text("Nothing here yet", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    rows.take(limit).forEach { content(it) }
    if (rows.size > limit) TextButton(onClick = { limit += 30 }) { Text("Show more (${rows.size - limit})") }
}
