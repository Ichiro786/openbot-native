package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.SettingRow
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun OpenBotTasks(peer: IntegrationSession?, agent: String, dismiss: () -> Unit) {
    GlassSheet(dismiss, tag = "tasks") {
        if (peer == null || "agent-tasks-v1" in peer.absent) {
            SettingRow(if (peer == null) "Reconnect to load tasks" else "Tasks unavailable on this server")
            return@GlassSheet
        }
        val events by peer.taskRevision.collectAsStateWithLifecycle()
        var reload by remember { mutableIntStateOf(0) }
        var selected by remember { mutableStateOf<String?>(null) }
        var tasks by remember { mutableStateOf<List<AgentTask>?>(null) }
        var messages by remember(selected) { mutableStateOf<List<TaskMessage>?>(null) }
        var draft by remember(selected) { mutableStateOf("") }
        val clientId = remember(selected, draft) { operationId() }
        var busy by remember { mutableStateOf(false) }
        var failure by remember { mutableStateOf<String?>(null) }
        val scope = rememberCoroutineScope()
        val id = selected
        fun submit(action: suspend () -> Unit) {
            if (busy) return
            busy = true
            failure = null
            scope.launch {
                try { action(); reload++ }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { failure = integrationError(e) }
                finally { busy = false }
            }
        }
        LaunchedEffect(events, reload, id) {
            try {
                val rows = peer.tasks(agent)
                tasks = rows
                if (id != null && rows.any { it.id == id }) messages = peer.taskMessages(agent, id)
                else if (id != null) selected = null
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { tasks = null; messages = null; failure = integrationError(e) }
        }
        val current = tasks?.find { it.id == id }
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            TextButton({ selected = null }, enabled = id != null && !busy) { Text("All tasks") }
            Spacer(Modifier.weight(1f))
            TextButton({ failure = null; reload++ }, enabled = !busy) { Text("Refresh") }
        }
        failure?.let { Text(it, Modifier.padding(16.dp), color = MaterialTheme.colorScheme.error) }
        if (busy || failure == null && (tasks == null || id != null && messages == null))
            LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            if (id == null) {
                if (tasks?.isEmpty() == true) item { SettingRow("No tasks") }
                items(tasks.orEmpty()) { task ->
                    SettingRow(task.title, task.state, onClick = { if (!busy) selected = task.id })
                }
            } else {
                items(messages.orEmpty()) { message ->
                    SettingRow(if (message.user) "You" else "Bot", message.text)
                }
            }
        }
        if (current != null) {
            val action = when (current.state) {
                "closed" -> "reopen"
                "queued", "running" -> "stop"
                else -> "close"
            }
            SettingRow(current.title, current.state) {
                TextButton({ submit { peer.changeTask(agent, current.id, action) } }, enabled = !busy) {
                    Text(action.replaceFirstChar { it.uppercase() })
                }
            }
        }
        if (id == null || current != null && current.state != "closed") {
            OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                enabled = !busy, label = { Text(if (id == null) "New task" else "Message") }, maxLines = 4)
            Button({ submit {
                selected = peer.sendTask(agent, id, draft, clientId)
                draft = ""
            } }, enabled = !busy && tasks != null && draft.isNotBlank()) {
                Text(if (id == null) "Start task" else "Send")
            }
        }
    }
}
