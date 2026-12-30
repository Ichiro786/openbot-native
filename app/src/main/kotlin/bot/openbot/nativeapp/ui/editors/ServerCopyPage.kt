package bot.openbot.nativeapp.ui.editors

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Saves agents to a file on this phone, and brings them in from one. */
@Composable
internal fun Panel.serverCopyPage() {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var job by remember { mutableStateOf<Job?>(null) }
    var progress by remember { mutableStateOf<Float?>(null) }
    var preview by remember { mutableStateOf<CopyPreview?>(null) }
    var result by remember { mutableStateOf<CopyResult?>(null) }
    var said by remember { mutableStateOf<String?>(null) }
    var choice by remember { mutableStateOf<CopyChoice?>(null) }
    var kind by remember { mutableStateOf(CopyKind.Server) }

    fun work(failure: String, run: suspend () -> Unit) {
        if (job?.isActive == true || busy) return
        said = null
        job = scope.launch {
            busy = true
            progress = 0f
            try { run() }
            catch (e: CancellationException) { said = "Stopped"; throw e }
            catch (e: RpcFailure.Http) { said = e.detail ?: failure }
            catch (_: BrokenCopy) { said = "The copy arrived damaged. Try again." }
            catch (_: Exception) { said = failure }
            finally { busy = false; progress = null }
        }
    }

    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val wanted = choice
        if (uri != null && wanted != null) work("The copy could not be saved. Check the free space and the connection.") {
            try {
                val stream = withContext(Dispatchers.IO) { checkNotNull(resolver.openOutputStream(uri, "wt")) }
                val warnings = stream.use { api.saveCopy(wanted, it) { done -> progress = done } }
                said = (listOf("Saved.") + warnings).joinToString(" ")
            } catch (e: Exception) {
                // Half a copy would look like a whole one.
                runCatching { android.provider.DocumentsContract.deleteDocument(resolver, uri) }
                throw e
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) work("The server couldn’t read this file.") {
            val (name, size) = withContext(Dispatchers.IO) {
                resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { if (it.moveToFirst()) (it.getString(0) ?: "import.zip") to it.getLong(1) else null } ?: error("No file")
            }
            preview = api.readCopy(kind, name, size, { checkNotNull(resolver.openInputStream(uri)) }) { progress = it }
        }
    }

    progress?.let {
        LinearProgressIndicator({ it }, Modifier.fillMaxWidth())
        FilledStop { job?.cancel() }
    }
    said?.let { SettingRow(it, icon = Icons.Rounded.Info) }
    result?.let { done ->
        SectionLabel("Done")
        SettingRow(if (done.added.isEmpty()) "Nothing was added" else "Added ${done.added.joinToString()}", icon = Icons.Rounded.CheckCircle)
        for ((name, reason) in done.skipped) SettingRow("$name was left out", reason, Icons.Rounded.Info)
        if (done.signIn.isNotEmpty()) SettingRow("Sign in again to ${done.signIn.joinToString()}", "A copy never holds sign-ins", Icons.Rounded.Key)
        for (warning in done.warnings) Hint(warning)
        return
    }
    preview?.let { return importChoice(it, { preview = null; scope.launch { runCatching { api.dropCopy(it) } } }) { agents, channels, settings, preferences ->
        work("The server couldn’t add this. Look at its agents before you try again.") {
            result = api.addCopy(it, agents, channels, settings, preferences, java.time.ZoneId.systemDefault().id)
            preview = null
        }
    } }

    if (api.has("instance-transfer-chunks-v1")) load({ agents().map { it.string("id") to it.string("name") } }) { agents ->
        var chosen by remember { mutableStateOf(agents.map { it.first }.toSet()) }
        var files by remember { mutableStateOf(true) }
        var settings by remember { mutableStateOf(true) }
        var history by remember { mutableStateOf(true) }
        var channels by remember { mutableStateOf(true) }
        var preferences by remember { mutableStateOf(false) }
        val full = api.has("instance-transfer-full-copy-v1") || api.has("instance-transfer-large-v1")
        SectionLabel("Save a copy")
        Hint("The file holds the agents with their instructions, skills, memories and routines. It is not locked, so keep it safe. Sign-ins and the vault stay on the server.")
        ManyChips(agents, chosen) { chosen = it }
        toggle("Files", files) { files = it }
        toggle("Channels and settings", settings) { settings = it }
        if (full) {
            toggle("Chats of the agents", history) { history = it }
            toggle("Messages in channels", channels) { channels = it }
            toggle("The server’s own preferences", preferences) { preferences = it }
        }
        press("Save to this phone", chosen.isNotEmpty()) {
            choice = CopyChoice(agents.map { it.first }.filter { it in chosen }, files, settings, full && history, full && channels, full && preferences)
            save.launch("openbot-copy-${java.time.LocalDate.now()}.zip")
        }
    }
    SectionLabel("Bring agents in")
    if (api.has("instance-transfer-chunks-v1")) SettingRow("From a copy of an OpenBot server", "A file that was saved here or in the desktop app", Icons.Rounded.Unarchive, onClick = { kind = CopyKind.Server; pick.launch(arrayOf("*/*")) })
    if (api.has("agent-import-v2")) SettingRow("From another app", "The ZIP file that another agent app exported", Icons.Rounded.FolderZip, onClick = { kind = CopyKind.Agents; pick.launch(arrayOf("application/zip", "application/octet-stream")) })
    if (api.has("hermes-import-v1")) SettingRow("From Hermes on the server", "Reads the Hermes folder of the server’s computer", Icons.Rounded.Computer, onClick = { open("import-hermes") })
}

@Composable
private fun Panel.FilledStop(stop: () -> Unit) = androidx.compose.material3.TextButton(stop) { Text("Stop") }

@Composable
private fun Panel.importChoice(copy: CopyPreview, cancel: () -> Unit, add: (List<String>, List<String>, Boolean, Boolean) -> Unit) {
    var agents by remember(copy) { mutableStateOf(copy.agents.map { it.key }.toSet()) }
    var channels by remember(copy) { mutableStateOf(copy.channels.map { it.key }.toSet()) }
    var settings by remember(copy) { mutableStateOf(copy.settings) }
    var preferences by remember(copy) { mutableStateOf(false) }
    SectionLabel("Agents in this file")
    for (agent in copy.agents) SettingRow(agent.name, listOfNotNull(agent.detail.ifEmpty { null }, "An agent with this name is already here".takeIf { agent.exists }).joinToString(" · "),
        onClick = { agents = if (agent.key in agents) agents - agent.key else agents + agent.key }, trailing = { androidx.compose.material3.Checkbox(agent.key in agents, null) })
    if (copy.channels.isNotEmpty()) SectionLabel("Channels")
    for (channel in copy.channels) SettingRow(channel.name, channel.detail.ifEmpty { null }, onClick = { channels = if (channel.key in channels) channels - channel.key else channels + channel.key },
        trailing = { androidx.compose.material3.Checkbox(channel.key in channels, null) })
    if (copy.settings) toggle("Channels and settings", settings) { settings = it }
    if (copy.kind == CopyKind.Server && api.has("instance-transfer-full-copy-v1")) toggle("The server’s own preferences", preferences) { preferences = it }
    for (warning in copy.warnings) Hint(warning)
    press("Add ${agents.size} agents", agents.isNotEmpty() || channels.isNotEmpty() || settings) { add(agents.toList(), channels.toList(), settings, preferences) }
    press("Cancel") { cancel() }
}

@Composable
internal fun Panel.hermesPage() {
    var result by remember { mutableStateOf<CopyResult?>(null) }
    result?.let { done ->
        SettingRow(if (done.added.isEmpty()) "Nothing was added" else "Added ${done.added.joinToString()}", icon = Icons.Rounded.CheckCircle)
        for ((name, reason) in done.skipped) SettingRow("$name was left out", reason, Icons.Rounded.Info)
        for (warning in done.warnings) Hint(warning)
        return
    }
    val scope = rememberCoroutineScope()
    load({ listOf(hermes()) }) { (found) ->
        if (found == null) return@load Empty("No Hermes here", "There is no Hermes folder on the server’s computer.")
        val (token, profiles) = found
        var chosen by remember { mutableStateOf(profiles.map { it.key }.toSet()) }
        var allow by remember { mutableStateOf(emptySet<Pair<String, String>>()) }
        for (profile in profiles) {
            toggle(profile.name, profile.key in chosen) { on -> chosen = if (on) chosen + profile.key else chosen - profile.key }
            profile.agent?.let { Hint("Adds to the agent $it, which came from here before.") }
            if (profile.key in chosen) for (item in profile.items) {
                val id = profile.key to item.id
                // These can run programs, so the host wants each one allowed by name.
                if (item.status == "approve") toggle("Allow ${item.title}", id in allow) { on -> allow = if (on) allow + id else allow - id }
                else SettingRow(item.title, if (item.status == "ready") "Comes along" else "Stays behind")
            }
        }
        press("Add ${chosen.size} agents", chosen.isNotEmpty()) {
            scope.launch {
                busy = true
                try { result = api.addHermes(token, chosen.associateWith { key -> allow.filter { it.first == key }.map { it.second }.toSet() }) }
                catch (e: CancellationException) { throw e }
                catch (_: Exception) { error = "The server couldn’t add this. Look at its agents before you try again." }
                finally { busy = false }
            }
        }
    }
}
