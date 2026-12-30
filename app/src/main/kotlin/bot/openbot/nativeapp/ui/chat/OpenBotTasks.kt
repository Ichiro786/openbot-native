package bot.openbot.nativeapp.ui.chat

import bot.openbot.nativeapp.ui.theme.tint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Settings
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.Message
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.editors.ChoiceChips
import bot.openbot.nativeapp.ui.editors.Hint
import bot.openbot.nativeapp.ui.editors.TextDialog
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** Everything that an agent does beside its main chat: running, finished and archived threads. */
@Composable
internal fun ThreadsSheet(peer: IntegrationSession?, agent: String, name: String, dismiss: () -> Unit, open: (AgentTask) -> Unit) {
    GlassSheet(dismiss, tag = "tasks") {
        Text("Threads", Modifier.padding(horizontal = 24.dp, vertical = 4.dp), style = MaterialTheme.typography.titleLarge)
        if (peer == null || "agent-tasks-v1" in peer.absent) {
            SettingRow(if (peer == null) "Reconnect to load threads" else "This server has no threads")
            return@GlassSheet
        }
        val events by peer.taskRevision.collectAsStateWithLifecycle()
        var archived by remember { mutableStateOf(false) }
        var reload by remember { mutableIntStateOf(0) }
        var tasks by remember { mutableStateOf<List<AgentTask>?>(null) }
        var unread by remember { mutableStateOf<Map<String, UnreadThread>>(emptyMap()) }
        var old by remember { mutableStateOf<List<AgentTask>?>(null) }
        var next by remember { mutableStateOf<JsonObject?>(null) }
        var draft by remember { mutableStateOf("") }
        var model by remember { mutableStateOf<ModelChoice?>(null) }
        var picking by remember { mutableStateOf(false) }
        val clientId = remember(draft, model) { operationId() }
        val work = rememberWork(peer, agent)
        LaunchedEffect(events, reload) {
            try {
                tasks = peer.tasks(agent)
                unread = peer.unreadThreads(agent)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { if (tasks == null) tasks = emptyList(); work.problem = integrationError(e) }
        }
        LaunchedEffect(archived, reload) {
            if (archived && peer.can("agent-archived-threads-v1")) try {
                val page = peer.archivedThreads(agent)
                old = page.tasks
                next = page.next
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { old = old.orEmpty(); work.problem = integrationError(e) }
        }
        ChoiceChips(listOf(false to "Open", true to "Archived"), archived) { archived = it }
        WorkNote(work)
        val rows = if (!archived) tasks?.filter { !it.closed } else if (peer.can("agent-archived-threads-v1")) old else tasks?.filter { it.closed }
        if (rows == null) SettingsSkeleton(2)
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            if (rows?.isEmpty() == true) item { Hint(if (archived) "Nothing archived yet." else "A thread is a separate conversation with $name. Start one below, and the main chat stays free.") }
            items(rows.orEmpty(), key = { it.id }) { task ->
                ThreadRow(task, unread[task.id]?.count ?: 0) { open(task) }
            }
            if (archived && next != null) item {
                TextButton({ work.run { val page = peer.archivedThreads(agent, next); old = old.orEmpty() + page.tasks; next = page.next } }, enabled = !work.busy) { Text("Show older") }
            }
            val finished = tasks.orEmpty().filter { !it.busy && !it.closed && it.outcome != null }
            if (!archived && finished.size > 1) item {
                TextButton({ work.run { peer.archiveThreads(agent, finished.map { it.id }); reload++ } }, enabled = !work.busy, modifier = Modifier.padding(horizontal = 12.dp)) {
                    Text("Archive ${finished.size} finished threads")
                }
            }
        }
        if (!archived) {
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("thread.new"), enabled = !work.busy,
                placeholder = { Text("Start a new thread") }, maxLines = 5, shape = RoundedCornerShape(24.dp), trailingIcon = {
                    IconButton({ work.run {
                        val id = peer.sendTask(agent, null, draft.trim(), clientId, model = model)
                        draft = ""
                        val started = peer.tasks(agent)
                        tasks = started
                        started.find { it.id == id }?.let(open)
                    } }, enabled = !work.busy && draft.isNotBlank()) { Icon(Icons.AutoMirrored.Rounded.Send, "Start thread") }
                })
            if (peer.can("thread-models-v1")) TextButton({ picking = !picking }, Modifier.padding(horizontal = 12.dp)) { Text(model?.let { "Model: ${it.model}" } ?: "Model: same as the agent") }
            if (picking) ModelChips(peer, model) { model = it; picking = false }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun ThreadRow(task: AgentTask, unread: Int, agentName: String? = null, open: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    SettingRow(task.title.ifBlank { "New thread" }, listOfNotNull(agentName, task.status, if (task.waiting > 0) "${task.waiting} waiting" else null).joinToString(" · "), when {
        task.hold != null -> Icons.Rounded.HourglassEmpty
        task.busy -> Icons.Rounded.PlayCircle
        task.closed -> Icons.Rounded.Archive
        task.outcome == "failed" -> Icons.Rounded.ErrorOutline
        task.outcome == "completed" -> Icons.Rounded.CheckCircle
        else -> Icons.Rounded.Forum
    }, onClick = open, modifier = Modifier.testTag("thread.row")) {
        if (unread > 0) Text("$unread", Modifier.background(scheme.primary, CircleShape).padding(horizontal = 8.dp, vertical = 2.dp), color = scheme.onPrimary,
            style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
    }
}

/** Every model that this server offers, or the agent's own. */
@Composable
internal fun ModelChips(peer: IntegrationSession, current: ModelChoice?, pick: (ModelChoice?) -> Unit) {
    var models by remember(peer) { mutableStateOf<List<ModelChoice>?>(null) }
    var failure by remember(peer) { mutableStateOf<String?>(null) }
    LaunchedEffect(peer) {
        try {
            val fixed = if ("agent-model-fixed-effort-v1" in peer.offered) runCatching { peer.callFor(Route("POST", "/v1/agent-model-fixed-effort/list"), emptyBody, 30_000, "agent-model-fixed-effort-v1").obj().fixedEffort() }.getOrDefault(emptySet()) else emptySet()
            models = peer.call(Route("GET", "/v1/agents/models")).rows().filterNot { it.text("listing") == "kept" }.mapNotNull { runCatching { modelChoice(it).withoutEffortIn(fixed) }.getOrNull() }.distinctBy { it.provider to it.model }
        }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure = integrationError(e) }
    }
    failure?.let { Hint(it) }
    val list = models ?: return if (failure == null) SettingsSkeleton(1) else Unit
    var effort by remember(current) { mutableStateOf(current?.effort) }
    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
        ChoiceChips(listOf<Pair<ModelChoice?, String>>(null to "Same as the agent") + list.map { it.copy(effort = null) to it.model }, current?.copy(effort = null, levels = list.find { m -> m.provider == current.provider && m.model == current.model }?.levels.orEmpty())) { choice ->
            pick(choice?.copy(effort = null))
        }
        val levels = list.find { it.provider == current?.provider && it.model == current.model }?.levels.orEmpty()
        if (current != null && levels.isNotEmpty()) {
            SectionLabel("Thinking")
            ChoiceChips(levels.map { it to it.replaceFirstChar(Char::uppercase) }, effort) { level -> effort = level; pick(current.copy(effort = level, levels = levels)) }
        }
    }
}

/** One thread as a chat of its own, over the main chat. */
@Composable
internal fun ThreadPage(workspace: Workspace, settings: Settings, drafts: CoroutineScope, bot: Bot, start: AgentTask, close: () -> Unit, open: (AgentTask) -> Unit) {
    val peer by workspace.integrations.collectAsStateWithLifecycle()
    val session = peer?.takeIf { !it.offline }
    val snackbar = LocalSnackbar.current
    @Suppress("DEPRECATION") val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val events by (session?.taskRevision ?: remember { kotlinx.coroutines.flow.MutableStateFlow(0L) }).collectAsStateWithLifecycle()
    val written by (session?.turns?.threadText ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyMap()) }).collectAsStateWithLifecycle()
    var task by remember(start.id) { mutableStateOf(start) }
    var recent by remember(start.id) { mutableStateOf<List<Message>?>(null) }
    var earlier by remember(start.id) { mutableStateOf<List<Message>>(emptyList()) }
    var older by remember(start.id) { mutableStateOf<String?>(null) }
    var sending by remember(start.id) { mutableStateOf<List<Message>>(emptyList()) }
    var reload by remember { mutableIntStateOf(0) }
    val work = rememberWork(session, start.id)
    val composer = remember(start.id) { ComposerState() }
    var menu by remember { mutableStateOf(false) }
    var dialog by remember { mutableStateOf<String?>(null) }
    var held by remember { mutableStateOf<Message?>(null) }
    var deleting by remember { mutableStateOf<Message?>(null) }
    BackHandler { if (dialog != null) dialog = null else close() }
    LaunchedEffect(session, start.id, events, reload) {
        if (session == null) return@LaunchedEffect
        try {
            val read = session.readThread(bot.id, start.id)
            // Rows that left the newest page while it moved on stay on screen.
            val kept = recent.orEmpty().filter { row -> read.messages.none { it.id == row.id } && read.messages.firstOrNull()?.let { row.at < it.at } == true }
            earlier = (earlier + kept).distinctBy { it.id }
            if (recent == null) older = read.older
            recent = read.messages
            sending = sending.filter { row -> read.messages.none { it.sendId == row.sendId } }
            session.tasks(bot.id).find { it.id == start.id }?.let { task = it }
            read.messages.lastOrNull { !it.isUser && it.kind == "text" }?.let { session.markThreadRead(bot.id, start.id, it.id) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { work.problem = integrationError(e) }
    }
    CompositionLocalProvider(LocalTeam provides session) {
        Surface(Modifier.fillMaxSize().testTag("thread.page"), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.imePadding().navigationBarsPadding()) {
                GlassTopBar(task.title.ifBlank { "Thread" }, close, subtitle = "${bot.name} · ${task.status}") {
                    if (session != null) Box {
                        IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Thread options") }
                        DropdownMenu(menu, { menu = false }) {
                            listOfNotNull(("Rename" to "rename").takeIf { session.can("agent-threads-v1") }, ("Model" to "model").takeIf { session.can("thread-models-v1") },
                                ("Ask on the side" to "side").takeIf { session.can("side-question-v1") }, ("Context" to "context").takeIf { session.can("context-compact-v1") },
                                ("Delete" to "delete").takeIf { session.can("agent-threads-v1") }).forEach { (label, key) -> DropdownMenuItem({ Text(label) }, { menu = false; dialog = key }) }
                            DropdownMenuItem({ Text(if (task.closed) "Reopen" else "Archive") }, {
                                menu = false
                                work.run { session.changeTask(bot.id, task.id, if (task.closed) "reopen" else "close"); if (task.closed) reload++ else close() }
                            }, enabled = !task.busy)
                        }
                    }
                }
                WorkNote(work)
                val live = written[start.id]
                val messages = remember(recent, earlier, sending, live) {
                    (earlier + recent.orEmpty()).distinctBy { it.id }.filterNot { it.id == live?.first } + sending
                }
                val hidden = hiddenWork()
                val entries = remember(messages, hidden) { timeline(messages.visible(hidden)).asReversed() }
                val gallery = remember(messages) { messages.flatMap { it.attachments }.filter { it.kind == "openbot" && mediaKind(it.name, it.mime) in setOf(MediaKind.IMAGE, MediaKind.VIDEO) } }
                CompositionLocalProvider(LocalGallery provides gallery) {
                    LazyColumn(Modifier.fillMaxWidth().weight(1f), rememberLazyListState(), PaddingValues(vertical = 12.dp), reverseLayout = true) {
                        if (task.state == "running") item("live") { LiveBubble(live?.second, bot.body, bot.tint) }
                        if (recent == null && work.problem == null) item("loading") { SettingsSkeleton(3) }
                        items(entries, key = { it.key }) { entry ->
                            val message = entry.first
                            when {
                                entry is Entry.Steps -> StepsChip(entry.steps, running = entry.steps.any { it.tool?.text("status") == "running" })
                                message.card != null -> CardView(message, workspace, bot.id, bot.threadId) {}
                                else -> Bubble(message, workspace, bot.id, bot.threadId, null, failed = false, onLong = { row, _ -> held = row }, onOpenImage = {},
                                    onDownload = { _, _ -> }, onRetry = {}, onDiscard = {}, highlighted = false, quoted = quotedReply(message, messages, bot.name))
                            }
                        }
                        older?.let { before ->
                            item("older") {
                                TextButton({ work.run {
                                    val page = checkNotNull(session).readOlder(bot.id, start.id, before)
                                    earlier = (page.messages + earlier).distinctBy { it.id }
                                    older = page.older
                                } }, enabled = !work.busy && session?.can("agent-thread-pages-v1") == true) { Text("Show earlier messages") }
                            }
                        }
                    }
                }
                if (task.closed) Row(Modifier.fillMaxWidth().padding(16.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                    Text("This thread is archived.", style = MaterialTheme.typography.bodyMedium)
                    FilledTonalButton({ work.run { checkNotNull(session).changeTask(bot.id, task.id, "reopen"); reload++ } }, enabled = session != null && !work.busy) { Text("Reopen") }
                } else Composer(composer, workspace, settings, drafts, singleWorkspace = false, botId = null, roomId = null, threadId = "${bot.threadId}#${start.id}",
                    working = task.busy, online = session != null, placeholder = "Message this thread", onSent = {}, referencesOffered = false,
                    stop = { session?.let { live -> work.run { live.changeTask(bot.id, task.id, "stop") } } },
                    deliver = { text, files, reply ->
                        val target = session
                        val id = operationId()
                        val row = Message(id, "user", "text", System.currentTimeMillis(), text, null, id, null, null, null, files,
                            kotlinx.serialization.json.buildJsonObject { put("sendId", kotlinx.serialization.json.JsonPrimitive(id)); put("pending", kotlinx.serialization.json.JsonPrimitive(true)) })
                        sending = sending + row
                        scope.launch {
                            try {
                                checkNotNull(target).sendTask(bot.id, start.id, text, id, files.map { it.path }, reply = reply)
                                reload++
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) {
                                // Give the words back instead of losing them.
                                sending = sending - row
                                composer.insert(text)
                                work.problem = "Not sent. " + (if (target == null) "Reconnect and try again." else integrationError(e))
                            }
                        }
                    })
            }
        }
        held?.let { message ->
            GlassSheet({ held = null }, tag = "thread.message") { sheet ->
                val text = splitAttachments(message.text).text
                SettingRow("Copy", icon = Icons.Rounded.ContentCopy, onClick = { sheet.close { clipboard.setText(AnnotatedString(text)); scope.launch { snackbar.showSnackbar("Copied") } } })
                if (session?.can("agent-thread-replies-v1") == true && !task.closed) SettingRow("Reply", icon = Icons.Rounded.Reply, onClick = { sheet.close { composer.replyTo = message } })
                if (session?.can("message-delete-v1") == true) SettingRow("Delete", "From the server, for everyone", Icons.Rounded.Delete, onClick = { sheet.close { deleting = message } })
                if (session?.can("agent-thread-branches-v1") == true) SettingRow("New thread from here", "It knows everything up to this message", Icons.Rounded.CallSplit, onClick = {
                    sheet.close { work.run {
                        val id = session.branchFrom(bot.id, start.id, message.id)
                        session.tasks(bot.id).find { it.id == id }?.let(open)
                    } }
                })
            }
        }
        deleting?.let { message ->
            GlassDialog("Delete this message?", "It is deleted from the server and can’t be brought back.", { deleting = null }, DialogAction("Delete", destructive = true) {
                deleting = null
                work.run {
                    checkNotNull(session).deleteMessage(bot.id, null, message.id, task.id)
                    earlier = earlier.filterNot { it.id == message.id }
                    recent = recent?.filterNot { it.id == message.id }
                    reload++
                }
            }, DialogAction("Cancel") { deleting = null })
        }
        when (dialog) {
            "rename" -> TextDialog("Rename thread", task.title, "Title", 120, { dialog = null }) { title -> work.run { checkNotNull(session).renameThread(bot.id, task.id, title); task = task.copy(title = title) } }
            "delete" -> GlassDialog("Delete this thread?", "Its messages are deleted from the server and can’t be brought back.", { dialog = null },
                DialogAction("Delete", destructive = true) { dialog = null; work.run { checkNotNull(session).deleteThread(bot.id, task.id); close() } }, DialogAction("Cancel") { dialog = null })
            "model" -> GlassSheet({ dialog = null }, tag = "thread.model") {
                Text("Model for this thread", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
                Hint("It applies from the next message.")
                session?.let { live -> ModelChips(live, task.model) { choice -> work.run { live.setThreadModel(bot.id, task.id, choice); task = task.copy(model = choice) } } }
                WorkNote(work)
                Spacer(Modifier.height(12.dp))
            }
            "side" -> GlassSheet({ dialog = null }, tag = "thread.side") { session?.let { SideQuestions(it, bot.id, bot.name, task.id) } }
            "context" -> GlassSheet({ dialog = null }, tag = "thread.context") { session?.let { ContextDetails(it, bot.id, task, task.busy) } }
        }
    }
}
