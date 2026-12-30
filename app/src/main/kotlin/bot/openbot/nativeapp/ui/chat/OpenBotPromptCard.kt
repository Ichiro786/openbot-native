package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.ui.platform.LocalContext
import bot.openbot.nativeapp.ui.settings.authenticate
import io.github.ichiro786.openbotnative.data.openbot.VaultForm
import kotlinx.coroutines.launch
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import kotlinx.serialization.json.JsonObject
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Vault
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Message
import io.github.ichiro786.openbotnative.data.openbot.TeamPrompt

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
internal fun OpenBotPromptCard(message: Message, prompt: TeamPrompt, workspace: Workspace, bot: String?) {
    val state by workspace.state.collectAsStateWithLifecycle()
    val inputs = remember(workspace, bot, message.id, message.card) { mutableStateMapOf<String, List<String>>().apply {
        prompt.fields.forEach { field -> field.value?.takeIf(String::isNotBlank)?.let { put(field.id, listOf(it)) } }
    } }
    var pending by remember(workspace, bot, message.id, message.card) { mutableStateOf(false) }
    var sent by remember(workspace, bot, message.id, message.card) { mutableStateOf(false) }
    var failed by remember(workspace, bot, message.id, message.card) { mutableStateOf(false) }
    var confirmAction by remember(workspace, bot, message.id, message.card) { mutableStateOf<String?>(null) }
    var editing by remember(workspace, bot, message.id, message.card) { mutableStateOf(false) }
    var editedPreview by remember(workspace, bot, message.id, message.card) { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val vault = VaultForm.entries.find { it.name.lowercase() == prompt.vaultKind }
    var saved by androidx.compose.runtime.saveable.rememberSaveable(workspace.saved.place.id, message.id, prompt.requestId.content) {
        mutableStateOf(false)
    }
    if (vault != null) androidx.lifecycle.compose.LifecycleStartEffect(inputs) {
        onStopOrDispose { prompt.fields.filter { it.secret }.forEach { inputs.remove(it.id) } }
    }
    val online = state.link is Link.Online
    val canEdit = bot != null && prompt.canAnswer && online && !pending && !sent && !saved
    val actionField = prompt.fields.firstOrNull { it.id == "action" && it.options.isNotEmpty() }
    val otherFields = prompt.fields.filter { it !== actionField }
    fun answersWith(action: String?): Map<String, List<String>> {
        val map = inputs.toMutableMap()
        if (action != null && actionField != null) map[actionField.id] = listOf(action)
        editedPreview?.takeIf { it.isNotBlank() && it != prompt.preview }?.let { map["_preview"] = listOf(it) }
        return map
    }
    val vaultValues = inputs.mapValues { it.value.firstOrNull().orEmpty() }
        .filterKeys { id -> prompt.fields.any { it.id == id } }
    val validation = vault?.error(vaultValues, asked = true)
    fun skip() {
        if (bot == null || pending) return
        inputs.clear()
        pending = true
        workspace.answerOpenBotPrompt(bot, message, {
            pending = false
            sent = it
            failed = !it
        }) { it.skip() }
    }
    fun canSubmit(action: String?) = canEdit && if (prompt.vaultKind != null)
        validation == null
        else prompt.answer(answersWith(action)) != null
    fun submit(action: String? = null) {
        if (!canSubmit(action)) return
        pending = true
        failed = false
        if (prompt.vaultKind != null) {
            val values = vaultValues.toMap()
            workspace.answerOpenBotPrompt(checkNotNull(bot), message, { accepted ->
                pending = false
                saved = accepted
                failed = !accepted
                if (accepted) inputs.clear()
            }) { it.vaultAnswer(values) }
            return
        }
        val answers = answersWith(action)
        workspace.answerOpenBotPrompt(checkNotNull(bot), message, { accepted ->
            pending = false
            sent = accepted
            failed = !accepted
            if (accepted) inputs.clear()
        }) { it.answer(answers) }
    }
    fun choose(action: String) {
        when {
            action == prompt.editLabel && prompt.preview != null -> editing = true
            action in prompt.confirmLabels -> confirmAction = action
            else -> submit(action)
        }
    }
    confirmAction?.let { action ->
        AlertDialog(
            onDismissRequest = { confirmAction = null },
            title = { Text("Confirm response") },
            text = { Text(action) },
            confirmButton = { TextButton({ confirmAction = null; submit(action) }) { Text("Confirm") } },
            dismissButton = { TextButton({ confirmAction = null }) { Text("Cancel") } },
        )
    }
    if (editing && prompt.preview != null) {
        var draft by remember(message.id) { mutableStateOf(editedPreview ?: prompt.preview) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(prompt.editLabel ?: "Edit") },
            text = {
                OutlinedTextField(draft, { draft = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp), maxLines = 12)
            },
            confirmButton = {
                TextButton({ editedPreview = draft; editing = false }, enabled = draft.isNotBlank()) { Text("Use edited text") }
            },
            dismissButton = { TextButton({ editing = false }) { Text("Cancel") } },
        )
    }

    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("chat.openbot.prompt"),
        shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(prompt.title.ifBlank { "Input requested" }, style = MaterialTheme.typography.titleMedium)
            val surface = message.card?.get("surface") as? JsonObject
            if (surface != null) A2uiCard(surface, canSubmit(null)) { submit() }
            // Body/detail first (markdown), then choice fields, then action buttons.
            for (field in listOfNotNull(actionField) + otherFields) key(field.id) {
                if (!field.allowText && field !== actionField && field.title.isNotBlank() && field.title != prompt.title) {
                    Text(field.title, style = MaterialTheme.typography.labelLarge)
                }
                if (field.body.isNotBlank() && field.body != field.title && field.body != prompt.title) {
                    MarkdownText(field.body, MaterialTheme.colorScheme.onSurface)
                }
                field.detail?.takeIf { it.isNotBlank() }?.let {
                    MarkdownText(it, MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            prompt.note?.let { MarkdownText(it, MaterialTheme.colorScheme.onSurfaceVariant) }
            if (prompt.autoAt != null && prompt.autoLabel != null && !sent && prompt.canAnswer) Text("“${prompt.autoLabel}” is chosen for you at ${remember(prompt.autoAt) { java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(prompt.autoAt)) }}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (editedPreview != null && editedPreview != prompt.preview) {
                Text("Edited draft ready", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
            for (field in otherFields) key("input:${field.id}") {
                if (prompt.canAnswer && !sent && !saved) {
                    val selected = inputs[field.id].orEmpty()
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
                    val value = selected.firstOrNull().orEmpty()
                    val min = field.min
                    val max = field.max
                    if (field.allowText && field.kind == "date") {
                        OutlinedButton({
                            val date = runCatching { java.time.LocalDate.parse(value) }.getOrElse { java.time.LocalDate.now() }
                            android.app.DatePickerDialog(context, { _, year, month, day ->
                                inputs[field.id] = listOf(java.time.LocalDate.of(year, month + 1, day).toString())
                            }, date.year, date.monthValue - 1, date.dayOfMonth).show()
                        }, enabled = canEdit) { Text(field.title + " · " + value.ifBlank { "Choose date" }) }
                    } else if (field.allowText && field.kind == "slider" && min != null && max != null &&
                        min in -1000000..1000000 && max in (min + 1)..1000000) {
                        Text("${field.title} · ${value.ifBlank { "Choose a value" }}")
                        Slider(value.toFloatOrNull() ?: min.toFloat(), {
                            inputs[field.id] = listOf(kotlin.math.round(it).toInt().toString())
                        }, enabled = canEdit, valueRange = min.toFloat()..max.toFloat())
                    } else if (field.allowText && field.kind in setOf("toggle", "boolean", "checkbox")) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(field.title, Modifier.weight(1f))
                            Switch(selected.firstOrNull() == "true", { inputs[field.id] = listOf(it.toString()) }, enabled = canEdit)
                        }
                    } else if (field.allowText) OutlinedTextField(
                        value = selected.firstOrNull()?.takeUnless { it in field.options }.orEmpty(),
                        onValueChange = { if (it.isBlank()) inputs.remove(field.id) else inputs[field.id] = listOf(it) },
                        label = { Text(if (field.options.isEmpty()) field.title.ifBlank { "Answer" } + if (field.required) " *" else "" else "Other") },
                        enabled = canEdit, modifier = Modifier.fillMaxWidth(), singleLine = field.secret || vault != null,
                        isError = value.isNotBlank() && !field.valid(value),
                        maxLines = if (field.secret) 1 else 4,
                        visualTransformation = if (field.secret) PasswordVisualTransformation() else VisualTransformation.None,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = vault == null, keyboardType = when {
                            field.id == "number" && field.secret -> KeyboardType.NumberPassword
                            field.secret -> KeyboardType.Password
                            field.id == "email" || field.kind == "email" -> KeyboardType.Email
                            field.id == "phone" || field.kind == "phone" -> KeyboardType.Phone
                            field.id == "website" || field.kind == "url" -> KeyboardType.Uri
                            field.kind == "number" -> KeyboardType.Decimal
                            else -> KeyboardType.Text
                        }),
                    )
                }
            }
            when {
                pending -> LinearProgressIndicator(Modifier.fillMaxWidth())
                saved || prompt.status == "answered" -> {
                    Text(if (vault != null) "Saved in the vault. The agent only learns that it is there." else "Answered")
                    if (prompt.device == "location" && bot != null) LocationSharing(workspace, bot)
                }
                sent -> Text(if (vault == null && prompt.device == null) "Answered" else "Declined")
                prompt.status == "expired" -> Text("This request expired")
                prompt.status == "closed" -> Text("This request closed")
                !online -> Text("Reconnect to respond")
                prompt.device == "location" && bot != null -> LocationAnswer(message, prompt, workspace, bot, online && !pending)
                prompt.canSkip && !prompt.canAnswer && bot != null -> {
                    if (failed) Text("Couldn’t send your response. Try again.", color = MaterialTheme.colorScheme.error)
                    OutlinedButton({ skip() }, Modifier.fillMaxWidth().height(52.dp)) { Text("Decline") }
                }
                !prompt.canAnswer || bot == null -> Text(if (prompt.fields.any { it.secret }) "No compatible private form is available for this request." else "This request needs an active turn and supported controls")
                else -> {
                    if (vault != null) {
                        Text("This goes to the server’s vault, not into the chat.", style = MaterialTheme.typography.bodySmall)
                        if (validation != null) Text(validation, color = MaterialTheme.colorScheme.error)
                        Row {
                            TextButton({ skip() }, enabled = canEdit) { Text("Not now") }
                            if ((vault == VaultForm.LOGIN || vault == VaultForm.CARD) && android.os.Build.VERSION.SDK_INT >= 30) TextButton({
                                scope.launch {
                                    if (android.os.Build.VERSION.SDK_INT >= 30 && authenticate(context, "Fill from phone")) {
                                        val key = "${workspace.saved.place.id}:${vault.name}"
                                        val values = try { Vault(context.applicationContext).autofill(key) }
                                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                                        catch (_: Exception) { null }
                                        if (values != null && vault.error(values, asked = true) == null) {
                                            inputs.clear()
                                            values.forEach { (id, value) -> inputs[id] = listOf(value) }
                                        } else failed = true
                                    }
                                }
                            }, enabled = canEdit) { Text("Fill from phone") }
                        }
                    }
                    if (failed) Text(if (vault != null) "Couldn’t save it. Nothing was sent to the chat." else "Couldn’t send your response. Try again.", color = MaterialTheme.colorScheme.error)
                    if (actionField != null) {
                        if (prompt.holdMs > 0) Text("Press and hold the first action to confirm",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        actionField.options.forEachIndexed { index, option ->
                            val enabled = canSubmit(option) || option == prompt.editLabel && canEdit
                            val hold = prompt.holdMs > 0 && index == 0
                            val click: () -> Unit = { if (!hold) choose(option) }
                            val modifier = Modifier.fillMaxWidth().height(52.dp)
                                .testTag("chat.openbot.prompt.action")
                                .let {
                                    if (hold && enabled) it.clip(RoundedCornerShape(26.dp))
                                        .combinedClickable(onClick = {}, onLongClick = { choose(option) })
                                    else it
                                }
                            when {
                                option in prompt.dangerLabels -> OutlinedButton(click, modifier, enabled = enabled,
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(option) }
                                index == 0 -> Button(click, modifier, enabled = enabled) { Text(option) }
                                option == prompt.editLabel -> FilledTonalButton(click, modifier, enabled = enabled) { Text(option) }
                                else -> FilledTonalButton(click, modifier, enabled = enabled) { Text(option) }
                            }
                        }
                    } else {
                        Button({ submit() }, enabled = canSubmit(null),
                            modifier = Modifier.fillMaxWidth().height(52.dp).testTag("chat.openbot.prompt.submit")) { Text(if (prompt.vaultKind != null) "Save in the vault" else "Send response") }
                    }
                }
            }
        }
    }
}
