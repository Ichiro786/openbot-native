package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.ui.theme.tint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Settings
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.editors.ChoiceChips
import bot.openbot.nativeapp.ui.editors.Hint
import bot.openbot.nativeapp.ui.editors.TextDialog
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** The threads of a channel, with everything that can be done to them. */
@Composable
internal fun ChannelThreads(peer: IntegrationSession, channel: String, revision: Long, open: (ChannelThread) -> Unit) {
    var rows by remember(peer, channel) { mutableStateOf<List<ChannelThread>?>(null) }
    var archived by remember { mutableStateOf(false) }
    var reload by remember { mutableIntStateOf(0) }
    var creating by remember { mutableStateOf(false) }
    var chosen by remember { mutableStateOf<ChannelThread?>(null) }
    var renaming by remember { mutableStateOf<ChannelThread?>(null) }
    var deleting by remember { mutableStateOf<ChannelThread?>(null) }
    val work = rememberWork(peer, channel)
    LaunchedEffect(peer, channel, revision, reload) {
        try { rows = peer.channelThreads(channel) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { rows = rows.orEmpty(); work.problem = integrationError(e) }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), Arrangement.SpaceBetween) {
            Text("Threads", style = MaterialTheme.typography.titleLarge)
            TextButton({ creating = true }) { Text("New thread") }
        }
        ChoiceChips(listOf(false to "Open", true to "Archived"), archived) { archived = it }
        WorkNote(work)
        val shown = rows?.filter { it.archived == archived }
        if (shown == null) SettingsSkeleton(2)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            if (shown?.isEmpty() == true) item { Hint(if (archived) "Nothing archived." else "No threads in this channel yet.") }
            items(shown.orEmpty(), key = { it.id }) { row ->
                SettingRow(row.title, listOfNotNull(if (row.active > 0) "Working" else null, row.preview).joinToString(" · ").ifEmpty { null },
                    if (row.active > 0) Icons.Rounded.PlayCircle else Icons.Rounded.Forum, onClick = { open(row) }) {
                    if (row.unread > 0) Badge { Text("${row.unread}") }
                    Box {
                        IconButton({ chosen = row }) { Icon(Icons.Rounded.MoreVert, "Options for ${row.title}") }
                        DropdownMenu(chosen == row, { chosen = null }) {
                            DropdownMenuItem({ Text("Rename") }, { chosen = null; renaming = row })
                            DropdownMenuItem({ Text(if (row.archived) "Restore" else "Archive") }, { chosen = null; work.run { peer.channelThread(if (row.archived) "restore" else "archive", row.id); reload++ } })
                            DropdownMenuItem({ Text("Delete") }, { chosen = null; deleting = row })
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
    if (creating) TextDialog("New thread", "", "Title", 80, { creating = false }, "Create") { title -> work.run { peer.channelThread("create", null, channel, title); reload++ } }
    renaming?.let { row -> TextDialog("Rename thread", row.title, "Title", 80, { renaming = null }) { title -> work.run { peer.channelThread("rename", row.id, title = title); reload++ } } }
    deleting?.let { row ->
        GlassDialog("Delete ${row.title}?", "Its messages are deleted from the server and can’t be brought back.", { deleting = null },
            DialogAction("Delete", destructive = true) { deleting = null; work.run { peer.channelThread("delete", row.id); reload++ } }, DialogAction("Cancel") { deleting = null })
    }
}

/** What a channel's agents are doing now, and why some of it waits. */
@Composable
internal fun ChannelQueue(peer: IntegrationSession, channel: String, revision: Long, names: Map<String, String>) {
    var rows by remember(peer, channel) { mutableStateOf<List<ChannelWait>?>(null) }
    var reload by remember { mutableIntStateOf(0) }
    val work = rememberWork(peer, channel)
    LaunchedEffect(peer, channel, revision, reload) {
        try { rows = peer.channelWaits(channel) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { rows = rows.orEmpty(); work.problem = integrationError(e) }
    }
    Column(Modifier.fillMaxWidth()) {
        Text("Work in this channel", Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.titleLarge)
        WorkNote(work)
        if (rows == null) SettingsSkeleton(2)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            if (rows?.isEmpty() == true) item { Hint("Nothing is running or waiting.") }
            items(rows.orEmpty(), key = { it.task }) { row ->
                SettingRow(row.agent?.let { names[it] } ?: "Unassigned", "${row.reason}\n${row.instruction.take(160)}",
                    if (row.state == "running") Icons.Rounded.PlayCircle else Icons.Rounded.HourglassEmpty) {
                    val action = if (row.state == "running") "stop" else if (row.state == "paused") "resume" else "cancel"
                    TextButton({ work.run { peer.channelTask(channel, row.task, action); reload++ } }, enabled = !work.busy) { Text(action.replaceFirstChar(Char::uppercase)) }
                }
            }
        }
        Spacer(Modifier.height(12.dp))
    }
}

@Composable
internal fun ChannelContext(peer: IntegrationSession, channel: String) {
    val work = rememberWork(peer, channel)
    var available by remember(peer, channel) { mutableStateOf<Boolean?>(null) }
    var clearing by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(peer, channel) {
        try { available = peer.canCompactChannel(channel) } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        Text("Context", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
        Hint("Every agent here carries what was said in the channel. Compacting shortens it to a summary, and clearing makes all of them start fresh. The messages stay.")
        WorkNote(work)
        done?.let { Hint(it) }
        Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({ work.run { peer.compactChannel(channel); done = "The server is compacting." } }, enabled = !work.busy && available != false) { Text("Compact") }
            OutlinedButton({ clearing = true }, enabled = !work.busy) { Text("Clear context") }
        }
        if (available == false) Hint("There is nothing to compact right now.")
    }
    if (clearing) GlassDialog("Clear context?", "Every agent in this channel starts fresh. The messages stay in the channel.", { clearing = false },
        DialogAction("Clear", destructive = true) { clearing = false; work.run { peer.clearChannelContext(channel); done = "Cleared." } }, DialogAction("Cancel") { clearing = false })
}

@Composable
internal fun ChannelThreadPage(workspace: Workspace, settings: Settings, drafts: CoroutineScope, thread: ChannelThread, members: List<Bot>, close: () -> Unit) {
    val peer by workspace.integrations.collectAsStateWithLifecycle()
    val revision by workspace.integrationRevision.collectAsStateWithLifecycle()
    val session = peer?.takeIf { !it.offline }
    var recent by remember(thread.id) { mutableStateOf<List<Message>?>(null) }
    var earlier by remember(thread.id) { mutableStateOf<List<Message>>(emptyList()) }
    var older by remember(thread.id) { mutableStateOf<String?>(null) }
    var turn by remember(thread.id) { mutableStateOf<String?>(null) }
    var sending by remember(thread.id) { mutableStateOf<List<Message>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    val composer = remember(thread.id) { ComposerState() }
    val scope = rememberCoroutineScope()
    val work = rememberWork(session, thread.id)
    BackHandler(onBack = close)
    LaunchedEffect(session, revision, reload) {
        if (session == null) return@LaunchedEffect
        try {
            val read = session.readChannel(thread.id)
            earlier = (earlier + recent.orEmpty().filter { row -> read.messages.none { it.id == row.id } && read.messages.firstOrNull()?.let { row.at < it.at } == true }).distinctBy { it.id }
            if (recent == null) older = read.older
            recent = read.messages
            turn = read.turn
            sending = sending.filter { row -> read.messages.none { it.isUser && it.text.trim() == row.text.trim() && it.at >= row.at - 60_000 } }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { work.problem = integrationError(e) }
    }
    CompositionLocalProvider(LocalTeam provides session) {
        Surface(Modifier.fillMaxSize().testTag("channel.thread"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.imePadding().navigationBarsPadding()) {
                GlassTopBar(thread.title, close, subtitle = "Channel thread")
                WorkNote(work)
                val messages = remember(recent, earlier, sending) { (earlier + recent.orEmpty()).distinctBy { it.id } + sending }
                val entries = remember(messages) { timeline(messages).asReversed() }
                LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(vertical = 12.dp), reverseLayout = true) {
                    if (recent == null && work.problem == null) item("loading") { SettingsSkeleton(3) }
                    if (recent?.isEmpty() == true && sending.isEmpty()) item("empty") { Hint("No messages yet.") }
                    items(entries, key = { it.key }) { entry ->
                        val message = entry.first
                        val speaker = members.find { it.id == message.from }
                        Bubble(message, workspace, null, "CHANNEL:${thread.id}", speaker?.let { Triple(it.name, it.body, it.tint) }, failed = false, onLong = { row, _ -> composer.replyTo = row },
                            onOpenImage = {}, onDownload = { _, _ -> }, onRetry = {}, onDiscard = {}, highlighted = false,
                            quoted = quotedReply(message, messages, null, members.associate { it.id to it.name }))
                    }
                    older?.let { before -> item("older") {
                        TextButton({ work.run {
                            val page = checkNotNull(session).readChannel(thread.id, before)
                            earlier = (page.messages + earlier).distinctBy { it.id }
                            older = page.older
                        } }, enabled = !work.busy && session != null) { Text("Show earlier messages") }
                    } }
                }
                if (thread.archived) Hint("This thread is archived. Restore it from the list to write here.", Modifier.padding(bottom = 16.dp))
                else Composer(composer, workspace, settings, drafts, singleWorkspace = false, botId = null, roomId = null, threadId = "CHANNEL:${thread.id}", working = turn != null,
                    online = session != null, placeholder = "Message this thread", onSent = {}, referencesOffered = false,
                    stop = { turn?.let { task -> work.run { checkNotNull(session).channelTask(thread.id, task, "stop"); reload++ } } },
                    deliver = { text, files, reply ->
                        val target = session
                        val id = operationId()
                        val row = Message(id, "user", "text", System.currentTimeMillis(), text, null, id, null, null, null, files, buildJsonObject { put("sendId", JsonPrimitive(id)); put("pending", JsonPrimitive(true)) })
                        sending = sending + row
                        scope.launch {
                            try { checkNotNull(target).sendToChannel(thread.id, text, id, files.map { it.path }, reply); reload++ }
                            catch (e: CancellationException) { throw e }
                            catch (e: Exception) { sending = sending - row; composer.insert(text); work.problem = "Not sent. " + (if (target == null) "Reconnect and try again." else integrationError(e)) }
                        }
                    })
            }
        }
    }
}
