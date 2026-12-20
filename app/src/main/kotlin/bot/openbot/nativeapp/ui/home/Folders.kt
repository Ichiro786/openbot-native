package bot.openbot.nativeapp.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.ui.Modifier
import bot.openbot.nativeapp.ui.theme.LocalDusk
import bot.openbot.nativeapp.ui.theme.Motion
import androidx.compose.foundation.layout.Column
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material.icons.rounded.UnfoldLess
import androidx.compose.material.icons.rounded.UnfoldMore
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.FolderMoves
import bot.openbot.nativeapp.protocol.FolderOrder
import bot.openbot.nativeapp.protocol.deleteSection
import bot.openbot.nativeapp.protocol.renameSection
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.DialogField
import bot.openbot.nativeapp.ui.common.GlassDialog
import bot.openbot.nativeapp.ui.common.GlassDropdown
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.MenuAction
import bot.openbot.nativeapp.ui.common.MenuDivider
import kotlinx.coroutines.launch

/**
 * The home's folders in the order to show them: every folder the workspace names or a chat sits in, arranged by [saved]
 * (the synced order, or the one dragged on this phone). Folders with no chats are left out unless [withEmpty].
 */
fun orderedFolders(state: WorkspaceState, entries: List<ChatEntry>, saved: List<String>, withEmpty: Boolean = false): List<String> {
    val used = entries.mapNotNull { it.section }.toSet()
    val natural = (state.sections + entries.mapNotNull { it.section }).distinct().filter { withEmpty || it in used }
    return FolderOrder.ordered(natural, saved)
}

/** [entries] split into those in no folder and each folder's, in [folders]' order. */
fun byFolder(entries: List<ChatEntry>, folders: List<String>): Pair<List<ChatEntry>, List<Pair<String, List<ChatEntry>>>> {
    val grouped = entries.filter { it.section != null }.groupBy { it.section!! }
    val loose = entries.filter { it.section == null }
    return loose to folders.mapNotNull { name -> grouped[name]?.let { name to it } }
}

/** The organize list: chats in no folder, then each folder's header and its chats; headers only when there are folders. */
fun organizeKeys(entries: List<ChatEntry>, folders: List<String>): List<String> {
    if (folders.isEmpty()) return entries.map { it.key }
    val grouped = entries.filter { it.section != null }.groupBy { it.section!! }
    return buildList {
        add(FolderMoves.header(null))
        entries.filter { it.section == null }.forEach { add(it.key) }
        folders.forEach { name ->
            add(FolderMoves.header(name))
            grouped[name].orEmpty().forEach { add(it.key) }
        }
    }
}

/** A folder header's hold menu, the same in every home style. */
@Composable
fun FolderMenu(name: String, expanded: Boolean, onDismiss: () -> Unit) {
    val home = LocalHome.current
    GlassDropdown(expanded, onDismiss, tag = "home.folder.menu") {
        listOfNotNull(
            if (home.folderCount > 1) MenuAction("Reorder folders", Icons.Rounded.SwapVert, "home.folder.reorder") { home.reordering = Reorder.Folders } else null,
            if (home.chatCount > 1) MenuAction("Organize chats", Icons.AutoMirrored.Rounded.DriveFileMove, "home.folder.organize") { home.reordering = Reorder.Chats } else null,
            MenuAction(if (home.allCollapsed) "Expand all folders" else "Collapse all folders", if (home.allCollapsed) Icons.Rounded.UnfoldMore else Icons.Rounded.UnfoldLess, "home.folder.collapseAll") {
                home.collapseAll(!home.allCollapsed)
            },
            MenuDivider,
            MenuAction("Rename folder", Icons.Rounded.Edit, "home.folder.rename") { home.renamingFolder = name },
            MenuAction("Delete folder", Icons.Rounded.DeleteOutline, "home.folder.delete", destructive = true) { home.deletingFolder = name },
        )
    }
}

/** Moving one or more bots to a folder: an existing one, none, or a new one by name. */
@Composable
fun MoveToFolderDialog(ws: Workspace, state: WorkspaceState, bots: List<Bot>, folders: List<String>, onDone: () -> Unit) {
    var newFolder by remember(bots.map { it.id }) { mutableStateOf("") }
    val title = if (bots.size == 1) "Move ${bots[0].name} to folder" else "Move ${bots.size} bots to folder"
    val ids = bots.map { it.id }
    val current = bots.mapNotNull { it.section }.distinct().singleOrNull()
    GlassDialog(
        title,
        onDismiss = onDone,
        confirm = DialogAction("Create & move", "home.move.create", enabled = newFolder.isNotBlank()) {
            ws.moveToFolder(ids, newFolder.trim())
            onDone()
        },
        dismiss = DialogAction("Cancel") { onDone() },
        tag = "home.move.dialog",
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (bots.any { it.section != null }) TextButton(onClick = { ws.moveToFolder(ids, null); onDone() }) { Text("Remove from folder") }
            (folders + state.sections).distinct().forEach { name ->
                TextButton(onClick = { ws.moveToFolder(ids, name); onDone() }) { Text(if (current == name) "$name (current)" else name) }
            }
            DialogField(newFolder, { newFolder = it.take(60) }, "New folder name")
        }
    }
}

/** Renames a folder through `PATCH /api/sidebar-sections`, keeping its place in the order. */
@Composable
fun RenameFolderDialog(ws: Workspace, name: String, order: List<String>, saveOrder: (List<String>) -> Unit, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var text by remember(name) { mutableStateOf(name) }
    val next = text.trim()
    GlassDialog(
        "Rename folder",
        onDismiss = onDone,
        confirm = DialogAction("Rename", "home.folder.rename.save", enabled = next.isNotEmpty() && next != name && next.length <= 60) {
            onDone()
            scope.launch {
                runCatching { ws.client?.renameSection(name, next) ?: error("Not connected") }
                    .onSuccess {
                        if (name in order) saveOrder(order.map { if (it == name) next else it })
                        ws.refresh()
                    }
                    .onFailure { snackbar.showSnackbar(folderError(it, "Couldn't rename $name")) }
            }
        },
        dismiss = DialogAction("Cancel") { onDone() },
        tag = "home.folder.rename.dialog",
    ) { DialogField(text, { text = it.take(60) }, "Folder name") }
}

/** Deletes a folder (`DELETE /api/sidebar-sections`); its chats stay, in no folder. */
@Composable
fun DeleteFolderDialog(ws: Workspace, name: String, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    GlassDialog(
        "Delete $name?",
        "Its chats stay, outside any folder. This changes the folder on every device.",
        onDismiss = onDone,
        confirm = DialogAction("Delete", "home.folder.delete.confirm", destructive = true) {
            onDone()
            scope.launch {
                runCatching { ws.client?.deleteSection(name) ?: error("Not connected") }
                    .onSuccess { ws.refresh() }
                    .onFailure { snackbar.showSnackbar(folderError(it, "Couldn't delete $name")) }
            }
        },
        dismiss = DialogAction("Cancel") { onDone() },
        tag = "home.folder.delete.dialog",
    )
}

private fun folderError(e: Throwable, fallback: String): String =
    ((e as? bot.openbot.nativeapp.protocol.HttpError)?.answer as? kotlinx.serialization.json.JsonObject)?.let { (it["error"] as? kotlinx.serialization.json.JsonPrimitive)?.content }
        ?: fallback

/**
 * How a home row comes, goes and moves: rows of a folder being opened fade in as the rows below spring down to make room,
 * and fade out quickly as it closes. Reduced motion places them at once.
 */
@Composable
fun LazyItemScope.homeItem(): Modifier {
    val still = LocalDusk.current.reducedMotion
    return if (still) Modifier.animateItem(null, null, null)
    else Modifier.animateItem(fadeInSpec = Motion.effects(false), placementSpec = Motion.offset(false), fadeOutSpec = Motion.effectsFast(false))
}
