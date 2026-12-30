package bot.openbot.nativeapp.ui.editors

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.chat.mediaFile
import bot.openbot.nativeapp.ui.chat.openFile
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** What a mail page asks for one thing at a time, with its answer in words when it fails. */
internal class MailDesk(private val scope: CoroutineScope, private val haptic: (Int) -> Unit) {
    var busy by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    fun act(run: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try { run(); haptic(Haptic.CONFIRM) } catch (e: CancellationException) { throw e }
            catch (e: Exception) { problem = mailProblem(e); haptic(Haptic.REJECT) } finally { busy = false }
        }
    }
    suspend fun <T> read(run: suspend () -> T): T? =
        try { run().also { problem = null } } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = mailProblem(e); null }
}

@Composable
internal fun rememberMailDesk(key: Any?): MailDesk {
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    return remember(key) { MailDesk(scope, haptic) }
}

@Composable
internal fun MailNote(desk: MailDesk) {
    if (desk.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    desk.problem?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.error) }
}

private val roleIcons = mapOf("inbox" to Icons.Rounded.Inbox, "sent" to Icons.Rounded.Send, "drafts" to Icons.Rounded.Drafts, "archive" to Icons.Rounded.Archive, "trash" to Icons.Rounded.Delete, "junk" to Icons.Rounded.Report, "all" to Icons.Rounded.AllInbox, "flagged" to Icons.Rounded.Star)
private val roleOrder = listOf("inbox", "flagged", "drafts", "sent", "archive", "all", "junk", "trash")
internal fun MailFolder.shown() = when (role) { "inbox" -> "Inbox"; "sent" -> "Sent"; "drafts" -> "Drafts"; "archive" -> "Archive"; "trash" -> "Bin"; "junk" -> "Spam"; "all" -> "All mail"; "flagged" -> "Starred"; else -> name }
internal fun mailTarget(account: String, refs: List<MailRef>) = buildJsonObject { put("account", account); put("refs", JsonArray(refs.map { it.json() })) }.toString()
internal fun mailTarget(text: String): Pair<String, List<MailRef>>? = runCatching { Json.parseToJsonElement(text).jsonObject.let { raw -> raw.string("account") to raw.rows("refs").map { MailRef(it.string("folderPath"), it.count("uid")) } } }.getOrNull()

/** The mailbox: accounts, folders, and the list of one folder. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun MailBoxPage(ws: Workspace, peer: IntegrationSession, revision: Long, navigate: (String) -> Unit) {
    val desk = rememberMailDesk(peer)
    var enabled by remember(peer) { mutableStateOf<Boolean?>(null) }
    var all by remember(peer) { mutableStateOf<MailOverview?>(null) }
    val admin by peer.adminChecked.collectAsState()
    LaunchedEffect(peer, revision) {
        if (!peer.can(MAIL)) return@LaunchedEffect
        enabled = desk.read { peer.mailEnabled() } ?: enabled
        if (enabled == true) desk.read { peer.mailOverview() }?.let { all = it }
    }
    if (!peer.can(MAIL)) return Empty("No mail on this server", "Mail came with a later version of OpenBot.")
    if (enabled == false) return Empty("Mail is off", if (admin == false) "An owner or administrator of this server can turn it on." else "Turn it on, then connect a mail account.") {
        if (admin != false) Button({ desk.act { enabled = peer.setMailEnabled(true) } }, enabled = !desk.busy) { Text("Turn mail on") }
        MailNote(desk)
    }
    val box = all ?: return Column { MailNote(desk); if (desk.problem == null) SettingsSkeleton(6) }
    if (box.accounts.isEmpty()) return Empty("No mail account yet", if (admin == false) "An owner or administrator of this server can connect one." else "Connect one, and the server keeps it up to date.") {
        if (admin != false) Button({ navigate(Routes.editors("mail-account")) }) { Text("Connect an account") }
    }
    var account by rememberSaveable { mutableStateOf(box.default ?: box.accounts.first().id) }
    val current = box.accounts.find { it.id == account } ?: box.accounts.first().also { account = it.id }
    val folders = box.folders.filter { it.account == current.id }
    var path by rememberSaveable(account) { mutableStateOf(folders.find { it.role == "inbox" }?.path ?: folders.firstOrNull { it.selectable }?.path.orEmpty()) }
    val folder = folders.find { it.path == path }
    var query by rememberSaveable { mutableStateOf("") }
    var flag by rememberSaveable { mutableStateOf<String?>(null) }
    var tag by rememberSaveable { mutableStateOf<String?>(null) }
    var rows by remember(peer, account, path) { mutableStateOf<List<MailRow>?>(null) }
    var next by remember(peer, account, path) { mutableStateOf<Long?>(null) }
    var unsearchable by remember { mutableStateOf(false) }
    var menu by remember { mutableStateOf(false) }
    var picked by remember(account, path) { mutableStateOf(emptySet<String>()) }
    var sheet by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf<Pair<String, MailFolder?>?>(null) }
    var tagging by remember { mutableStateOf<MailTag?>(null) }
    LaunchedEffect(peer, revision, account, path, query, flag, tag) {
        if (path.isEmpty()) return@LaunchedEffect
        if (query.isNotEmpty()) delay(350)
        desk.read { peer.mailList(account, path, query, null, tag, flag) }?.let { page -> rows = page.rows; next = page.next; unsearchable = page.unsearchable }
    }
    fun change(kind: String, targets: List<MailRow>, body: JsonObjectBuilder.() -> Unit = {}) = desk.act {
        peer.changeMail(kind, account, targets.flatMap { it.refs }.distinct().take(200), body)
        picked = emptySet()
        if (kind in setOf("archive", "trash", "move")) rows = rows?.minus(targets.toSet())
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            FilledTonalButton({ sheet = "folders" }, Modifier.weight(1f)) {
                Icon(roleIcons[folder?.role] ?: Icons.Rounded.Folder, null); Spacer(Modifier.width(8.dp))
                Text(listOfNotNull(folder?.icon, folder?.shown() ?: "Choose a folder").joinToString(" "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                if ((folder?.unread ?: 0) > 0) Text(" · ${folder?.unread}")
            }
            FilledIconButton({ navigate(Routes.editors("mail-write", "new", mailTarget(account, emptyList()))) }) { Icon(Icons.Rounded.Edit, "Write a mail") }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Mail options") }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text("Mark all as read") }, { menu = false; desk.act { peer.changeMail("folder-read", account) { put("path", path) } } }, enabled = folder != null)
                    DropdownMenuItem({ Text("Templates and signatures") }, { menu = false; navigate(Routes.editors("mail-library")) }, enabled = peer.can("email-templates-v1"))
                    DropdownMenuItem({ Text("Sorting by sender") }, { menu = false; navigate(Routes.editors("mail-rules")) })
                    if (admin != false) DropdownMenuItem({ Text("Mail accounts") }, { menu = false; navigate(Routes.editors("mail-accounts")) })
                }
            }
        }
        if (box.accounts.size > 1) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
            box.accounts.forEach { row -> FilterChip(row.id == account, { account = row.id }, { Text(row.address) }, leadingIcon = { Dot(row.hue) }) }
        }
        OutlinedTextField(query, { query = it.take(200) }, Modifier.fillMaxWidth().padding(horizontal = 12.dp), placeholder = { Text("Search this folder") }, singleLine = true, leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Rounded.Close, "Clear") } }, shape = RoundedCornerShape(28.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(8.dp)) {
            FilterChip(flag == "unread", { flag = if (flag == "unread") null else "unread" }, { Text("Unread") })
            FilterChip(flag == "starred", { flag = if (flag == "starred") null else "starred" }, { Text("Starred") })
            box.tags.forEach { row -> FilterChip(tag == row.id, { tag = if (tag == row.id) null else row.id }, { Text(row.name) }, leadingIcon = { Dot(row.hue) }) }
        }
        current.error?.let { Text(mailErrors[it] ?: "This account can’t connect.", Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.error) }
        box.sync[account]?.takeIf { (loaded, total) -> loaded < total }?.let { (loaded, total) -> Hint("Still loading older mail: $loaded of $total.") }
        if (unsearchable && query.isNotBlank()) Hint("This mail server can’t search, so only mail that is already loaded shows.")
        MailNote(desk)
        if (picked.isNotEmpty()) MailBar(desk.busy, rows.orEmpty().filter { it.id in picked }, folders, box.tags, { picked = emptySet() }, ::change)
        val shown = rows
        if (shown == null) { if (desk.problem == null) SettingsSkeleton(6); return@Column }
        LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) {
            if (shown.isEmpty()) item { Empty(if (query.isBlank() && flag == null && tag == null) "Nothing in here" else "Nothing matches", "", Modifier.fillMaxWidth()) }
            items(shown, key = { it.id }) { row ->
                val chosen = row.id in picked
                Row(Modifier.fillMaxWidth().background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent).combinedClickable(onLongClickLabel = "Select", onLongClick = { picked = picked + row.id }) {
                    if (picked.isNotEmpty()) picked = if (chosen) picked - row.id else picked + row.id
                    else navigate(Routes.editors("mail-thread", row.subject.take(120), mailTarget(account, row.refs)))
                }.padding(horizontal = 16.dp, vertical = 10.dp), Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(if (row.unread) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHighest), Alignment.Center) {
                        Text(row.from.shown.take(1).uppercase(), color = if (row.unread) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Column(Modifier.weight(1f)) {
                        Row {
                            Text(row.from.shown + if (row.count > 1) " (${row.count})" else "", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (row.unread) FontWeight.Bold else null, style = MaterialTheme.typography.titleSmall)
                            Text(whenText(row.at), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(row.subject.ifBlank { "No subject" }, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (row.unread) FontWeight.SemiBold else null, style = MaterialTheme.typography.bodyMedium)
                        Text(row.preview, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        val tags = box.tags.filter { it.id in row.tags }
                        if (tags.isNotEmpty() || row.files || row.starred) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                            if (row.starred) Icon(Icons.Rounded.Star, "Starred", Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
                            if (row.files) Icon(Icons.Rounded.AttachFile, "Has files", Modifier.size(16.dp))
                            tags.forEach { Dot(it.hue); Text(it.name, style = MaterialTheme.typography.labelSmall) }
                        }
                    }
                }
            }
            next?.let { before -> item { TextButton({ desk.act { val page = peer.mailList(account, path, query, before, tag, flag); rows = (rows.orEmpty() + page.rows).distinctBy { it.id }; next = page.next } }, Modifier.fillMaxWidth(), enabled = !desk.busy) { Text("Show more") } } }
        }
    }
    if (sheet == "folders") GlassSheet({ sheet = null }, tag = "mail.folders") { shut ->
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text("Folders", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
            folders.sortedBy { row -> roleOrder.indexOf(row.role).let { if (it < 0) 99 else it } }.forEach { row ->
                var options by remember(row.path) { mutableStateOf(false) }
                SettingRow(listOfNotNull(row.icon, row.shown()).joinToString(" "), if (row.unread > 0) "${row.unread} unread of ${row.total}" else "${row.total}", roleIcons[row.role] ?: Icons.Rounded.Folder, onClick = { if (row.selectable) shut.close { path = row.path } }) {
                    Box {
                        IconButton({ options = true }) { Icon(Icons.Rounded.MoreVert, "Options for ${row.shown()}") }
                        DropdownMenu(options, { options = false }) {
                            DropdownMenuItem({ Text("New folder in it") }, { options = false; naming = "create" to row })
                            if (row.role == null) DropdownMenuItem({ Text("Rename") }, { options = false; naming = "rename" to row })
                            DropdownMenuItem({ Text("Choose an icon") }, { options = false; naming = "icon" to row })
                            if (row.role == null) DropdownMenuItem({ Text("Delete") }, { options = false; naming = "delete" to row })
                        }
                    }
                }
            }
            SettingRow("New folder", icon = Icons.Rounded.CreateNewFolder, onClick = { naming = "create" to null })
            SectionLabel("Tags")
            box.tags.forEach { row -> SettingRow(row.name, "Name and colour", onClick = { tagging = row }, leading = { Dot(row.hue) }) }
            SettingRow("New tag", icon = Icons.Rounded.Add, onClick = { tagging = MailTag("", "", 210) })
            MailNote(desk)
        }
    }
    naming?.let { (kind, row) ->
        when (kind) {
            "create" -> TextDialog(if (row == null) "New folder" else "New folder in ${row.shown()}", "", "Name", 200, { naming = null }) { name -> desk.act { peer.changeMail("folder-create", account) { put("parentPath", row?.path); put("name", name) } } }
            "rename" -> TextDialog("Rename folder", row?.name.orEmpty(), "Name", 200, { naming = null }) { name -> desk.act { peer.changeMail("folder-rename", account) { put("path", row?.path); put("name", name) } } }
            "delete" -> AskDialog("Delete ${row?.shown()}?", "The mail in it is deleted with it, also at the mail provider.", "Delete", { naming = null }) { desk.act { peer.changeMail("folder-delete", account) { put("path", row?.path) }; if (path == row?.path) path = folders.find { it.role == "inbox" }?.path.orEmpty() } }
            "icon" -> TextDialog("Icon of ${row?.shown()}", row?.icon.orEmpty(), "One emoji", 32, { naming = null }, blank = true, note = "Leave it empty for the normal icon.") { icon -> desk.act { peer.changeMail("folder-icon", account) { put("path", row?.path); put("icon", icon.ifBlank { null }) } } }
        }
    }
    tagging?.let { row -> TagDialog(row, { tagging = null }, { desk.act { peer.changeMail("tag-delete") { put("tagId", row.id) }; if (tag == row.id) tag = null } }) { name, hue ->
        desk.act { if (row.id.isEmpty()) peer.changeMail("tag-create") { put("name", name); put("hue", hue) } else peer.changeMail("tag-update") { put("tagId", row.id); put("name", name); put("hue", hue) } }
    } }
}

@Composable
internal fun Dot(hue: Int) = Box(Modifier.size(10.dp).background(Color.hsl(hue.coerceIn(0, 359).toFloat(), .65f, .5f), CircleShape))

@Composable
private fun TagDialog(row: MailTag, dismiss: () -> Unit, delete: () -> Unit, save: (String, Int) -> Unit) {
    var name by remember { mutableStateOf(row.name) }
    var hue by remember { mutableIntStateOf(row.hue) }
    GlassDialog(if (row.id.isEmpty()) "New tag" else "Tag", dismiss, DialogAction("Save", enabled = name.isNotBlank() && name.trim().length <= 40) { dismiss(); save(name.trim(), hue) }, DialogAction("Cancel", onClick = dismiss), scrollBody = true) {
        OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, shape = RoundedCornerShape(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) { Dot(hue); Slider(hue.toFloat(), { hue = it.toInt() }, Modifier.weight(1f).padding(start = 12.dp), valueRange = 0f..359f) }
        if (row.id.isNotEmpty()) TextButton({ dismiss(); delete() }) { Text("Delete this tag", color = MaterialTheme.colorScheme.error) }
    }
}

/** What can be done with one or several mails. */
@Composable
private fun MailBar(busy: Boolean, rows: List<MailRow>, folders: List<MailFolder>, tags: List<MailTag>, clear: () -> Unit, change: (String, List<MailRow>, JsonObjectBuilder.() -> Unit) -> Unit) {
    var menu by remember { mutableStateOf<String?>(null) }
    var trash by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(clear) { Icon(Icons.Rounded.Close, "Stop selecting") }
        Text("${rows.size}", style = MaterialTheme.typography.titleMedium)
        IconButton({ change("archive", rows) {} }, enabled = !busy) { Icon(Icons.Rounded.Archive, "Archive") }
        IconButton({ trash = true }, enabled = !busy) { Icon(Icons.Rounded.Delete, "Move to bin") }
        val unread = rows.any { it.unread }
        IconButton({ change("flags", rows) { put("seen", unread) } }, enabled = !busy) { Icon(if (unread) Icons.Rounded.MarkEmailRead else Icons.Rounded.MarkEmailUnread, if (unread) "Mark as read" else "Mark as unread") }
        val plain = rows.any { !it.starred }
        IconButton({ change("flags", rows) { put("flagged", plain) } }, enabled = !busy) { Icon(if (plain) Icons.Rounded.Star else Icons.Rounded.StarOutline, if (plain) "Star" else "Remove star") }
        Box {
            IconButton({ menu = "move" }, enabled = !busy) { Icon(Icons.Rounded.DriveFileMove, "Move to a folder") }
            DropdownMenu(menu == "move", { menu = null }) { folders.filter { it.selectable && it.role !in setOf("all", "flagged", "drafts") }.forEach { row -> DropdownMenuItem({ Text(row.shown()) }, { menu = null; change("move", rows) { put("to", row.path) } }) } }
        }
        if (tags.isNotEmpty()) Box {
            IconButton({ menu = "tag" }, enabled = !busy) { Icon(Icons.Rounded.Label, "Tags") }
            DropdownMenu(menu == "tag", { menu = null }) { tags.forEach { tag ->
                val on = rows.all { tag.id in it.tags }
                DropdownMenuItem({ Text(tag.name) }, { menu = null; change("tags", rows) { putJsonArray("add") { if (!on) add(tag.id) }; putJsonArray("remove") { if (on) add(tag.id) } } }, leadingIcon = { Dot(tag.hue) }, trailingIcon = { if (on) Icon(Icons.Rounded.Check, "On") })
            } }
        }
    }
    if (trash) AskDialog("Move to the bin?", if (rows.size == 1) "The whole conversation goes there." else "${rows.size} conversations go there.", "Move", { trash = false }) { change("trash", rows) {} }
}

/** One conversation, newest mail last. */
@Composable
internal fun MailThreadPage(ws: Workspace, peer: IntegrationSession, target: String, revision: Long, back: () -> Unit, navigate: (String) -> Unit) {
    val (account, refs) = remember(target) { mailTarget(target) } ?: return Empty("Nothing to show", "Open the mail from the list again.")
    val desk = rememberMailDesk(peer)
    var messages by remember(peer, target) { mutableStateOf<List<MailMessage>?>(null) }
    var box by remember(peer) { mutableStateOf<MailOverview?>(null) }
    var trash by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf(false) }
    LaunchedEffect(peer, target) {
        box = desk.read { peer.mailOverview() }
        val read = desk.read { peer.mailThread(account, refs) } ?: return@LaunchedEffect
        messages = read
        if (read.any { it.unread }) try { peer.changeMail("flags", account, read.map { it.ref }) { put("seen", true) } } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
    val shown = messages ?: return Column { MailNote(desk); if (desk.problem == null) SettingsSkeleton(5) }
    fun gone(kind: String, body: JsonObjectBuilder.() -> Unit = {}) = desk.act { peer.changeMail(kind, account, shown.map { it.ref }, body); back() }
    Column(Modifier.fillMaxSize()) {
        MailNote(desk)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp)) {
            IconButton({ gone("archive") }, enabled = !desk.busy) { Icon(Icons.Rounded.Archive, "Archive") }
            IconButton({ trash = true }, enabled = !desk.busy) { Icon(Icons.Rounded.Delete, "Move to bin") }
            IconButton({ gone("flags") { put("seen", false) } }, enabled = !desk.busy) { Icon(Icons.Rounded.MarkEmailUnread, "Mark as unread") }
            val starred = shown.any { it.starred }
            IconButton({ desk.act { peer.changeMail("flags", account, shown.map { it.ref }) { put("flagged", !starred) }; messages = shown.map { it.copy(starred = !starred) } } }, enabled = !desk.busy) { Icon(if (starred) Icons.Rounded.Star else Icons.Rounded.StarOutline, if (starred) "Remove star" else "Star") }
            Box {
                IconButton({ moving = true }, enabled = !desk.busy && box != null) { Icon(Icons.Rounded.DriveFileMove, "Move to a folder") }
                DropdownMenu(moving, { moving = false }) { box?.folders.orEmpty().filter { it.account == account && it.selectable && it.role !in setOf("all", "flagged", "drafts") }.forEach { row -> DropdownMenuItem({ Text(row.shown()) }, { moving = false; gone("move") { put("to", row.path) } }) } }
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp), Arrangement.spacedBy(12.dp)) {
            shown.forEachIndexed { index, row -> key(row.ref) { MailCard(peer, account, row, index == shown.lastIndex, desk) { mode -> navigate(Routes.editors("mail-write", mode, mailTarget(account, if (mode == "forward" || mode == "draft") listOf(row.ref) else refs))) } } }
            Spacer(Modifier.height(8.dp))
        }
        if (shown.none { it.draft }) Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.spacedBy(8.dp)) {
            Button({ navigate(Routes.editors("mail-write", "reply", mailTarget(account, refs))) }, Modifier.weight(1f)) { Text("Reply") }
            val owner = box?.accounts?.find { it.id == account }
            if (owner != null && mailReply(owner, shown, true).cc.isNotEmpty()) FilledTonalButton({ navigate(Routes.editors("mail-write", "all", mailTarget(account, refs))) }, Modifier.weight(1f)) { Text("Reply to all") }
        }
    }
    if (trash) AskDialog("Move to the bin?", "The whole conversation goes there.", "Move", { trash = false }) { gone("trash") }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MailCard(peer: IntegrationSession, account: String, row: MailMessage, last: Boolean, desk: MailDesk, write: (String) -> Unit) {
    val context = LocalContext.current
    var open by rememberSaveable(row.ref.uid) { mutableStateOf(last || row.unread) }
    var people by remember { mutableStateOf(false) }
    Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(14.dp), Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).combinedClickable { open = !open }, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(if (row.draft) "Draft" else row.from.shown, style = MaterialTheme.typography.titleSmall, color = if (row.draft) MaterialTheme.colorScheme.error else Color.Unspecified)
                    if (!open) Text(row.text.replace('\n', ' ').take(120), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                }
                Text(whenText(row.at), style = MaterialTheme.typography.labelSmall)
            }
            if (!open) return@Column
            TextButton({ people = !people }) { Text(if (people) "Hide details" else "To ${row.to.joinToString { it.shown }.take(60).ifBlank { "nobody" }}") }
            if (people) SelectionContainer { Text(listOfNotNull("From: ${row.from.name} <${row.from.address}>", "To: ${row.to.joinToString { it.address }}", row.cc.takeIf { it.isNotEmpty() }?.let { "Cc: ${it.joinToString { p -> p.address }}" }, row.bcc.takeIf { it.isNotEmpty() }?.let { "Bcc: ${it.joinToString { p -> p.address }}" }, moment(row.at)).joinToString("\n"), style = MaterialTheme.typography.bodySmall) }
            if (row.html != null) MailHtml(peer, account, row) else SelectionContainer { Text(row.text.ifBlank { "This mail is empty." }) }
            if (row.cut) Hint("This mail is very long, so only its start shows.")
            row.files.forEach { file ->
                SettingRow(file.name.ifBlank { "File" }, bytes(file.size), Icons.Rounded.AttachFile, onClick = file.part?.let { part -> {
                    desk.act {
                        val copy = mediaFile(context, "mail-${account}-${row.ref.folder}-${row.ref.uid}-$part", file.name)
                        if (copy.length() == 0L) { val data = peer.mailPart(account, row.ref, part); withContext(Dispatchers.IO) { copy.parentFile?.mkdirs(); copy.writeBytes(data) } }
                        if (!openFile(context, copy, file.type, false)) throw RpcFailure.Http(400, "No app on this phone opens this kind of file. Save it instead.")
                    }
                } })
                file.part?.let { part -> SaveDocument(file.name.ifBlank { "File" }, "Save") { peer.mailPart(account, row.ref, part) } }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (row.draft) FilledTonalButton({ write("draft") }) { Text("Go on writing") } else TextButton({ write("forward") }) { Text("Forward") }
            }
        }
    }
}

/** A formatted mail. It runs no script, sends no form, and fetches nothing from the web until the person asks for its pictures. */
@SuppressLint("ClickableViewAccessibility")
@Composable
private fun MailHtml(peer: IntegrationSession, account: String, row: MailMessage) {
    var plain by remember(row.ref) { mutableStateOf(false) }
    var remote by remember(row.ref) { mutableStateOf(false) }
    var leaving by remember { mutableStateOf<Uri?>(null) }
    val context = LocalContext.current
    val source = row.html.orEmpty()
    var page by remember(row.ref) { mutableStateOf(source) }
    LaunchedEffect(peer, row.ref) {
        // Pictures that came inside the mail are put into the page itself.
        var filled = source
        for (item in row.inline.take(50)) if (item.cid in filled) {
            val data = try { peer.mailPart(account, row.ref, item.part) } catch (e: CancellationException) { throw e } catch (_: Exception) { continue }
            if (data.size > 5 * 1024 * 1024) continue
            filled = filled.replace("cid:${item.cid}", "data:image/png;base64," + java.util.Base64.getEncoder().encodeToString(data))
        }
        page = filled
    }
    if (plain) SelectionContainer { Text(row.text) }
    else key(remote, page) {
        AndroidView({ viewer ->
            WebView(viewer).apply {
                layoutParams = android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT)
                settings.apply {
                    javaScriptEnabled = false; domStorageEnabled = false; allowFileAccess = false; allowContentAccess = false
                    blockNetworkLoads = !remote; useWideViewPort = true; loadWithOverviewMode = true; builtInZoomControls = true; displayZoomControls = false
                }
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean { leaving = request.url; return true }
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        if (request.url.scheme == "data" || remote && !request.isForMainFrame && request.method == "GET" && request.url.scheme == "https") null
                        else WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0)))
                }
                loadDataWithBaseURL(null, "<meta name=viewport content='width=device-width'><meta name=referrer content=no-referrer><style>body{margin:8px;overflow-wrap:break-word}img{max-width:100%;height:auto}</style>$page", "text/html", "utf-8", null)
            }
        }, Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)), onRelease = { it.stopLoading(); it.destroy() })
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!plain && !remote && Regex("(?i)src\\s*=\\s*[\"']?https:|url\\(").containsMatchIn(source)) TextButton({ remote = true }) { Text("Show pictures") }
        TextButton({ plain = !plain }) { Text(if (plain) "Show as sent" else "Text only") }
    }
    leaving?.let { link ->
        AskDialog("Open this link?", link.toString().take(500), "Open", { leaving = null }, destructive = false) {
            if (link.scheme in setOf("http", "https", "mailto", "tel")) runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, link)) }
        }
    }
}
