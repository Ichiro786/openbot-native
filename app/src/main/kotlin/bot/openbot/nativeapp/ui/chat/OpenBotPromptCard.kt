package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.layout.*
import kotlinx.serialization.json.JsonObject
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Message
import io.github.ichiro786.openbotnative.data.openbot.TeamPrompt

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OpenBotPromptCard(message: Message, prompt: TeamPrompt, workspace: Workspace, bot: String?) {
    val state by workspace.state.collectAsStateWithLifecycle()
    val inputs = remember(workspace, bot, message.id, message.card) { mutableStateMapOf<String, List<String>>() }
    var pending by remember(workspace, bot, message.id, message.card) { mutableStateOf(false) }
    var sent by remember(workspace, bot, message.id, message.card) { mutableStateOf(false) }
    var failed by remember(workspace, bot, message.id, message.card) { mutableStateOf(false) }
    var confirm by remember(workspace, bot, message.id, message.card) { mutableStateOf(false) }
    var undo by remember(workspace, bot, message.id, message.card) { mutableStateOf<Map<String, List<String>>?>(null) }
    val online = state.link is Link.Online
    val canEdit = bot != null && prompt.canAnswer && online && !pending && !sent
    val canSubmit = canEdit && prompt.answer(inputs) != null
    fun submit() {
        if (!canSubmit) return
        pending = true
        failed = false
        workspace.answerOpenBotPrompt(checkNotNull(bot), message, inputs.toMap()) { accepted ->
            pending = false
            sent = accepted
            failed = !accepted
            if (accepted) { inputs.clear(); undo = null }
        }
    }
    if (confirm && canEdit) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("Confirm response") },
        text = { Text(inputs["action"]?.firstOrNull().orEmpty()) },
        confirmButton = { TextButton({ confirm = false; submit() }) { Text("Confirm") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } },
    )

    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("chat.openbot.prompt"),
        shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(prompt.title.ifBlank { "Input requested" }, style = MaterialTheme.typography.titleMedium)
            val surface = message.card?.get("surface") as? JsonObject
            if (surface != null) A2uiCard(surface, canSubmit) { if (prompt.confirm) confirm = true else submit() }
            for (field in prompt.fields) key(field.id) {
                if (field.title.isNotBlank() && field.title != prompt.title) {
                    Text(field.title, style = MaterialTheme.typography.labelLarge)
                }
                if (field.body.isNotBlank() && field.body != field.title && field.body != prompt.title) Text(field.body)
                field.detail?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                if (prompt.canAnswer && !sent) {
                    val selected = inputs[field.id].orEmpty()
                    if (field.required && selected.isEmpty() && inputs.isNotEmpty())
                        Text("Required", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                    if (field.options.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (option in field.options) FilterChip(
                            selected = option in selected,
                            enabled = canEdit,
                            onClick = {
                                val next = when {
                                    option in selected -> selected - option
                                    field.multiple -> selected + option
                                    else -> listOf(option)
                                }
                                if (next.isEmpty()) inputs.remove(field.id) else inputs[field.id] = next
                            },
                            label = { Text(option) },
                        )
                    }
                    if (field.allowText) OutlinedTextField(
                        value = selected.firstOrNull()?.takeUnless { it in field.options }.orEmpty(),
                        onValueChange = { if (it.isBlank()) inputs.remove(field.id) else inputs[field.id] = listOf(it) },
                        label = { Text(if (field.options.isEmpty()) "Answer" else "Other answer") },
                        enabled = canEdit, modifier = Modifier.fillMaxWidth(), maxLines = if (field.secret) 1 else 4,
                        visualTransformation = if (field.secret) PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = if (field.secret) KeyboardOptions(keyboardType = KeyboardType.Password) else KeyboardOptions.Default,
                    )
                }
            }
            when {
                pending -> LinearProgressIndicator(Modifier.fillMaxWidth())
                sent || prompt.status == "answered" -> Text("Answered")
                prompt.status == "expired" -> Text("This request expired")
                prompt.status == "closed" -> Text("This request closed")
                !online -> Text("Reconnect to respond")
                !prompt.canAnswer || bot == null -> Text("This request needs an active turn and supported controls")
                else -> {
                    if (inputs.isNotEmpty()) TextButton({ undo = inputs.toMap(); inputs.clear(); failed = false }) { Text("Clear answers") }
                    else undo?.let { previous ->
                        TextButton({ inputs.putAll(previous); undo = null }) { Text("Undo clear") }
                    }
                    if (failed) Text("Couldn’t send your response. Try again.", color = MaterialTheme.colorScheme.error)
                    Button({ if (prompt.confirm) confirm = true else submit() }, enabled = canSubmit,
                        modifier = Modifier.testTag("chat.openbot.prompt.submit")) { Text("Send response") }
                }
            }
        }
    }
}
