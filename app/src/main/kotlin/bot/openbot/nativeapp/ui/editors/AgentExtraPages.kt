package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.protocol.Attachment
import bot.openbot.nativeapp.ui.avatar.ChannelIconFace
import bot.openbot.nativeapp.ui.avatar.channelIcons
import bot.openbot.nativeapp.ui.chat.MediaViewer
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/** What the agent does by itself, how much at once, and what its own program offers. */
@Composable
internal fun Panel.agentAdvancedPage(id: String) {
    load({ switches(id) }) { rows ->
        if (rows.isNotEmpty()) SectionLabel("Behavior")
        for ((switch, on) in rows) {
            toggle(switch.title, on) { next -> change(switch.warning) { setSwitch(id, switch, next) } }
            Hint(switch.note)
        }
    }
    if (api.has("agent-host-settings-v1")) load({ settingOf("agent-host-settings-v1", "admin/agents/host-settings", id) }) { row ->
        val words = mapOf("steer" to "Joins the work", "queue" to "Waits until the work is done")
        PickRow("A message while it works", listOf<Pair<String?, String>>(null to "Server default: ${words[row.string("defaultBusyMessageMode")]?.lowercase()}") + words.map { it.key to it.value }, row.text("busyMessageMode")) { change { setBusyMode(id, it) } }
    }
    if (api.has("agent-task-limit-v1")) load({ listOf(taskLimit(id)) }) { (limit) ->
        PickRow("Threads at the same time", listOf<Pair<Long?, String>>(null to "Server default") + (1L..4).map { it to "$it" }, limit) { change { setTaskLimit(id, it) } }
    }
    if (api.has("agent-compaction-size-v1")) load({ listOf(compactAt(id)) }) { (tokens) ->
        val sizes = (listOf(100_000L, 150_000, 200_000, 300_000, 400_000, 500_000, 700_000, 1_000_000) + listOfNotNull(tokens)).distinct().sorted()
        PickRow("Shorten long chats at", listOf<Pair<Long?, String>>(null to "Server default") + sizes.map { it to "${it / 1000}K tokens" }, tokens, "A smaller size costs less, and the agent forgets details sooner.") { change { setCompactAt(id, it) } }
    }
    if (api.has(BROWSER_PROFILES)) agentBrowserRows(id)
    if (api.has("agent-email-send-v1")) load({ mailWithoutAsking(id) }) { (mail, on) ->
        if (mail) {
            SectionLabel("Mail")
            toggle("Send mail without asking", on) { next -> change(if (next) "Let this agent send mail to anyone without showing it to you first?" else null) { setMailWithoutAsking(id, next) } }
        }
    }
    if (api.has("agent-session-settings-v1")) load({ sessionSettings(id) }) { session ->
        if (session.rows.isEmpty()) return@load
        SectionLabel("This agent’s own program")
        if (session.pending) Hint("A change takes effect with the next message.")
        for (row in session.rows) {
            if (row.on != null) toggle(row.name, row.on) { on -> change { setSession(id, row.id, JsonPrimitive(on)) } }
            else PickRow(row.name, row.choices.map { it.value to it.name }.ifEmpty { listOf(row.value.orEmpty() to row.value.orEmpty()) }, row.value.orEmpty()) { change { setSession(id, row.id, JsonPrimitive(it)) } }
            row.note?.takeIf { it.isNotBlank() }?.let { Hint(it) }
            if (row.own) TextButton({ change { setSession(id, row.id, null) } }, enabled = !busy) { Text("Use the default") }
        }
    }
}

@Composable
internal fun Panel.agentFoldersPage(id: String) {
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    var browse by remember { mutableStateOf<String?>(null) }
    fun act(action: String, path: String) {
        if (busy) return
        scope.launch {
            busy = true
            said = null
            try { said = api.changeAgentFolder(id, action, path); updates++ }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { said = "The server couldn’t confirm this. Look at the list before you try again." }
            finally { busy = false }
        }
    }
    said?.let { SettingRow(it, icon = Icons.Rounded.Info) }
    load({ folders(id) }) { folders ->
        Hint("The agent may read and change everything in these folders of the server’s computer.")
        SettingRow("Its own workspace", folders.workspace, Icons.Rounded.Home)
        SettingRow("Shared with all agents", folders.shared, Icons.Rounded.FolderShared)
        for ((path, found) in folders.folders) SettingRow(path.substringAfterLast('/').ifEmpty { path }, if (found) path else "$path is no longer there", Icons.Rounded.Folder, onClick = { browse = path }, trailing = {
            TextButton({ act("remove", path) }, enabled = !busy) { Text("Remove") }
        })
        if (folders.excluded.isNotEmpty()) SectionLabel("Left out")
        for (path in folders.excluded) SettingRow(path.substringAfterLast('/').ifEmpty { path }, path, Icons.Rounded.FolderOff, trailing = { TextButton({ act("include", path) }, enabled = !busy) { Text("Allow") } })
        press("Choose a folder", folders.folders.size < 32) { browse = "" }
        browse?.let { start ->
            FolderPicker({ path -> browseFolders(id, path) }, start.ifEmpty { null }, { browse = null }, "Add this folder", { act("add", it) },
                "Leave out".takeIf { folders.folders.isNotEmpty() }, { act("exclude", it) })
        }
    }
}

/** Walks through the folders of the server's computer. */
@Composable
internal fun Panel.FolderPicker(read: suspend Editors.(String?) -> FolderPage, start: String?, dismiss: () -> Unit, label: String, pick: (String) -> Unit, second: String? = null, other: (String) -> Unit = {}) {
    var path by remember { mutableStateOf(start) }
    var page by remember { mutableStateOf<FolderPage?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(path) {
        failed = false
        try { page = api.read(path) } catch (e: CancellationException) { throw e } catch (_: Exception) { failed = true }
    }
    val now = page
    GlassDialog(now?.path?.substringAfterLast('/')?.ifEmpty { "Computer" } ?: "Folders", dismiss, DialogAction(label, enabled = now != null && !failed) { dismiss(); pick(checkNotNull(now).path) }, DialogAction("Cancel", onClick = dismiss), scrollBody = true) {
        if (failed) Text("The server can’t open this folder.", color = MaterialTheme.colorScheme.error)
        if (now == null) { if (!failed) SettingsSkeleton(3); return@GlassDialog }
        Text(now.path, style = MaterialTheme.typography.bodySmall)
        now.parent?.let { SettingRow("Up", icon = Icons.Rounded.ArrowUpward, onClick = { path = it }) }
        if (now.path != now.home) SettingRow("Home", icon = Icons.Rounded.Home, onClick = { path = now.home })
        for ((name, at) in now.volumes) if (!now.path.startsWith(at) || at == "/") SettingRow(name, at, Icons.Rounded.Storage, onClick = { path = at })
        for ((name, at) in now.entries) SettingRow(name, icon = Icons.Rounded.Folder, onClick = { path = at })
        if (now.entries.isEmpty()) Text("No folders in here.")
        if (now.more) Text("There are more folders than this list shows.")
        if (second != null) TextButton({ dismiss(); other(now.path) }) { Text("$second: ${now.path.substringAfterLast('/')}") }
    }
}

/** The agent's files in chats, and its workspace on the server. */
@Composable
internal fun Panel.agentFilesPage(id: String) {
    var workspace by remember { mutableStateOf(false) }
    if (api.has("workspace-directory-v1")) ChoiceChips(listOf(false to "In chats", true to "Workspace"), workspace) { workspace = it }
    if (workspace) return workspaceFiles(id)
    var viewing by remember { mutableStateOf<Attachment?>(null) }
    var search by remember { mutableStateOf("") }
    viewing?.let { MediaViewer(listOf(it), it) { viewing = null } }
    load({ storageUse(refresh = false, agent = id) }) { use ->
        SettingRow(bytes(use.parts.sumOf { it.second }), "Used by this agent", Icons.Rounded.Storage)
        field("Search", search, 200) { search = it }
        val files = use.files.filter { it.name.contains(search.trim(), ignoreCase = true) }
        if (use.more) Hint("There are more files than this list shows.")
        records(files) { file ->
            SettingRow(file.name, listOfNotNull(bytes(file.size), file.chat, file.at.takeIf { it > 0 }?.let { moment(it) }).joinToString(" · "), Icons.Rounded.Description,
                onClick = { viewing = Attachment("openbot", file.id, file.mime, file.name, file.size) }, trailing = {
                    if (file.deletable) TextButton({ change("Delete ${file.name} from the server? Chats that use it lose it.") { deleteStored(file.id) } }, enabled = !busy) { Text("Delete") }
                })
        }
    }
}

@Composable
private fun Panel.workspaceFiles(id: String) {
    var path by remember { mutableStateOf("") }
    key(path) {
        load({ workspace(id, path) }) { page ->
            SectionLabel(page.path.ifEmpty { page.name })
            page.parent?.let { up -> SettingRow("Up", icon = Icons.Rounded.ArrowUpward, onClick = { path = up }) }
            if (page.entries.isEmpty()) Hint("This folder is empty.")
            for (entry in page.entries) if (entry.folder) SettingRow(entry.name, icon = Icons.Rounded.Folder, onClick = { path = entry.path })
                else SettingRow(entry.name, "${bytes(entry.size)} · ${moment(entry.changed)}", Icons.Rounded.Description, trailing = { SaveDocument(entry.name) { api.workspaceFile(id, entry.path) } })
            if (page.more) Hint("There are more files than this list shows.")
        }
    }
}

@Composable
internal fun Panel.archivedMemoriesPage(id: String) = load({ archivedMemories(id) }) { rows ->
    Hint("The agent no longer uses these. Bring one back, and it counts again.")
    records(rows) { memory -> SettingRow(memory.text, "Archived ${moment(memory.at)}", Icons.Rounded.Archive, trailing = { TextButton({ change { archiveMemory(id, memory.id, false) } }, enabled = !busy) { Text("Restore") } }) }
}

@Composable
internal fun Panel.tablesPage(agent: String) = load({ tables() to agents().associate { it.string("id") to it.string("name") } }) { (all, names) ->
    val rows = all.filter { agent.isEmpty() || it.text("ownerAgentId") == agent }
    Hint("Agents keep lists and records here and can all read them.")
    records(rows) { table ->
        val name = table.string("name")
        SettingRow(name, listOfNotNull((table["rowCount"] as? JsonPrimitive)?.longOrNull?.let { "$it rows" }, table.text("ownerAgentId")?.let { "kept by ${names[it] ?: "a deleted agent"}" }).joinToString(" · "), Icons.Rounded.TableChart,
            onClick = if (api.has("shared-table-rows-v1")) ({ open("table", "t", name) }) else null, trailing = {
                TextButton({ change("Permanently delete the table $name and its rows?") { deleteTable(name) } }, enabled = !busy) { Text("Delete") }
            })
    }
}

@Composable
internal fun Panel.tablePage(name: String) {
    var search by remember { mutableStateOf("") }
    var asked by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    SectionLabel(name)
    field("Search all columns", search, 200) { search = it }
    LaunchedEffect(search) { delay(400); asked = search }
    key(asked, sort) { tableRowsOf(name, asked, sort) { sort = it } }
}

@Composable
private fun Panel.tableRowsOf(name: String, asked: String, sort: Pair<String, Boolean>?, sortBy: (Pair<String, Boolean>?) -> Unit) {
    var pages by remember { mutableStateOf<List<TablePage>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    val scope = rememberCoroutineScope()
    fun more(offset: Long) = scope.launch {
        loading = true
        try { pages = pages + api.tableRows(name, offset, asked, sort) } catch (e: CancellationException) { throw e } catch (_: Exception) { error = "The server couldn’t read this table." } finally { loading = false }
    }
    LaunchedEffect(Unit) { more(0) }
    val first = pages.firstOrNull()
    if (first == null) { if (loading) SettingsSkeleton(4); return }
    Hint(if (asked.isBlank()) "${first.total} rows. Tap a column to sort by it." else "${first.total} rows match.")
    val rows = pages.flatMap { it.rows }
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        // Wide tables stay readable at a fixed width, and long text opens in full on its row.
        var open by remember { mutableStateOf<List<String>?>(null) }
        Row { first.columns.take(40).forEach { column ->
            TextButton({ sortBy(if (sort?.first != column) column to false else if (sort.second == false) column to true else null) }, Modifier.width(150.dp)) {
                Text(column + when { sort?.first != column -> ""; sort?.second == true -> " ↓"; else -> " ↑" }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            }
        } }
        for (row in rows) Surface({ open = row }) { Row { row.take(40).forEach { Text(it, Modifier.width(150.dp).padding(12.dp, 8.dp), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium) } } }
        open?.let { row -> GlassDialog(name, { open = null }, DialogAction("Done") { open = null }, scrollBody = true) {
            androidx.compose.foundation.text.selection.SelectionContainer { Column { first.columns.zip(row).forEach { (column, cell) -> Text(column, style = MaterialTheme.typography.labelMedium); Text(cell.ifEmpty { "empty" }, Modifier.padding(bottom = 12.dp)) } } }
        } }
    }
    pages.last().next?.let { next -> press(if (loading) "Loading…" else "Show more rows", !loading) { more(next) } }
    SaveDocument("$name.csv", "Save as CSV") {
        val all = mutableListOf(first.columns)
        var offset: Long? = 0
        while (offset != null) { val page = api.tableRows(name, offset, asked, sort); all += page.rows; offset = page.next?.takeIf { it > (offset ?: 0) } }
        csv(all).toByteArray()
    }
}

@Composable
internal fun Panel.deletedChatsPage() = load({ channels() }) { channels ->
    val gone = channels.filter { it["archived"] == JsonPrimitive(true) }
    Hint("Channels stay here after you delete them, with all their messages, until you delete them for good.")
    records(gone) { channel ->
        val name = channel.string("name")
        SettingRow(name, "${channel.rows("members").size} agents", Icons.Rounded.Groups, trailing = {
            Row {
                TextButton({ change { archive(channel.string("id"), false) } }, enabled = !busy) { Text("Restore") }
                if (api.has("channel-delete-v1")) TextButton({ change("Delete $name and all its messages for good?") { deleteChannel(channel.string("id")) } }, enabled = !busy) { Text("Delete") }
            }
        })
    }
}

/** The channel's picture, and how its agents share the work. */
@Composable
internal fun Panel.channelExtras(channel: JsonObject) {
    val id = channel.string("id")
    if (api.has("channel-picture-v1")) {
        var pick by remember { mutableStateOf(false) }
        var icons by remember { mutableStateOf(false) }
        val icon = channel["icon"] as? JsonObject
        SectionLabel("Picture")
        press("Choose a picture") { pick = true }
        press("Choose an icon") { icons = true }
        if (channel.text("imageUrl") != null || icon != null) action("Use the agents’ faces") {
            if (channel.text("imageUrl") != null) picture(id, null)
            if (icon != null) channelDraft(channel) { put("icon", JsonNull) }
        }
        if (pick) CropPhoto("Channel picture", round = false, dismiss = { pick = false }) { jpeg -> pick = false; change { picture(id, jpeg) } }
        if (icons) IconDialog(icon?.text("name"), (icon?.get("hue") as? JsonPrimitive)?.intOrNull ?: 210, { icons = false }) { name, hue ->
            icons = false
            change {
                channelDraft(channel) { putJsonObject("icon") { put("name", name); put("hue", hue) } }
                // A picture would hide the icon.
                if (channel.text("imageUrl") != null) picture(id, null)
            }
        }
    }
    SectionLabel("Work")
    if (api.has("channel-parallel-limit-v1")) {
        val now = (channel["parallelLimit"] as? JsonPrimitive)?.intOrNull ?: 2
        PickRow("Agents at work at once", (1..8).map { it to "$it" }, now) { change { channelLimit(id, false, it) } }
    }
    if (api.has("channel-assignment-limit-v1")) {
        val now = (channel["assignmentLimit"] as? JsonPrimitive)?.intOrNull
        PickRow("Tasks handed on by themselves", (listOf(1, 2, 4, 8, 12, 16, 24, 32, 48, 64) + listOfNotNull(now)).distinct().sorted().map { it to "$it" }, now ?: 8, "After this many, the channel waits for you.") { change { channelLimit(id, true, it) } }
    }
    if (api.has("channel-isolation-v1")) toggle("Keep this channel’s work apart", channel["isolated"] == JsonPrimitive(true)) { on -> change { channelDraft(channel) { put("isolated", on) } } }
}

@Composable
internal fun IconDialog(name: String?, start: Int, dismiss: () -> Unit, use: (String, Int) -> Unit) {
    var icon by remember { mutableStateOf(name ?: channelIcons.keys.first()) }
    var hue by remember { mutableIntStateOf(start) }
    GlassDialog("Icon", dismiss, DialogAction("Use") { use(icon, hue) }, DialogAction("Cancel", onClick = dismiss), scrollBody = true) {
        ChannelIconFace(icon, hue, 72.dp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((key, picture) in channelIcons) FilledIconToggleButton(key == icon, { icon = key }) { Icon(picture, key) }
        }
        Text("Color")
        Slider(hue.toFloat(), { hue = it.toInt() }, valueRange = 0f..359f)
    }
}
