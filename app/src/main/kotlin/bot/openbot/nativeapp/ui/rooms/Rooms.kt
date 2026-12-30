package bot.openbot.nativeapp.ui.rooms

import bot.openbot.nativeapp.ui.theme.tint
import bot.openbot.nativeapp.ui.home.mood
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.Responder
import bot.openbot.nativeapp.protocol.Room
import bot.openbot.nativeapp.protocol.responder
import bot.openbot.nativeapp.protocol.bulletin
import bot.openbot.nativeapp.protocol.deleteRoom
import bot.openbot.nativeapp.protocol.description
import bot.openbot.nativeapp.protocol.patchRoomFull
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.avatar.RoomAvatar
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.rememberHaptic
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

private enum class Mode(val label: String, val detail: String, val icon: ImageVector, val tag: String) {
    Auto("OpenBot picks", "Each message goes to the member best placed to answer it", Icons.Rounded.AutoAwesome, "mode.auto"),
    Everyone("Everyone answers", "Every member replies, side by side", Icons.Rounded.Groups, "mode.everyone"),
    Mentions("Only who you @mention", "Members stay quiet until a message names them", Icons.Rounded.AlternateEmail, "mode.mentions"),
    Lead("One lead", "One member answers and hands parts to the others", Icons.Rounded.Star, "mode.lead");

    companion object {
        fun of(responder: Responder?): Mode = when (responder) {
            Responder.Everyone -> Everyone
            Responder.Mentions -> Mentions
            is Responder.Member -> Lead
            Responder.Auto, null -> Auto
        }
    }
}

/** How a room's members take turns: the four ways the workspace offers, and who leads when one does. */
@Composable
fun ModePicker(responder: Responder, members: List<Bot>, enabled: Boolean, onPick: (Responder) -> Unit) {
    val haptic = rememberHaptic()
    val scheme = MaterialTheme.colorScheme
    val current = Mode.of(responder)
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Mode.entries.forEach { mode ->
            val on = mode == current
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp))
                    .background(if (on) scheme.secondaryContainer else scheme.surfaceContainerHigh)
                    .clickable(enabled = enabled && members.isNotEmpty(), role = Role.RadioButton) {
                        haptic(Haptic.TAP)
                        onPick(
                            when (mode) {
                                Mode.Auto -> Responder.Auto
                                Mode.Everyone -> Responder.Everyone
                                Mode.Mentions -> Responder.Mentions
                                Mode.Lead -> (responder as? Responder.Member)?.takeIf { r -> members.any { it.id == r.botId } }
                                    ?: Responder.Member(members.first().id, leader = true)
                            },
                        )
                    }
                    .semantics { selected = on }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag(mode.tag),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(mode.icon, null, tint = if (on) scheme.onSecondaryContainer else scheme.onSurfaceVariant)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(mode.label, style = MaterialTheme.typography.titleSmall, color = if (on) scheme.onSecondaryContainer else scheme.onSurface)
                    Text(mode.detail, style = MaterialTheme.typography.bodySmall, color = if (on) scheme.onSecondaryContainer.copy(alpha = 0.8f) else scheme.onSurfaceVariant)
                }
                if (on) Icon(Icons.Rounded.Check, null, tint = scheme.onSecondaryContainer)
            }
        }
        val lead = responder as? Responder.Member
        if (lead != null && members.size > 1) {
            Text("Who leads", style = MaterialTheme.typography.labelLarge, color = scheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp, top = 6.dp))
            MemberChips(members, setOf(lead.botId), enabled, tagPrefix = "mode.lead.") { id ->
                haptic(Haptic.TAP)
                onPick(Responder.Member(id, leader = true))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MemberChips(bots: List<Bot>, chosen: Set<String>, enabled: Boolean, tagPrefix: String, onToggle: (String) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        bots.forEach { bot ->
            val on = bot.id in chosen
            Row(
                Modifier.clip(CircleShape)
                    .background(if (on) scheme.primaryContainer else scheme.surfaceContainerHigh)
                    .border(if (on) 2.dp else 0.dp, if (on) scheme.primary else scheme.surfaceContainerHigh, CircleShape)
                    .clickable(enabled = enabled, role = Role.Checkbox) { onToggle(bot.id) }
                    .semantics { selected = on }
                    .padding(start = 4.dp, end = 14.dp, top = 4.dp, bottom = 4.dp)
                    .testTag(tagPrefix + bot.name),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BotAvatar(bot.name, bot.body, bot.tint, 32.dp)
                Spacer(Modifier.width(8.dp))
                Text(bot.name, style = MaterialTheme.typography.labelLarge, color = if (on) scheme.onPrimaryContainer else scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

private fun refusal(e: Exception): String = when (e) {
    is HttpError -> (e.answer as? JsonObject)?.str("error") ?: "The workspace refused (${e.status})"
    else -> e.message ?: "Couldn't reach the workspace"
}

/** Makes a room from [preselected] or any other bots: a name, its members and how they take turns. */
@Composable
fun NewRoomSheet(ws: Workspace, bots: List<Bot>, preselected: Set<String>, onDismiss: () -> Unit, onCreated: (Room) -> Unit) {
    var name by remember { mutableStateOf("") }
    var chosen by remember { mutableStateOf(preselected.filter { id -> bots.any { it.id == id } }.toSet()) }
    var responder by remember { mutableStateOf<Responder>(Responder.Auto) }
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    val members = bots.filter { it.id in chosen }
    GlassSheet(onDismiss, tag = "room.new") { sheet ->
        Column(Modifier.fillMaxWidth().heightIn(max = 640.dp).verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
            Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoomAvatar(members, 44.dp)
                Spacer(Modifier.width(14.dp))
                Text("New room", style = MaterialTheme.typography.titleLarge)
            }
            OutlinedTextField(
                name, { name = it.take(100).replace("\n", " ") }, singleLine = true,
                placeholder = { Text(members.take(3).joinToString { it.name }.ifEmpty { "Room name" }) },
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).testTag("room.name"),
            )
            Text("Members", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 24.dp, top = 8.dp, bottom = 8.dp))
            Box(Modifier.padding(horizontal = 16.dp)) {
                MemberChips(bots, chosen, enabled = !working, tagPrefix = "room.member.") { id ->
                    haptic(Haptic.TAP)
                    chosen = if (id in chosen) chosen - id else chosen + id
                    val r = responder
                    if (r is Responder.Member && r.botId !in chosen) responder = Responder.Auto
                }
            }
            Text("Who answers", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 24.dp, top = 18.dp, bottom = 8.dp))
            ModePicker(responder, members, enabled = !working) { responder = it }
            failed?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }
            Spacer(Modifier.height(12.dp))
            Button(
                onClick = {
                    working = true
                    failed = null
                    scope.launch {
                        try {
                            val room = ws.createRoom(name, bots.filter { it.id in chosen }.map { it.id }, responder)
                            if (room != null) {
                                haptic(Haptic.CONFIRM)
                                sheet.close { onCreated(room) }
                            } else failed = "The workspace didn't make the room"
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            failed = refusal(e)
                        } finally {
                            working = false
                        }
                    }
                },
                enabled = chosen.size >= 2 && !working,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(52.dp).testTag("room.create"),
            ) { Text(if (chosen.size < 2) "Pick two bots or more" else if (working) "Making the room…" else "Create room") }
        }
    }
}

/** A room's members and how they take turns; changing it needs an admin phone, as the workspace requires. */
@Composable
fun RoomSheet(
    ws: Workspace,
    room: Room,
    members: List<Bot>,
    canEdit: Boolean,
    onDismiss: () -> Unit,
    allBots: List<Bot> = members,
    onDeleted: () -> Unit = onDismiss,
) {
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    var name by remember(room.id, room.name) { mutableStateOf(room.name) }
    var desc by remember(room.id, room.description) { mutableStateOf(room.description) }
    var bulletinText by remember(room.id, room.bulletin) { mutableStateOf(room.bulletin) }
    var chosenIds by remember(room.id, room.memberIds) { mutableStateOf(room.memberIds.toSet()) }
    var confirmDelete by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf<String?>(null) }
    val changed = name.trim() != room.name || desc != room.description || bulletinText != room.bulletin || chosenIds != room.memberIds.toSet()

    GlassSheet(onDismiss, tag = "room.sheet") { sheet ->
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).verticalScroll(rememberScrollState()).padding(bottom = 20.dp)) {
            Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoomAvatar(members, 52.dp, room = room)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(room.name.ifBlank { members.joinToString { it.name } }, style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (members.size == 1) "1 bot" else "${members.size} bots", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (canEdit) {
                OutlinedTextField(
                    name, { name = it.take(100) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    label = { Text("Room name") }, singleLine = true, shape = RoundedCornerShape(18.dp),
                )
                OutlinedTextField(
                    desc, { desc = it.take(500) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    label = { Text("Description") }, singleLine = true, shape = RoundedCornerShape(18.dp),
                )
                OutlinedTextField(
                    bulletinText, { bulletinText = it.take(12_000) }, Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    label = { Text("Shared bulletin") }, minLines = 2, maxLines = 5, shape = RoundedCornerShape(18.dp),
                )
            } else if (room.bulletin.isNotBlank()) {
                Text("Bulletin", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 24.dp, top = 8.dp))
                Text(room.bulletin, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp))
            }

            Text("Who answers", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 24.dp, top = 12.dp, bottom = 8.dp))
            var requested by remember(room.id, room.responder) { mutableStateOf<Responder?>(null) }
            var savingMode by remember(room.id) { mutableStateOf(false) }
            var feedback by remember(room.id, room.responder) { mutableStateOf<String?>(null) }
            ModePicker(requested ?: room.responder ?: Responder.Auto, members, enabled = canEdit && !savingMode) { next ->
                val previous = requested
                requested = next
                savingMode = true
                feedback = "Saving…"
                ws.patchRoom(room.id, responder = next) { accepted, queued ->
                    savingMode = false
                    if (!accepted) requested = previous
                    feedback = when {
                        !accepted -> "Couldn’t change who answers. Check your room permissions and try again."
                        queued -> "Your selection takes effect after this turn."
                        else -> null
                    }
                }
            }
            feedback?.let { Text(it, Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            if (!canEdit) Text(
                "Only a phone paired with admin rights can change this.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )

            Text("Members", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 8.dp))
            if (canEdit && allBots.size > 1) {
                Box(Modifier.padding(horizontal = 16.dp)) {
                    MemberChips(allBots, chosenIds, enabled = !saving, tagPrefix = "room.edit.member.") { id ->
                        val next = if (id in chosenIds) chosenIds - id else chosenIds + id
                        if (next.size >= 2) chosenIds = next
                    }
                }
            } else {
                val live by ws.state.collectAsStateWithLifecycle()
                members.forEach { bot ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        BotAvatar(bot.name, bot.body, bot.tint, 40.dp, mood = bot.mood(live))
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(bot.name, style = MaterialTheme.typography.titleMedium)
                            if (bot.description.isNotBlank()) Text(bot.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        val lead = room.responder as? Responder.Member
                        if (lead?.botId == bot.id) Icon(Icons.Rounded.Star, "Leads", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
                    }
                }
            }
            err?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp)) }
            if (canEdit && changed) {
                Button(
                    enabled = !saving && chosenIds.size >= 2,
                    onClick = {
                        saving = true; err = null
                        scope.launch {
                            try {
                                ws.client?.patchRoomFull(
                                    roomId = room.id,
                                    name = name.trim(),
                                    description = desc,
                                    bulletin = bulletinText,
                                    memberIds = allBots.filter { it.id in chosenIds }.map { it.id },
                                )
                                haptic(Haptic.CONFIRM)
                                sheet.close(onDismiss)
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { err = refusal(e) }
                            finally { saving = false }
                        }
                    },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp).testTag("room.save"),
                ) { Text(if (saving) "Saving…" else "Save changes") }
            }
            if (canEdit) {
                OutlinedButton(
                    enabled = !saving,
                    onClick = { confirmDelete = true },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).testTag("room.delete"),
                ) {
                    Icon(Icons.Rounded.Delete, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Delete room")
                }
            }
        }
    }
    if (confirmDelete) {
        GlassDialog(
            "Delete ${room.name.ifBlank { "this room" }}?",
            "The room and its conversation history will be permanently removed.",
            onDismiss = { confirmDelete = false },
            confirm = DialogAction("Delete", "room.delete.confirm", destructive = true) {
                confirmDelete = false
                saving = true
                scope.launch {
                    try {
                        ws.client?.deleteRoom(room.id)
                        onDeleted()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { err = refusal(e) }
                    finally { saving = false }
                }
            },
            dismiss = DialogAction("Cancel") { confirmDelete = false },
        )
    }
}
