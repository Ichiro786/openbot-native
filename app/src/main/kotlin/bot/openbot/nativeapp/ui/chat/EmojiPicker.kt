package bot.openbot.nativeapp.ui.chat

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class Emoji(val glyph: String, val group: String, val name: String)

internal fun emojiResults(all: List<Emoji>, recent: List<String>, group: String, query: String): List<Emoji> {
    val search = query.trim()
    if (search.isNotEmpty()) return all.filter {
        it.glyph == search || it.name.contains(search, true) || it.group.contains(search, true)
    }
    return when (group) {
        "Recent" -> all.associateBy { it.glyph }.let { index -> recent.mapNotNull(index::get) }
        "All" -> all
        else -> all.filter { it.group == group }
    }
}

@Composable
internal fun EmojiPicker(dismiss: () -> Unit, pick: (String) -> Unit) {
    val context = LocalContext.current
    val prefs = remember { context.getSharedPreferences("reactions", 0) }
    val recent = remember { prefs.getString("recent", null)?.split(" ").orEmpty() }
    var query by remember { mutableStateOf("") }
    var group by remember { mutableStateOf(if (recent.isEmpty()) "All" else "Recent") }
    val all by produceState<List<Emoji>?>(null) {
        value = withContext(Dispatchers.IO) {
            context.assets.open("emoji.tsv").bufferedReader().useLines { lines ->
                lines.map { line ->
                    val (glyph, category, name) = line.split('\t')
                    Emoji(glyph, category, name)
                }.toList()
            }
        }
    }
    val groups = remember(all) { listOf("All", "Recent") + all.orEmpty().map { it.group }.distinct() }
    val results = remember(all, group, query) { emojiResults(all.orEmpty(), recent, group, query) }
    AlertDialog(onDismissRequest = dismiss, title = { Text("React") },
        confirmButton = { TextButton(dismiss) { Text("Close") } },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, singleLine = true, label = { Text("Search emoji") })
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups) { category ->
                        FilterChip(group == category && query.isBlank(), { group = category; query = "" }, { Text(category) })
                    }
                }
                if (all == null) LinearProgressIndicator()
                else if (results.isEmpty()) Text(if (query.isBlank()) "No recent reactions" else "No matching emoji")
                key(group, query) {
                    LazyVerticalGrid(GridCells.Adaptive(48.dp), Modifier.heightIn(max = 336.dp)) {
                        items(results, key = { it.glyph }) { emoji ->
                            IconButton({
                                val next = (listOf(emoji.glyph) + recent).distinct().take(32)
                                prefs.edit().putString("recent", next.joinToString(" ")).apply()
                                pick(emoji.glyph)
                            }, Modifier.semantics { contentDescription = emoji.name }) {
                                Text(emoji.glyph, style = MaterialTheme.typography.headlineSmall)
                            }
                        }
                    }
                }
            }
        })
}
