package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog

/** One of a few choices, all in view. */
@Composable
internal fun <T> ChoiceChips(options: List<Pair<T, String>>, selected: T?, enabled: Boolean = true, select: (T) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        for ((value, label) in options) FilterChip(value == selected, { select(value) }, { Text(label) }, enabled = enabled)
    }
}

/** Any number of a few choices, all in view. */
@Composable
internal fun <T> ManyChips(options: List<Pair<T, String>>, selected: Set<T>, enabled: Boolean = true, change: (Set<T>) -> Unit) {
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        for ((value, label) in options) FilterChip(value in selected,
            { change(if (value in selected) selected - value else selected + value) }, { Text(label) }, enabled = enabled)
    }
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) = Text(text, modifier.padding(horizontal = 20.dp, vertical = 4.dp),
    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

/** A single line or a short text to type, with the save button blocked until it fits. */
@Composable
internal fun TextDialog(title: String, value: String, label: String, limit: Int, dismiss: () -> Unit, confirm: String = "Save",
    multi: Boolean = false, blank: Boolean = false, note: String? = null, save: (String) -> Unit) {
    var text by remember { mutableStateOf(value) }
    val valid = text.trim().length <= limit && (blank || text.isNotBlank())
    GlassDialog(title, dismiss, DialogAction(confirm, enabled = valid) { save(text.trim()); dismiss() }, DialogAction("Cancel", onClick = dismiss),
        scrollBody = true) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            note?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().let { if (multi) it.heightIn(min = 120.dp) else it },
                label = { Text(label, overflow = TextOverflow.Ellipsis) }, singleLine = !multi, maxLines = if (multi) 10 else 1,
                isError = text.trim().length > limit, shape = RoundedCornerShape(24.dp))
        }
    }
}

@Composable
internal fun AskDialog(title: String, message: String, confirm: String, dismiss: () -> Unit, destructive: Boolean = true, run: () -> Unit) =
    GlassDialog(title, message, dismiss, DialogAction(confirm, destructive = destructive) { dismiss(); run() }, DialogAction("Cancel", onClick = dismiss))

/** A time of day, picked on the phone's own clock. [value] and the answer are HH:mm. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun TimeRow(label: String, value: String, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val parts = value.split(':').mapNotNull { it.toIntOrNull() }
    bot.openbot.nativeapp.ui.common.SettingRow(label, value, androidx.compose.material.icons.Icons.Rounded.Schedule, onClick = { open = true })
    if (open) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val state = androidx.compose.material3.rememberTimePickerState(parts.getOrElse(0) { 9 }, parts.getOrElse(1) { 0 }, android.text.format.DateFormat.is24HourFormat(context))
        GlassDialog(label, { open = false }, DialogAction("Set") { open = false; change("%02d:%02d".format(java.util.Locale.ROOT, state.hour, state.minute)) },
            DialogAction("Cancel") { open = false }, scrollBody = true) { androidx.compose.material3.TimeInput(state) }
    }
}

/** A day, picked on a calendar. [value] and the answer are yyyy-MM-dd. */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun DateRow(label: String, value: String?, clear: (() -> Unit)? = null, change: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val day = remember(value) { runCatching { java.time.LocalDate.parse(value) }.getOrNull() }
    bot.openbot.nativeapp.ui.common.SettingRow(label, day?.format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL)) ?: "Not set",
        androidx.compose.material.icons.Icons.Rounded.CalendarMonth, onClick = { open = true }) {
        if (day != null && clear != null) androidx.compose.material3.TextButton(clear) { Text("Clear") }
    }
    if (open) {
        val state = androidx.compose.material3.rememberDatePickerState((day ?: java.time.LocalDate.now()).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli())
        androidx.compose.material3.DatePickerDialog({ open = false }, confirmButton = {
            androidx.compose.material3.TextButton({
                open = false
                state.selectedDateMillis?.let { change(java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneOffset.UTC).toLocalDate().toString()) }
            }) { Text("Set") }
        }, dismissButton = { androidx.compose.material3.TextButton({ open = false }) { Text("Cancel") } }) { androidx.compose.material3.DatePicker(state) }
    }
}

/** A long list to choose one from, behind a row. */
@Composable
internal fun <T> PickRow(label: String, options: List<Pair<T, String>>, selected: T, note: String? = null, select: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    bot.openbot.nativeapp.ui.common.SettingRow(label, listOfNotNull(options.find { it.first == selected }?.second ?: "Not set", note).joinToString(" · "), onClick = { open = !open }) {
        androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.UnfoldMore, null)
    }
    if (open) androidx.compose.material3.Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = Modifier.padding(horizontal = 16.dp)) {
        androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
            items(options.size) { index ->
                val (value, text) = options[index]
                androidx.compose.material3.ListItem({ Text(text) }, Modifier.clickable { open = false; select(value) },
                    trailingContent = { if (value == selected) androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Rounded.Check, "Chosen") })
            }
        }
    }
}

@Composable
internal fun moment(at: Long): String = remember(at) { java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(at)) }
