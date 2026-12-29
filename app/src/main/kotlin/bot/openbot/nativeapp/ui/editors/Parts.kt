package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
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
    GlassDialog(title, dismiss, DialogAction(confirm, enabled = valid) { dismiss(); save(text.trim()) }, DialogAction("Cancel", onClick = dismiss),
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
