package bot.openbot.nativeapp.ui.home

import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.automirrored.rounded.DriveFileMove
import androidx.compose.material.icons.rounded.GroupAdd
import androidx.compose.material.icons.rounded.MarkChatRead
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.HomeLayout
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.glass
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

enum class Reorder { Pinned, Chats, Folders }

/**
 * What the home list is doing besides listing: chats picked for one action, a group being reordered, a room being made;
 * and the rooms pinned on this phone, which the home's menus change.
 */
@Stable
class HomeControl(val swipeBots: Boolean = false) {
    var selected by mutableStateOf(setOf<String>())
        private set
    var reordering by mutableStateOf<Reorder?>(null)
    var newRoom by mutableStateOf<Set<String>?>(null)
    /** Bots being moved to a folder, from a bot's hold menu or the selection bar. */
    var moving by mutableStateOf<List<bot.openbot.nativeapp.protocol.Bot>?>(null)
    var renamingFolder by mutableStateOf<String?>(null)
    var deletingFolder by mutableStateOf<String?>(null)
    var folderCount by mutableStateOf(0)
    var allCollapsed by mutableStateOf(false)
    var collapseAll: (Boolean) -> Unit = {}
    var deletingBot by mutableStateOf<bot.openbot.nativeapp.protocol.Bot?>(null)
    var archiveBot: (bot.openbot.nativeapp.protocol.Bot, Boolean) -> Unit = { _, _ -> }
    var openProfile: (String) -> Unit = {}
    var pinnedRooms by mutableStateOf(setOf<String>())
    var pinnedCount by mutableStateOf(0)
    var chatCount by mutableStateOf(0)
    var pinRoom: (roomId: String, on: Boolean) -> Unit = { _, _ -> }
    val selecting get() = selected.isNotEmpty()

    fun toggle(key: String) {
        selected = if (key in selected) selected - key else selected + key
    }

    fun clear() {
        selected = emptySet()
    }
}

val LocalHome = staticCompositionLocalOf { HomeControl() }

/** The round mark at a row's end while chats are being picked. */
@Composable
fun SelectMark(picked: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Spacer(Modifier.width(10.dp))
    Box(
        Modifier.size(24.dp)
            .background(if (picked) scheme.primary else Color.Transparent, CircleShape)
            .border(2.dp, if (picked) scheme.primary else scheme.outline, CircleShape),
        contentAlignment = Alignment.Center,
    ) { if (picked) Icon(Icons.Rounded.Check, null, Modifier.size(16.dp), tint = scheme.onPrimary) }
}

/** Takes the place of the search bar while chats are picked: what can be done to all of them at once. */
@Composable
fun SelectionBar(ws: Workspace, state: WorkspaceState, control: HomeControl, modifier: Modifier = Modifier) {
    val haptic = rememberHaptic()
    val bots = state.bots.filter { HomeLayout.botKey(it.id) in control.selected }
    val rooms = state.rooms.filter { "room-${it.id}" in control.selected }
    val allPinned = (bots.isNotEmpty() || rooms.isNotEmpty()) && bots.all { it.pinned } && rooms.all { it.id in control.pinnedRooms }
    Box(modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.navigationBars).padding(start = 16.dp, end = 16.dp, bottom = 18.dp)) {
        Row(
            Modifier.fillMaxWidth().height(60.dp).glass(RoundedCornerShape(30.dp), style = LocalOpenBot.current.home).padding(start = 6.dp, end = 6.dp).testTag("select.bar"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = { control.clear() }, modifier = Modifier.testTag("select.close")) { Icon(Icons.Rounded.Close, "Stop picking") }
            Text("${control.selected.size} selected", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).testTag("select.count"))
            IconButton(onClick = {
                haptic(Haptic.CONFIRM)
                bots.forEach { ws.patchBot(it.id, buildJsonObject { put("pinned", JsonPrimitive(!allPinned)) }) }
                rooms.forEach { control.pinRoom(it.id, !allPinned) }
                control.clear()
            }, modifier = Modifier.testTag("select.pin")) { Icon(Icons.Rounded.PushPin, if (allPinned) "Unpin" else "Pin to the top") }
            IconButton(onClick = {
                haptic(Haptic.CONFIRM)
                bots.forEach { bot -> ws.markRead(bot.id, null, bot.threadId) }
                rooms.forEach { room -> ws.markRead(null, room.id, room.threadId) }
                control.clear()
            }, modifier = Modifier.testTag("select.read")) { Icon(Icons.Rounded.MarkChatRead, "Mark as read") }
            IconButton(enabled = bots.isNotEmpty() && rooms.isEmpty(), onClick = {
                control.moving = bots
                control.clear()
            }, modifier = Modifier.testTag("select.folder")) { Icon(Icons.AutoMirrored.Rounded.DriveFileMove, "Move to folder") }
            IconButton(enabled = bots.isNotEmpty() && rooms.isEmpty(), onClick = {
                control.newRoom = bots.map { it.id }.toSet()
                control.clear()
            }, modifier = Modifier.testTag("select.room")) { Icon(Icons.Rounded.GroupAdd, "New room with these") }
        }
    }
}
