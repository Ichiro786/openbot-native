package bot.openbot.nativeapp.ui.chat

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.QueuedItem
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.*
import bot.openbot.nativeapp.ui.editors.Hint
import bot.openbot.nativeapp.ui.editors.TextDialog
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import java.text.DateFormat
import java.util.Date

/** One request at a time, with its error in words. */
@Stable
internal class Work(private val scope: CoroutineScope) {
    var busy by mutableStateOf(false)
        private set
    var problem by mutableStateOf<String?>(null)

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { problem = (e as? RpcFailure.Http)?.detail ?: integrationError(e) }
            finally { busy = false }
        }
    }
}

@Composable
internal fun rememberWork(vararg keys: Any?): Work {
    val scope = rememberCoroutineScope()
    return remember(*keys) { Work(scope) }
}

@Composable
internal fun WorkNote(work: Work) {
    if (work.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = 20.dp))
    work.problem?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 6.dp), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium) }
}

/** What else can happen to a waiting message, beside steering it in or taking it back. */
@Composable
internal fun QueueMenu(workspace: Workspace, bot: String, queue: List<QueuedItem>, index: Int) {
    val peer by workspace.integrations.collectAsState()
    val snackbar = LocalSnackbar.current
    val work = rememberWork(peer, queue[index].queueId)
    val item = queue[index]
    val session = peer?.takeIf { !it.offline } ?: return
    var open by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf<QueueEdit?>(null) }
    LaunchedEffect(work.problem) { work.problem?.let { snackbar.showSnackbar(it) } }
    fun move(by: Int) = work.run {
        val order = queue.map { it.queueId }.toMutableList()
        order.add(index + by, order.removeAt(index))
        session.reorderQueue(bot, order)
    }
    Box {
        IconButton({ open = true }, enabled = !work.busy, modifier = Modifier.testTag("queue.more")) { Icon(Icons.Rounded.MoreVert, "Waiting message options") }
        DropdownMenu(open, { open = false }) {
            if (session.can("queue-edit-v1")) DropdownMenuItem({ Text("Edit") }, {
                open = false
                work.run { QueueEdit(session, bot, item.queueId).also { it.begin(); editing = it } }
            })
            if (index > 0) DropdownMenuItem({ Text("Move up") }, { open = false; move(-1) })
            if (index < queue.lastIndex) DropdownMenuItem({ Text("Move down") }, { open = false; move(1) })
            if (session.can("agent-queue-task-v1")) DropdownMenuItem({ Text("Run in its own thread") }, { open = false; work.run { session.runInThread(bot, item.queueId) } })
        }
    }
    editing?.let { edit ->
        var saved by remember { mutableStateOf(false) }
        TextDialog("Edit waiting message", item.text, "Message", 100_000, {
            editing = null
            if (!saved) work.run { edit.cancel() }
        }, multi = true, note = "The agent waits with this message until you are done.") { text -> saved = true; work.run { edit.save(text, item.attachments) } }
    }
}

/** What the host said about this agent's turn and did not write into the chat. */
@Composable
internal fun TurnNoticeCards(peer: IntegrationSession, bot: String, working: Boolean, pickModel: () -> Unit, send: (String) -> Unit) {
    val all by peer.turns.agents.collectAsState()
    val contexts by peer.turns.context.collectAsState()
    val notice = all[bot]
    val context = LocalContext.current
    val work = rememberWork(peer, bot)
    Column(Modifier.fillMaxWidth()) {
        if (contexts[bot]?.compacting == true) Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            Text("Compacting this chat to make room", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val background by peer.turns.background.collectAsState()
        background[bot]?.takeIf { !working }?.let { left ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Terminal, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Still runs something in the background since ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(left.since))}", Modifier.weight(1f).padding(horizontal = 10.dp, vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
                if (peer.can("agent-background-work-stop-v1")) TextButton({ work.run { peer.stopBackgroundWork(bot) } }, enabled = !work.busy) { Text("Stop") }
            }
        }
        if (notice == null) return@Column
        val failure = notice.failure
        if (failure != null && !working) CardShell(Icons.Rounded.ErrorOutline, MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer,
            if (failure.signIn) "Sign in to the model again" else "The answer stopped", null, "card.turnFailed") {
            Text(failure.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            work.problem?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val turn = failure.turn
                if (turn != null && peer.can("agent-turn-retry-v1")) {
                    FilledTonalButton({ work.run { peer.retryTurn(bot, turn, null); peer.turns.dismiss(bot) } }, enabled = !work.busy) { Text("Try again") }
                    failure.models.forEach { model ->
                        OutlinedButton({ work.run { peer.retryTurn(bot, turn, model); peer.turns.dismiss(bot) } }, enabled = !work.busy) { Text("Try with ${model.model}") }
                    }
                }
                failure.link?.let { link -> TextButton({ runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(link))) } }) { Text("Open help") } }
                TextButton({
                    val turn = failure.turn
                    if (turn == null) peer.turns.dismiss(bot) else work.run { peer.acknowledgeFailure(bot, turn); peer.turns.dismiss(bot) }
                }, enabled = !work.busy) { Text("Dismiss") }
            }
        }
        notice.limit?.let { limit ->
            CardShell(Icons.Rounded.HourglassEmpty, MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer, "Plan limit reached", null, "card.planLimit") {
                Text(listOfNotNull(
                    limit.resetsAt?.let { "It resets ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it))}." } ?: "The server doesn’t know when it resets.",
                    if (limit.agents > 1) "${limit.agents} agents use this account." else null).joinToString(" "),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(pickModel) { Text("Pick another model") }
                    TextButton({ peer.turns.dismiss(bot) }) { Text("Dismiss") }
                }
            }
        }
        notice.switchProblem?.let { problem ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(18.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
                .padding(start = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(problem, Modifier.weight(1f).padding(vertical = 10.dp), style = MaterialTheme.typography.bodyMedium)
                IconButton({ peer.turns.dismiss(bot) }) { Icon(Icons.Rounded.Close, "Dismiss") }
            }
        }
        if (!working) notice.suggestion?.let { text ->
            SuggestionChip({ peer.turns.usedSuggestion(bot); send(text) }, { Text(text, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                Modifier.padding(horizontal = 16.dp).testTag("chat.suggestion"), icon = { Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp)) })
        }
    }
}

private fun tokens(count: Long) = when {
    count < 1_000 -> "$count"
    count < 1_000_000 -> "${count / 1_000}K"
    else -> "%.1fM".format(count / 1_000_000.0)
}

/** How full the model's context is, what fills it, and ways to make room. */
@Composable
internal fun ContextDetails(peer: IntegrationSession, bot: String, task: AgentTask? = null, busy: Boolean) {
    val main by peer.turns.context.collectAsState()
    val threads by peer.turns.threadContext.collectAsState()
    val state = if (task == null) main[bot] else threads[task.thread]
    val work = rememberWork(peer, bot, task?.id)
    var clearing by remember { mutableStateOf(false) }
    var done by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        Text("Context", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
        val use = state?.use
        if (use == null) Hint("The server hasn’t measured this chat yet. It does so after the next answer.")
        else {
            Text("${tokens(use.used)} of ${tokens(use.window)} tokens" + if (use.estimated) ", estimated" else "", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.bodyLarge)
            LinearProgressIndicator({ use.share.toFloat() }, Modifier.fillMaxWidth().padding(horizontal = 24.dp).height(8.dp),
                color = if (use.share > 0.85) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary)
            use.compactAt?.let { Hint("The server compacts by itself at ${(it * 100).toInt()}%.") }
            use.parts.filter { it.second > 0 }.sortedByDescending { it.second }.forEach { (part, count) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
                    Text(contextParts[part] ?: part, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Text(tokens(count), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        if (state?.compacting == true) Hint("Compacting now…")
        else if (state?.failed == true) Hint("The last compaction failed.")
        else if (state?.before != null && state.after != null) Hint("Last compacted from ${tokens(state.before)} to ${tokens(state.after)} tokens.")
        WorkNote(work)
        done?.let { Hint(it) }
        Row(Modifier.padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            if (peer.can("context-compact-v1")) FilledTonalButton({ work.run { peer.compact(bot, task?.id); done = "The server is compacting this chat." } },
                enabled = !work.busy && !busy && state?.compacting != true) { Text("Compact") }
            if (task == null && peer.can("context-reset-v1")) OutlinedButton({ clearing = true }, enabled = !work.busy && !busy) { Text("Clear context") }
        }
        if (busy) Hint("Wait until the agent is done to change this.")
    }
    if (clearing) GlassDialog("Clear context?", "The agent starts fresh and no longer knows what was said here. The messages stay in the chat.", { clearing = false },
        DialogAction("Clear", destructive = true) { clearing = false; work.run { peer.call(Route("POST", "/v1/agent-context/clear"), ref("agentId", bot)); done = "Cleared." } },
        DialogAction("Cancel") { clearing = false })
}

/** Questions beside the chat. Nothing here is added to it, and closing the sheet forgets them. */
@Composable
internal fun SideQuestions(peer: IntegrationSession, bot: String, name: String, task: String? = null) {
    val answers = remember(peer, bot, task) { mutableStateListOf<SideAnswer>() }
    val work = rememberWork(peer, bot, task)
    var asked by remember { mutableStateOf("") }
    val scroll = rememberScrollState()
    LaunchedEffect(answers.size) { scroll.animateScrollTo(scroll.maxValue) }
    Column(Modifier.fillMaxWidth().imePadding().padding(vertical = 8.dp), Arrangement.spacedBy(8.dp)) {
        Text("Ask on the side", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
        Hint("$name answers from this chat, and neither the question nor the answer is added to it.")
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(scroll).padding(horizontal = 20.dp), Arrangement.spacedBy(8.dp)) {
            answers.forEach { (question, answer) ->
                Text(question, Modifier.align(Alignment.End).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.primaryContainer).padding(horizontal = 14.dp, vertical = 9.dp))
                SelectionContainer { MarkdownText(answer, MaterialTheme.colorScheme.onSurface) }
            }
        }
        WorkNote(work)
        OutlinedTextField(asked, { asked = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("side.question"), enabled = !work.busy, maxLines = 5,
            placeholder = { Text("Your question") }, shape = RoundedCornerShape(24.dp), trailingIcon = {
                IconButton({
                    val question = asked.trim()
                    work.run { answers += SideAnswer(question, peer.askAside(bot, task, question, answers.toList())); asked = "" }
                }, enabled = !work.busy && asked.isNotBlank()) { Icon(Icons.AutoMirrored.Rounded.Send, "Ask") }
            })
    }
}

@Composable
internal fun PlanCard(card: JsonObject) {
    val steps = card.objects("steps")
    val scheme = MaterialTheme.colorScheme
    var open by remember(card) { mutableStateOf(steps.size <= 8) }
    CardShell(Icons.Rounded.Checklist, scheme.primaryContainer, scheme.onPrimaryContainer, card.str("title").orEmpty(), card.str("subtitle"), "card.plan") {
        val now = steps.indexOfFirst { it.str("status") == "inProgress" }.coerceAtLeast(0)
        (if (open) steps else steps.drop((now - 1).coerceAtLeast(0)).take(4)).forEach { step ->
            val state = step.str("status")
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(when (state) { "completed" -> Icons.Rounded.CheckCircle; "inProgress" -> Icons.Rounded.PlayCircle; else -> Icons.Rounded.RadioButtonUnchecked },
                    when (state) { "completed" -> "Done"; "inProgress" -> "Now"; else -> "To do" }, Modifier.size(18.dp), tint = if (state == "pending") scheme.outline else scheme.primary)
                Spacer(Modifier.width(10.dp))
                Text(step.str("text").orEmpty(), style = MaterialTheme.typography.bodyMedium, color = if (state == "completed") scheme.onSurfaceVariant else scheme.onSurface)
            }
        }
        if (steps.size > 8) TextButton({ open = !open }) { Text(if (open) "Show less" else "Show all ${steps.size} steps") }
    }
}

@Composable
internal fun SubagentsCard(card: JsonObject) {
    val scheme = MaterialTheme.colorScheme
    var open by remember { mutableStateOf<String?>(null) }
    CardShell(Icons.Rounded.AccountTree, scheme.secondaryContainer, scheme.onSecondaryContainer, card.str("title").orEmpty(), null, "card.subagents") {
        card.objects("items").forEachIndexed { index, item ->
            val id = item.str("id") ?: "$index"
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { open = if (open == id) null else id }.padding(8.dp), Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    when (item.str("status")) {
                        "running" -> CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                        "failed" -> Icon(Icons.Rounded.ErrorOutline, "Failed", Modifier.size(18.dp), tint = scheme.error)
                        "stopped" -> Icon(Icons.Rounded.Cancel, "Stopped", Modifier.size(18.dp), tint = scheme.outline)
                        else -> Icon(Icons.Rounded.CheckCircle, "Done", Modifier.size(18.dp), tint = scheme.primary)
                    }
                    Text(item.str("title").orEmpty(), Modifier.weight(1f).padding(horizontal = 10.dp), style = MaterialTheme.typography.bodyMedium, maxLines = if (open == id) 6 else 1, overflow = TextOverflow.Ellipsis)
                    item.str("type")?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant) }
                }
                if (open == id) {
                    item.str("prompt")?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant) }
                    (item["steps"] as? kotlinx.serialization.json.JsonArray).orEmpty().forEach { step ->
                        Text("• " + (step as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty(), style = MaterialTheme.typography.bodySmall)
                    }
                    item.str("error")?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.error) }
                } else (item["steps"] as? kotlinx.serialization.json.JsonArray)?.lastOrNull()?.takeIf { item.str("status") == "running" }?.let {
                    Text((it as? kotlinx.serialization.json.JsonPrimitive)?.content.orEmpty(), Modifier.padding(start = 26.dp), style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** One line that opens into what the agent saved, changed or forgot. */
@Composable
internal fun MemoryReceipt(card: JsonObject) {
    val changes = card.objects("changes")
    var open by remember(card) { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).widthIn(max = 360.dp).clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .clickable(enabled = changes.isNotEmpty(), role = Role.Button) { open = !open }.padding(horizontal = 14.dp, vertical = 8.dp).testTag("memory.receipt"), Arrangement.spacedBy(6.dp)) {
        Text("Memory · ${card.str("detail").orEmpty()}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (open) changes.forEach { change ->
            Text(when (change.str("action")) { "saved" -> "Saved"; "updated" -> "Updated"; else -> "Forgot" }, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
            change.str("before")?.let { Text(it, style = MaterialTheme.typography.bodySmall.copy(textDecoration = androidx.compose.ui.text.style.TextDecoration.LineThrough), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Text(change.str("text").orEmpty(), style = MaterialTheme.typography.bodyMedium)
        }
    }
}
