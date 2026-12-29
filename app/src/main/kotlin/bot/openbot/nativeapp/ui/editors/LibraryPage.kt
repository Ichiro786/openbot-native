package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.protocol.Attachment
import bot.openbot.nativeapp.ui.chat.MediaViewer
import bot.openbot.nativeapp.ui.chat.sizeText
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.JsonObject

@Composable
internal fun Panel.libraryPage() = load({ library() }) { library ->
    var bot by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var viewing by remember { mutableStateOf<Attachment?>(null) }
    viewing?.let { MediaViewer(listOf(it), it) { viewing = null } }
    val foldersEnabled = api.has("library-folders-v1")
    val names = library.agents.associate { it.string("id") to it.string("name") }
    val files = library.files.filter { bot == null || it.text("agentId") == bot }
    val folders = library.folders.filter { bot == null || it.text("agentId") == bot }
    val index = folders.associateBy { it.string("id") }
    fun path(id: String?): List<JsonObject> {
        val result = mutableListOf<JsonObject>()
        var current = index[id]
        while (current != null && result.size < 5) {
            result.add(0, current)
            current = index[current.text("parentId")]
        }
        return result
    }
    fun label(id: String?) = path(id).joinToString(" / ") { it.string("name") }
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { FilterChip(bot == null, { bot = null }, { Text("All bots") }) }
        items(library.agents) { row ->
            val id = row.string("id")
            FilterChip(bot == id, { bot = id }, { Text(row.string("name")) })
        }
    }
    field("Find a file or folder", query, 255) { query = it }
    if (foldersEnabled) {
        SectionLabel("Folders")
        val agent = bot
        if (agent == null) SettingRow("Create a folder", "Choose a bot above to get started.", Icons.Rounded.CreateNewFolder)
        else key(agent) {
            var name by remember { mutableStateOf("") }
            field("New folder", name, 80) { name = it }
            action("Create folder", name.trim().length in 1..80) { createLibraryFolder(agent, name, null) }
        }
        val visible = folders.filter { it.string("name").contains(query.trim(), true) }
        if (visible.isNotEmpty()) records(visible) { folder ->
            val id = folder.string("id")
            val owner = folder.string("agentId")
            key(id) {
                var expanded by remember { mutableStateOf(false) }
                SettingRow(label(id), names[owner], Icons.Rounded.Folder, onClick = { expanded = !expanded })
                if (expanded) {
                    var name by remember { mutableStateOf(folder.string("name")) }
                    field("Folder name", name, 80) { name = it }
                    action("Rename folder", name.trim().length in 1..80 && name.trim() != folder.string("name")) {
                        renameFolder(id, name)
                    }
                    destinations(folders.filter { target ->
                        target.string("agentId") == owner && folder !in path(target.string("id"))
                    }, folder.text("parentId"), ::label) { moveLibraryFolder(id, it) }
                    action("Delete folder", warning = "Remove this folder and its subfolders? Files will be kept.") {
                        deleteLibraryFolder(id)
                    }
                }
            }
        }
    }
    SectionLabel("Files · ${sizeText(files.sumOf { it.count("size") })} listed")
    if (library.truncated) Text("The server returned a partial file list.")
    records(files.filter { it.string("name").contains(query.trim(), true) }) { file ->
        val id = file.string("id")
        val parent = library.placement.text(id)
        val owner = file.text("agentId")
        key(id) {
            var expanded by remember { mutableStateOf(false) }
            SettingRow(file.string("name"), listOfNotNull(names[owner], label(parent).ifEmpty { null },
                sizeText(file.count("size")), file.string("status")).joinToString(" · "), Icons.Rounded.Description, onClick = { expanded = !expanded })
            if (expanded) {
                file.text("mimeType")?.let { Text(it) }
                TextButton({ viewing = Attachment("openbot", id, file.text("mimeType").orEmpty(), file.string("name"), file.count("size")) }) { Text("Open") }
                if (foldersEnabled && owner != null) destinations(folders.filter { it.string("agentId") == owner },
                    parent, ::label) { placeLibraryFile(id, it) }
                if (file.flag("deletable")) action("Delete file", warning = "Permanently delete ${file.string("name")}?") {
                    deleteLibraryFile(id)
                }
            }
        }
    }
}

@Composable
private fun Panel.destinations(folders: List<JsonObject>, current: String?, label: (String?) -> String,
    move: suspend Editors.(String?) -> Unit) {
    var pick by remember { mutableStateOf(false) }
    if (current == null && folders.isEmpty()) return
    TextButton({ pick = !pick }) { Text(if (pick) "Cancel move" else "Move to…") }
    if (pick) {
        if (current != null) action("Top level") { move(null) }
        records(folders.filter { it.string("id") != current }) {
            val id = it.string("id")
            action(label(id)) { move(id) }
        }
    }
}
