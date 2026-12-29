package bot.openbot.nativeapp.ui.home

import bot.openbot.nativeapp.ui.theme.tint
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Inbox
import androidx.compose.material.icons.rounded.DragHandle
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import bot.openbot.nativeapp.data.WorkspaceState
import bot.openbot.nativeapp.protocol.FolderMoves
import bot.openbot.nativeapp.protocol.HomeLayout
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.avatar.RoomAvatar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.theme.Motion
import bot.openbot.nativeapp.ui.theme.motion
import kotlin.math.roundToInt

private val RowHeight = 64.dp

/**
 * One group being reordered: the order so far, and the row under the finger with how far it has travelled. [limit] says
 * how far a key may go from where it is (a room never leaves its folder); [baseline] is the order when the row was lifted.
 */
@Stable
class ReorderState(keys: List<String>, private val limit: (order: List<String>, key: String, by: Int) -> Int = { _, _, by -> by }) {
    var order by mutableStateOf(keys)
        private set
    var lifted by mutableStateOf<String?>(null)
        private set
    var offset by mutableFloatStateOf(0f)
        private set
    var baseline: List<String> = keys
        private set

    fun move(key: String, by: Int): Int {
        val from = order.indexOf(key)
        if (from < 0) return 0
        val to = (from + limit(order, key, by)).coerceIn(0, order.lastIndex)
        if (to == from) return 0
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        return to - from
    }

    fun lift(key: String) { lifted = key; offset = 0f; baseline = order }

    /** Follows the finger and returns how many places the row moved; a row held back by [limit] stays near its slot. */
    fun drag(key: String, dy: Float, rowPx: Float): Int {
        offset += dy
        val wanted = (offset / rowPx).roundToInt()
        val moved = move(key, wanted)
        if (moved != 0) offset -= moved * rowPx
        if (moved != wanted) offset = offset.coerceIn(-0.45f * rowPx, 0.45f * rowPx)
        return moved
    }

    fun drop() { lifted = null; offset = 0f }

    /** The folder the lifted row is in now, in an organize list (null: none, or no row lifted). */
    fun liftedFolder(): String? {
        val key = lifted ?: return null
        return FolderMoves.folders(order)[key]
    }

    companion object {
        /** Organizing chats among folders: a room keeps its folder, and nothing goes above the first header. */
        fun organizing(keys: List<String>) = ReorderState(keys) { order, key, by ->
            FolderMoves.clamp(order, key, by, fixed = key.startsWith(HomeLayout.ROOM))
        }
    }
}

@Composable
private fun ReorderHead(title: String, onDone: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 6.dp).testTag("home.reorder"), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
        TextButton(onClick = onDone, modifier = Modifier.testTag("home.reorder.done")) { Text("Done") }
    }
}

private fun LazyListScope.head(title: String, onDone: () -> Unit) = item(key = "reorder-head") { ReorderHead(title, onDone) }

/**
 * The group's rows, in place of its tiles or list, each picked up by a long press anywhere on it or straight away by its
 * handle; the others spring aside and the order is saved when the row is let go.
 */
fun LazyListScope.reorderRows(
    title: String,
    entries: List<ChatEntry>,
    state: WorkspaceState,
    reorder: ReorderState,
    onOrder: (List<String>) -> Unit,
    onDone: () -> Unit,
) {
    head(title, onDone)
    val byKey = entries.associateBy { it.key }
    items(reorder.order.filter { it in byKey }, key = { "reorder/$it" }) { key ->
        DragRow(key, entry = byKey.getValue(key), state = state, reorder = reorder, onDrop = { onOrder(reorder.order) }, modifier = slot(reorder, key))
    }
}

/**
 * Every chat under its folder's header, to move chats among folders as well as reorder them. A bot dragged past a header
 * joins that folder when it is let go; a room stays in its own (the workspace keeps rooms' folders itself). The header
 * the lifted row now sits under lights up, and crossing into another folder ticks a firmer haptic.
 */
fun LazyListScope.organizeRows(
    entries: List<ChatEntry>,
    state: WorkspaceState,
    reorder: ReorderState,
    onDrop: (before: List<String>, after: List<String>) -> Unit,
    onDone: () -> Unit,
) {
    head("Drag chats to reorder or move between folders", onDone)
    val byKey = entries.associateBy { it.key }
    items(reorder.order.filter { FolderMoves.isHeader(it) || it in byKey }, key = { "organize/$it" }) { key ->
        if (FolderMoves.isHeader(key)) {
            val name = key.removePrefix(FolderMoves.HEADER).ifEmpty { null }
            FolderDropHeader(name, active = reorder.lifted != null && reorder.liftedFolder() == name, modifier = slot(reorder, key))
        } else {
            DragRow(key, entry = byKey.getValue(key), state = state, reorder = reorder, onDrop = { onDrop(reorder.baseline, reorder.order) }, modifier = slot(reorder, key), organizing = true)
        }
    }
}

/** The folders themselves, dragged into the order the home (and the desktop sidebar, where it syncs) shows them in. */
fun LazyListScope.folderRows(
    folders: List<Pair<String, Int>>,
    reorder: ReorderState,
    onOrder: (List<String>) -> Unit,
    onDone: () -> Unit,
) {
    head("Drag to reorder folders", onDone)
    val counts = folders.toMap()
    items(reorder.order.filter { it in counts }, key = { "folders/$it" }) { name ->
        DragRow(name, entry = null, state = null, reorder = reorder, onDrop = { onOrder(reorder.order) }, modifier = slot(reorder, name), folderCount = counts.getValue(name))
    }
}

/** Rows not under the finger spring into their new slots; the lifted one follows the finger exactly. */
@Composable
private fun LazyItemScope.slot(reorder: ReorderState, key: String): Modifier {
    val m = motion
    return Modifier.animateItem(fadeInSpec = null, placementSpec = if (reorder.lifted == key || m.still) null else Motion.offset(false), fadeOutSpec = null)
}

@Composable
private fun DragRow(
    key: String,
    entry: ChatEntry?,
    state: WorkspaceState?,
    reorder: ReorderState,
    onDrop: () -> Unit,
    modifier: Modifier,
    organizing: Boolean = false,
    folderCount: Int = 0,
) {
    val haptic = rememberHaptic()
    val scheme = MaterialTheme.colorScheme
    val m = motion
    val rowPx = with(LocalDensity.current) { RowHeight.toPx() }
    val lifted = reorder.lifted == key
    val grow by animateFloatAsState(if (lifted && !m.still) Motion.LiftScale else 1f, m.spatialFast(), label = "lift")
    val raise by animateDpAsState(if (lifted) 10.dp else 0.dp, m.dp, label = "raise")
    val ground by animateColorAsState(if (lifted) scheme.surfaceContainerHighest else Color.Transparent, m.effects(), label = "liftGround")
    val name = when (entry) {
        is ChatEntry.OfBot -> entry.bot.name
        is ChatEntry.OfRoom -> entry.room.name.ifBlank { "Room" }
        null -> key
    }
    val rowShape = RoundedCornerShape(22.dp)

    suspend fun PointerInputScope.follow(afterLongPress: Boolean) {
        val start = { _: Offset -> reorder.lift(key); haptic(Haptic.LONG) }
        val end = { reorder.drop(); haptic(Haptic.CONFIRM); onDrop() }
        val step = { change: PointerInputChange, delta: Offset ->
            change.consume()
            val before = if (organizing) reorder.liftedFolder() else null
            if (reorder.drag(key, delta.y, rowPx) != 0) {
                // a firmer tick when the row crosses into another folder
                haptic(if (organizing && reorder.liftedFolder() != before) Haptic.CONFIRM else Haptic.TAP)
            }
        }
        if (afterLongPress) detectDragGesturesAfterLongPress(start, end, end, step)
        else detectDragGestures(start, end, end, step)
    }

    Row(
        modifier.fillMaxWidth().height(RowHeight).zIndex(if (lifted) 1f else 0f)
            .padding(horizontal = 12.dp)
            .graphicsLayer {
                translationY = if (lifted) reorder.offset else 0f
                scaleX = grow
                scaleY = grow
                shadowElevation = raise.toPx()
                shape = rowShape
                clip = lifted
            }
            .background(ground, rowShape)
            .pointerInput(key) { follow(afterLongPress = true) }
            .semantics {
                customActions = listOf(
                    CustomAccessibilityAction("Move up") { (reorder.move(key, -1) != 0).also { if (it) onDrop() } },
                    CustomAccessibilityAction("Move down") { (reorder.move(key, 1) != 0).also { if (it) onDrop() } },
                )
            }
            .testTag(if (entry == null) "reorder.folder.$name" else "reorder.$name"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Spacer(Modifier.width(if (organizing) 28.dp else 12.dp))
        when (entry) {
            is ChatEntry.OfBot -> BotAvatar(entry.bot.name, entry.bot.body, entry.bot.tint, 44.dp)
            is ChatEntry.OfRoom -> RoomAvatar(entry.room.memberIds.mapNotNull { id -> state?.bots?.firstOrNull { it.id == id } }, 44.dp, room = entry.room)
            null -> Box(Modifier.size(44.dp).background(scheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Folder, null, tint = scheme.onSecondaryContainer)
            }
        }
        Spacer(Modifier.width(14.dp))
        Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        if (entry == null) Text(if (folderCount == 1) "1 chat" else "$folderCount chats", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant)
        Icon(
            Icons.Rounded.DragHandle, "Drag $name",
            Modifier.size(56.dp).pointerInput(key) { follow(afterLongPress = false) }.padding(16.dp)
                .testTag(if (entry == null) "reorder.folder.handle.$name" else "reorder.handle.$name"),
            tint = scheme.onSurfaceVariant,
        )
    }
}

/** A folder's header while chats are organized: where a dragged bot lands. It lights up while the lifted row is under it. */
@Composable
private fun FolderDropHeader(name: String?, active: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val m = motion
    val ground by animateColorAsState(if (active) scheme.primaryContainer else scheme.surfaceContainer.copy(alpha = 0.6f), m.effects(), label = "dropGround")
    val tint by animateColorAsState(if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant, m.effects(), label = "dropTint")
    val grow by animateFloatAsState(if (active && !m.still) 1.02f else 1f, m.spatialFast(), label = "dropGrow")
    Row(
        modifier.fillMaxWidth().height(RowHeight).padding(horizontal = 12.dp, vertical = 6.dp)
            .graphicsLayer { scaleX = grow; scaleY = grow }
            .background(ground, RoundedCornerShape(18.dp))
            .padding(horizontal = 16.dp)
            .testTag("organize.folder.${name.orEmpty()}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (name == null) Icons.Outlined.Inbox else Icons.Rounded.Folder, null, Modifier.size(20.dp), tint = tint)
        Spacer(Modifier.width(12.dp))
        Text(name ?: "Not in a folder", style = MaterialTheme.typography.titleSmall, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}
