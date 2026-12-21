package bot.openbot.nativeapp.ui.settings

import bot.openbot.nativeapp.ui.common.SecretField
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.protocol.InstaBoxClient
import bot.openbot.nativeapp.protocol.InstaBoxError
import bot.openbot.nativeapp.protocol.InstaBoxLink
import bot.openbot.nativeapp.protocol.InstaBoxMachine
import bot.openbot.nativeapp.protocol.InstaBoxProblem
import bot.openbot.nativeapp.protocol.MachineState
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date

private sealed interface Setup {
    data object Key : Setup
    data object Checking : Setup
    data class Pick(val key: String, val machines: List<InstaBoxMachine>, val chosen: String?) : Setup
}

internal fun machineWord(m: InstaBoxMachine) = when (m.state) {
    MachineState.Running -> if (m.ready) "Running" else "Starting"
    MachineState.Starting -> "Starting"
    MachineState.Stopping -> "Going to sleep"
    MachineState.Asleep -> if (m.paused) "Asleep, memory kept" else "Stopped"
    MachineState.Failed -> "Failed on InstaBox"
}

internal fun instaboxReason(e: Exception): String = when (e) {
    is InstaBoxError -> when (e.problem) {
        InstaBoxProblem.KeyRejected -> "InstaBox didn't accept this key. Check you copied all of it."
        InstaBoxProblem.KeyMissingScope -> "This key can't read or start machines. Make one with machines:read and machines:write."
        else -> e.problem.says
    }
    else -> "Couldn't reach InstaBox. Check your connection and try again."
}

/**
 * The one-time link between a workspace and the InstaBox machine it runs on, so this phone can start the machine itself
 * when InstaBox has put it to sleep. Security: the key is pasted here, checked with InstaBox, and kept only in this phone's
 * sealed vault; it is never shown again, logged or sent anywhere but InstaBox's API.
 */
@Composable
fun InstaBoxScreen(model: AppModel, placeId: String, onBack: () -> Unit, openLog: () -> Unit) {
    val places by model.places.collectAsStateWithLifecycle()
    val saved = places?.places?.firstOrNull { it.place.id == placeId } ?: return Loading(Modifier.fillMaxSize())
    val link = saved.instabox
    var replacing by remember(placeId) { mutableStateOf(false) }
    var removing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("instabox")) {
        GlassTopBar("InstaBox wake", onBack, subtitle = saved.shown)
        if (link != null && !replacing) Linked(model, link, onReplace = { replacing = true }, onRemove = { removing = true }, openLog = openLog)
        else SetupSteps(model, saved.place.origin, saving = saving, onDone = { link ->
            saving = true
            scope.launch {
                try { if (model.linkInstaBox(placeId, link)) replacing = false } finally { saving = false }
            }
        }, onCancel = if (link != null) ({ replacing = false }) else null)
    }
    if (removing) GlassDialog(
        "Stop waking this machine?",
        "dusk bot forgets the InstaBox key on this phone. The key still works on InstaBox until you delete it there.",
        onDismiss = { removing = false },
        confirm = DialogAction("Remove", "instabox.remove.confirm", destructive = true, enabled = !saving) {
            saving = true
            scope.launch {
                try { if (model.linkInstaBox(placeId, null)) removing = false } finally { saving = false }
            }
        },
        dismiss = DialogAction("Cancel") { removing = false },
        tag = "instabox.remove",
    )
}

@Composable
private fun Linked(model: AppModel, link: InstaBoxLink, onReplace: () -> Unit, onRemove: () -> Unit, openLog: () -> Unit) {
    val scope = rememberCoroutineScope()
    var status by remember(link) { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        SettingRow(
            link.machineName.ifBlank { "InstaBox machine" },
            "Linked · key ${InstaBoxClient.hint(link.key)}",
            Icons.Rounded.Computer,
            trailing = { Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(end = 8.dp)) },
        )
        Text(
            "When this workspace is asleep, opening dusk bot, coming back to it, sending a message or tapping Wake now starts the machine and connects when it is ready. InstaBox still puts it to sleep when it is idle, so it only runs while you use it.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
        )
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = {
                status = "Checking…"
                scope.launch {
                    status = try { machineWord(model.instabox.machine(link.key, link.machineId)) }
                    catch (e: CancellationException) { throw e } catch (e: Exception) { instaboxReason(e) }
                }
            }, modifier = Modifier.testTag("instabox.check")) { Text("Check machine") }
            TextButton(onClick = openLog) { Text("Connection log") }
        }
        status?.let { Text(it, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 20.dp).testTag("instabox.status")) }
        SectionLabel("Key")
        SettingRow("Replace key", "Use a new key or another machine", Icons.Rounded.Key, onClick = onReplace)
        SettingRow("Remove", "Stop waking this machine from this phone", Icons.Rounded.Bedtime, onClick = onRemove)
    }
}

@Composable
private fun SetupSteps(model: AppModel, origin: String?, saving: Boolean, onDone: (InstaBoxLink) -> Unit, onCancel: (() -> Unit)?) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var setup by remember { mutableStateOf<Setup>(Setup.Key) }
    var entering by remember { mutableStateOf(false) }
    var pasted by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<String?>(null) }
    fun check() {
        val key = InstaBoxClient.key(pasted) ?: run { problem = "That isn't an InstaBox API key. It starts with ibk_."; return }
        problem = null
        setup = Setup.Checking
        scope.launch {
            setup = try {
                model.instabox.check(key)
                val machines = model.instabox.machines(key)
                val pick = Setup.Pick(key, machines, matching(model.instabox, key, machines, origin))
                pasted = ""
                entering = false
                pick
            } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = instaboxReason(e); Setup.Key }
        }
    }
    when (val s = setup) {
        Setup.Key, Setup.Checking -> Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
            Text(
                "InstaBox puts an idle machine to sleep, and a sleeping machine can't answer this phone. Give dusk bot an InstaBox API key once and it starts the machine for you whenever you use this workspace.",
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(vertical = 12.dp),
            )
            Step(1, "Open API keys on InstaBox and create a key with machines:read and machines:write.")
            FilledTonalButton(
                onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(InstaBoxClient.KEYS_PAGE))) } },
                modifier = Modifier.padding(start = 36.dp, bottom = 12.dp).testTag("instabox.keysPage"),
            ) { Text("Open InstaBox API keys") }
            Step(2, "Copy the key and check it with InstaBox.")
            Button(onClick = { entering = true }, modifier = Modifier.testTag("instabox.enter")) { Text("Enter API key") }
            if (onCancel != null) TextButton(onClick = onCancel) { Text("Cancel") }
            if (entering) {
                val close = { pasted = ""; problem = null; entering = false }
                GlassDialog("InstaBox API key", onDismiss = close, dismissible = s != Setup.Checking, scrollBody = true,
                    confirm = DialogAction(if (s == Setup.Checking) "Checking…" else "Continue", "instabox.continue", enabled = s != Setup.Checking) { check() },
                    dismiss = DialogAction("Cancel", enabled = s != Setup.Checking, onClick = close),
                ) {
                    Text("This key is sent only to InstaBox and stored in the phone’s sealed vault when linked.")
                    SecretField(pasted, { pasted = it.trim(); problem = null }, "API key", Modifier.testTag("instabox.key"), enabled = s != Setup.Checking)
                    problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                }
            }
        }

        is Setup.Pick -> Column(Modifier.fillMaxSize()) {
            Step(3, "Choose the machine this workspace runs on.", Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            if (s.machines.isEmpty()) Empty("No machines", "This key's InstaBox workspace has no machines.", Modifier.fillMaxWidth()) {
                TextButton(enabled = !saving, onClick = { setup = Setup.Key }) { Text("Use another key") }
            } else {
                LazyColumn(Modifier.weight(1f)) {
                    items(s.machines, key = { it.id }) { m ->
                        SettingRow(m.name.ifBlank { m.id }, machineWord(m), Icons.Rounded.Computer, onClick = { setup = s.copy(chosen = m.id) }, trailing = {
                            RadioButton(s.chosen == m.id, { setup = s.copy(chosen = m.id) })
                        })
                    }
                }
                Row(Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = { s.machines.firstOrNull { it.id == s.chosen }?.let { onDone(InstaBoxLink(s.key, it.id, it.name)) } },
                        enabled = !saving && s.chosen != null,
                        modifier = Modifier.testTag("instabox.save"),
                    ) { Text(if (saving) "Saving…" else "Link machine") }
                    TextButton(enabled = !saving, onClick = { setup = Setup.Key }) { Text("Back") }
                }
            }
        }
    }
}

/** The machine whose public ports serve this workspace's address, or the only machine there is. */
private suspend fun matching(client: InstaBoxClient, key: String, machines: List<InstaBoxMachine>, origin: String?): String? {
    machines.singleOrNull()?.let { return it.id }
    val host = origin?.let { runCatching { Uri.parse(it).host }.getOrNull() } ?: return null
    return machines.firstOrNull { m ->
        runCatching { client.addresses(key, m.id) }.getOrDefault(emptyList()).any { runCatching { Uri.parse(it).host }.getOrNull() == host }
    }?.id
}

@Composable
private fun Step(n: Int, text: String, modifier: Modifier = Modifier) {
    Row(modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.Top) {
        Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primaryContainer) {
            Text("$n", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp))
        }
        Spacer(Modifier.padding(start = 12.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** What this phone did to reach the workspace in use. Lines are already scrubbed of keys, tokens and addresses. */
@Composable
fun ConnectionLogScreen(model: AppModel, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return Loading(Modifier.fillMaxSize())
    val entries by ws.log.entries.collectAsStateWithLifecycle()
    @Suppress("DEPRECATION") // LocalClipboard is suspend-only; these copies happen in click handlers.
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val time = remember { DateFormat.getTimeInstance(DateFormat.MEDIUM) }
    fun report() = ws.log.report(if (ws.isOpenBot) "OpenBot connection log" else "dusk bot connection log · ${ws.saved.shown}")
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("connectionLog")) {
        GlassTopBar("Connection log", onBack, subtitle = ws.saved.shown) {
            TextButton(onClick = { clipboard.setText(AnnotatedString(report())); scope.launch { snackbar.showSnackbar("Log copied") } }, enabled = entries.isNotEmpty()) { Text("Copy") }
            TextButton(onClick = {
                runCatching { context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report()), null)) }
            }, enabled = entries.isNotEmpty()) { Text("Share") }
        }
        if (entries.isEmpty()) Empty("Nothing yet", "Steps this phone takes to reach ${ws.saved.shown} show here.", Modifier.fillMaxWidth())
        else LazyColumn(Modifier.weight(1f), reverseLayout = true) {
            items(entries.asReversed(), key = { e -> "${e.at}:${System.identityHashCode(e)}" }) { e ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                    Text(time.format(Date(e.at)), style = MaterialTheme.typography.labelMedium, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.padding(start = 12.dp))
                    Text(e.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Text(
            "Keys, tokens and addresses are left out, so the log is safe to share.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(20.dp),
        )
    }
}
