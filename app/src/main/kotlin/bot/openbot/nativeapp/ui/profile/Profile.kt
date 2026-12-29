package bot.openbot.nativeapp.ui.profile

import io.github.ichiro786.openbotnative.data.openbot.AgentTask
import io.github.ichiro786.openbotnative.data.openbot.targetId
import bot.openbot.nativeapp.ui.theme.tint
import bot.openbot.nativeapp.data.AgentAvatar
import bot.openbot.nativeapp.data.Link
import bot.openbot.nativeapp.ui.chat.ThreadsSheet
import bot.openbot.nativeapp.ui.editors.AgentLook
import io.github.ichiro786.openbotnative.data.openbot.AGENT_COLORS
import io.github.ichiro786.openbotnative.data.openbot.Identity
import io.github.ichiro786.openbotnative.data.openbot.integrationError
import io.github.ichiro786.openbotnative.data.openbot.operationId
import io.github.ichiro786.openbotnative.data.openbot.string
import io.github.ichiro786.openbotnative.data.openbot.text
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material3.TextButton
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import bot.openbot.nativeapp.ui.theme.Cookie9
import bot.openbot.nativeapp.ui.theme.mix
import bot.openbot.nativeapp.ui.theme.LocalOpenBot
import bot.openbot.nativeapp.ui.avatar.Mood
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.automirrored.rounded.MenuBook
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Star
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.RecordVoiceOver
import bot.openbot.nativeapp.protocol.cwdPath
import bot.openbot.nativeapp.protocol.voiceId
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.StarOutline
import androidx.compose.ui.platform.LocalContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.result.PickVisualMediaRequest
import android.graphics.ImageDecoder
import bot.openbot.nativeapp.ui.chat.decodePhoto
import bot.openbot.nativeapp.protocol.connectorGrants
import bot.openbot.nativeapp.protocol.exportBotPreset
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import bot.openbot.nativeapp.ui.common.DialogAction
import bot.openbot.nativeapp.ui.common.GlassDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.avatar.Avatars
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.platform.widgets
import bot.openbot.nativeapp.ui.common.LocalTeam
import bot.openbot.nativeapp.ui.common.TeamFace
import bot.openbot.nativeapp.ui.common.SaveDocument
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.avatar.PixelSprite
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.common.whenText
import bot.openbot.nativeapp.ui.home.mood
import bot.openbot.nativeapp.ui.theme.BotColors
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val APPROVAL = listOf("ask" to "Ask", "auto" to "Auto", "full" to "Full access")

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BodyChoices(selected: String?, color: String?, onPick: (String) -> Unit) {
    val current = Avatars.body(selected)
    FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Avatars.bodies.forEach { body ->
            val chosen = body == current
            Column(
                Modifier.width(68.dp).clip(RoundedCornerShape(18.dp))
                    .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainer)
                    .clickable(role = Role.RadioButton) { onPick(body) }
                    .semantics { this.selected = chosen }
                    .padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                PixelSprite(body, BotColors.of(color), Modifier.size(36.dp))
                Text(Avatars.name(body), style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ProfileScreen(model: AppModel, botId: String, onBack: () -> Unit, openRoutines: () -> Unit, openChat: (String?) -> Unit, openAgent: (String) -> Unit, onDeleted: () -> Unit = onBack, onDuplicated: (String) -> Unit = {}, openCall: (String?) -> Unit = {}, openBrowser: (String?) -> Unit = {}) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return Loading(Modifier.fillMaxSize())
    val state by ws.state.collectAsStateWithLifecycle()
    if (!state.loaded) return Loading(Modifier.fillMaxSize())
    val bot = state.bots.firstOrNull { it.id == botId }
        ?: return Box(Modifier.fillMaxSize().statusBarsPadding()) {
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, Modifier.padding(12.dp))
            Empty("This bot is gone", "It was removed on the computer.", Modifier.align(Alignment.Center))
        }
    val haptic = rememberHaptic()
    fun patch(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) { haptic(Haptic.CONFIRM); ws.patchBot(bot.id, buildJsonObject(build)) }

    val tint = BotColors.of(bot.tint)
    val scheme = MaterialTheme.colorScheme
    val dark = LocalOpenBot.current.dark
    val wash = if (dark) mix(tint, scheme.background, 0.26f) else mix(tint, Color.White, 0.30f)
    val place = ws.saved.shown
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("profile")) {
        Column(Modifier.fillMaxWidth().background(Brush.verticalGradient(listOf(wash, scheme.background)))) {
        GlassTopBar("", onBack) {
            GlassIconButton(Icons.Rounded.PushPin, if (bot.pinned) "Unpin" else "Pin", { patch { put("pinned", !bot.pinned) } }, Modifier.testTag("profile.pin").graphicsLayer { alpha = if (bot.pinned) 1f else 0.6f })
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(176.dp).clip(Cookie9).background(if (dark) mix(tint, scheme.background, 0.40f) else mix(tint, Color.White, 0.34f)), contentAlignment = Alignment.Center) {
                val team by ws.integrations.collectAsStateWithLifecycle()
                androidx.compose.runtime.CompositionLocalProvider(LocalTeam provides team) {
                    TeamFace(bot, Modifier.size(176.dp)) {
                        PixelSprite(bot.body, tint, Modifier.size(104.dp), bot.mood(state), eyes = Color.White, smooth = true, identity = bot.id, followTouch = true)
                    }
                }
            }
            Spacer(Modifier.height(18.dp))
            Text(bot.name, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
            if (bot.title.isNotBlank()) Text(bot.title, style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant, textAlign = TextAlign.Center)
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.clip(CircleShape).background(scheme.surfaceContainerLowest).padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val mood = bot.mood(state)
                Box(Modifier.size(9.dp).background(when (mood) { Mood.Waiting -> scheme.tertiary; Mood.Working -> scheme.primary; Mood.Error -> scheme.error; Mood.Sleeping -> scheme.outline; else -> Color(0xFF1E9E5A) }, CircleShape))
                Spacer(Modifier.width(8.dp))
                Text(
                    when (mood) { Mood.Waiting -> "Needs you on $place"; Mood.Working -> "Working on $place"; Mood.Error -> "Not answering on $place"; Mood.Sleeping -> "Asleep on $place"; else -> "Idle on $place" },
                    style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.height(18.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = { openChat(null) }, Modifier.weight(1.3f).height(56.dp)) { Icon(Icons.AutoMirrored.Rounded.Chat, null); Spacer(Modifier.width(8.dp)); Text("Message", style = MaterialTheme.typography.titleSmall) }
                FilledTonalButton(onClick = { openCall(bot.threadId) }, Modifier.weight(1f).height(56.dp)) { Icon(Icons.Rounded.Call, null); Spacer(Modifier.width(8.dp)); Text("Call", maxLines = 1) }
            }
        }
        }

        if (ws.isOpenBot) {
            OpenBotProfile(ws, bot, state.link is Link.Online, openAgent, openRoutines, openBrowser, onDeleted, onDuplicated) { task ->
                model.openTask.value = bot.threadId to targetId(ws.saved.place.id, task.thread)
                openChat(bot.threadId)
            }
            return@Column
        }

        SectionLabel("Profile")
        ProfileFields(bot) { name, title, description ->
            patch { if (name != bot.name) put("name", name); if (title != bot.title) put("title", title); if (description != bot.description) put("description", description) }
        }

        SectionLabel("Agent")
        AgentRow("Model", bot.model?.model?.let { m -> listOfNotNull(m, bot.model?.effort).joinToString(" · ") } ?: "The engine's default", Icons.Rounded.Memory, "agent.row.model") { openAgent("model") }
        AgentRow("Instructions", "Personality and standing rules", Icons.Rounded.Psychology, "agent.row.instructions") { openAgent("instructions") }
        AgentRow("Memory", "What it keeps between conversations", Icons.AutoMirrored.Rounded.MenuBook, "agent.row.memory") { openAgent("memory") }
        AgentRow("Skills", "Playbooks it can follow", Icons.Rounded.Extension, "agent.row.skills") { openAgent("skills") }
        val grants = remember(bot.raw) { bot.connectorGrants() }
        AgentRow(
            "Connected apps",
            if (grants == null) "All connected workspace apps" else "${grants.values.count { it }} app${if (grants.values.count { it } == 1) "" else "s"} allowed",
            Icons.Rounded.Apps,
            "agent.row.apps",
        ) { openAgent("apps") }
        AgentRow("Voice", bot.voiceId ?: "Default voice & voice notes", Icons.Rounded.RecordVoiceOver, "agent.row.voice") { openAgent("voice") }
        AgentRow("Tools & permissions", bot.cwdPath.ifBlank { "Working folder, tool scope, permissions" }, Icons.Rounded.Build, "agent.row.advanced") { openAgent("advanced") }
        AgentRow("Routines", "Scheduled and repeating work", Icons.Rounded.Schedule, "agent.row.routines", openRoutines)

        SectionLabel("Colour")
        ColorChoices(bot.color, bot.id) { patch { put("color", it) } }

        SectionLabel("Look")
        BodyChoices(bot.body, bot.tint) { patch { put("mascotBody", it) } }

        SectionLabel("Notifications on this phone")
        NotifyRuleChoices(bot.id)

        SectionLabel("Approvals")
        val mode = bot.approvalMode ?: "full"
        val choices = APPROVAL + listOfNotNull(if (APPROVAL.none { it.first == mode }) mode to mode.replaceFirstChar { it.uppercase() } else null)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp)) {
            choices.forEachIndexed { index, (value, label) ->
                SegmentedButton(
                    selected = value == mode,
                    onClick = { if (value != mode) patch { put("approvalMode", value) } },
                    shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                ) { Text(label, maxLines = 1) }
            }
        }
        Text(
            when (mode) { "ask" -> "Asks before every action that changes something."; "auto" -> "The engine decides what is safe and asks about the rest."; "full" -> "Acts without asking."; else -> "Set on the computer." },
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp),
        )

        SectionLabel("Conversations")
        bot.tasks.filter { !it.hidden && !it.archived }.sortedByDescending { it.updatedAt }.take(12).forEach { task ->
            Row(
                Modifier.fillMaxWidth().clickable { openChat(task.threadId) }.padding(horizontal = 24.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(task.title.ifBlank { "Untitled conversation" }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(whenText(task.updatedAt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val scope = rememberCoroutineScope()
        val snackbar = LocalSnackbar.current
        fun toast(msg: String) { scope.launch { toast(msg) } }
        val context = LocalContext.current
        var busyAction by remember { mutableStateOf<String?>(null) }
        var confirmClear by remember { mutableStateOf(false) }
        var confirmDelete by remember { mutableStateOf(false) }
        val openTasks = remember(bot.tasks) { bot.tasks.filter { !it.hidden && !it.archived } }

        SectionLabel("Actions")
        AgentRow(
            title = if (bot.chiefOfStaff) "Remove Chief of Staff" else "Make Chief of Staff",
            value = if (bot.chiefOfStaff) "Coordinates the team and watches for stalled work" else "Let this bot coordinate other bots",
            icon = if (bot.chiefOfStaff) Icons.Rounded.Star else Icons.Rounded.StarOutline,
            tag = "profile.action.chief",
        ) {
            if (busyAction != null) return@AgentRow
            busyAction = "chief"
            haptic(Haptic.CONFIRM)
            scope.launch {
                try {
                    ws.setChiefOfStaff(bot.id, !bot.chiefOfStaff)
                    toast(if (!bot.chiefOfStaff) "${bot.name} is now Chief of Staff" else "${bot.name} is no longer Chief of Staff")
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(e.message ?: "Couldn't update Chief of Staff")
                } finally {
                    busyAction = null
                }
            }
        }
        AgentRow(
            title = if (busyAction == "duplicate") "Duplicating…" else "Duplicate bot",
            value = "Copy ${bot.name}'s look, instructions, and model",
            icon = Icons.Rounded.ContentCopy,
            tag = "profile.action.duplicate",
        ) {
            if (busyAction != null) return@AgentRow
            busyAction = "duplicate"
            haptic(Haptic.CONFIRM)
            scope.launch {
                try {
                    val copy = ws.duplicateBot(bot)
                    if (copy != null) {
                        toast("Created ${copy.name}")
                        onDuplicated(copy.id)
                    } else {
                        toast("Couldn't duplicate ${bot.name}")
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(e.message ?: "Couldn't duplicate ${bot.name}")
                } finally {
                    busyAction = null
                }
            }
        }
        AgentRow(
            title = if (busyAction == "export") "Exporting…" else "Share / export preset",
            value = "Save or share ${bot.name} as a .openbot.json package",
            icon = Icons.Rounded.Share,
            tag = "profile.action.export",
        ) {
            if (busyAction != null) return@AgentRow
            busyAction = "export"
            haptic(Haptic.CONFIRM)
            scope.launch {
                try {
                    val client = ws.client ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
                    val exported = client.exportBotPreset(listOf(bot.id), bot.name, bot.description)
                    val uri = withContext(Dispatchers.IO) {
                        val dir = File(context.cacheDir, "exports").apply { mkdirs() }
                        val file = File(dir, exported.filename)
                        file.writeText(exported.jsonText)
                        FileProvider.getUriForFile(context, "${context.packageName}.files", file)
                    }
                    val share = Intent(Intent.ACTION_SEND).apply {
                        type = "application/json"
                        putExtra(Intent.EXTRA_STREAM, uri)
                        putExtra(Intent.EXTRA_SUBJECT, "${bot.name} OpenBot preset")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    context.startActivity(Intent.createChooser(share, "Share ${bot.name} preset"))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    toast(e.message ?: "Couldn't export ${bot.name}")
                } finally {
                    busyAction = null
                }
            }
        }
        AgentRow(
            title = "Delete all conversations",
            value = if (openTasks.isEmpty()) "Start fresh" else "Remove ${openTasks.size} conversation${if (openTasks.size == 1) "" else "s"} and start fresh",
            icon = Icons.Rounded.DeleteSweep,
            tag = "profile.action.clear",
        ) {
            if (busyAction == null) confirmClear = true
        }
        if (!bot.defaultBot) {
            AgentRow(
                title = "Delete ${bot.name}",
                value = "Permanently remove this bot and its conversations",
                icon = Icons.Rounded.Delete,
                tag = "profile.action.delete",
            ) {
                if (busyAction == null) confirmDelete = true
            }
        }
        Spacer(Modifier.height(32.dp))

        if (confirmClear) GlassDialog(
            title = "Delete all conversations?",
            message = "Every conversation with ${bot.name} will be deleted so you can start fresh. Its instructions and memory stay.",
            onDismiss = { confirmClear = false },
            confirm = DialogAction("Delete all", "profile.clear.confirm", destructive = true) {
                confirmClear = false
                busyAction = "clear"
                haptic(Haptic.CONFIRM)
                scope.launch {
                    try {
                        val ids = openTasks.map { it.threadId }.ifEmpty { listOf(bot.threadId).filter { it.isNotBlank() } }
                        ws.deleteAllConversations(bot.id, ids)
                        toast("Deleted all conversations with ${bot.name}")
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast(e.message ?: "Couldn't delete conversations")
                    } finally {
                        busyAction = null
                    }
                }
            },
            dismiss = DialogAction("Cancel") { confirmClear = false },
            tag = "profile.clear",
        )

        if (confirmDelete) GlassDialog(
            title = "Delete ${bot.name}?",
            message = "This removes ${bot.name}, its conversations, and its memory from the workspace. This can't be undone.",
            onDismiss = { confirmDelete = false },
            confirm = DialogAction("Delete", "profile.delete.confirm", destructive = true) {
                confirmDelete = false
                busyAction = "delete"
                haptic(Haptic.CONFIRM)
                scope.launch {
                    try {
                        ws.deleteBot(bot.id)
                        toast("Deleted ${bot.name}")
                        onDeleted()
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast(e.message ?: "Couldn't delete ${bot.name}")
                    } finally {
                        busyAction = null
                    }
                }
            },
            dismiss = DialogAction("Cancel") { confirmDelete = false },
            tag = "profile.delete",
        )
    }
}

@Composable
private fun OpenBotProfile(
    ws: bot.openbot.nativeapp.data.Workspace,
    bot: Bot,
    online: Boolean,
    open: (String) -> Unit,
    routines: () -> Unit,
    browser: (String?) -> Unit,
    deleted: () -> Unit,
    duplicated: (String) -> Unit,
    thread: (AgentTask) -> Unit,
) {
    val peer by ws.integrations.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbar = LocalSnackbar.current
    var busy by remember(bot.id) { mutableStateOf(false) }
    var confirmDelete by remember(bot.id) { mutableStateOf(false) }
    var tasks by remember(bot.id) { mutableStateOf(false) }
    val duplicateOperation = remember(bot.id) { operationId() }
    fun save(change: suspend () -> Unit) {
        if (!online || busy) return
        busy = true
        scope.launch {
            try { change() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { snackbar.showSnackbar(integrationError(e)) }
            finally { busy = false }
        }
    }

    SectionLabel("Profile")
    if (android.os.Build.VERSION.SDK_INT >= 28) {
        val context = LocalContext.current
        var selected by remember(bot.id, peer) { mutableStateOf<android.net.Uri?>(null) }
        val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { selected = it }
        FilledTonalButton(enabled = online && !busy, modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(52.dp), onClick = {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }) { Text("Choose bot photo") }
        selected?.let { uri ->
            GlassDialog("Upload photo", "Replace ${bot.name}’s photo on this server?", { selected = null },
                DialogAction("Upload") {
                    selected = null
                    save {
                        val api = checkNotNull(peer).editors()
                        val jpeg = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                            val bitmap = decodePhoto(ImageDecoder.createSource(context.contentResolver, uri), 512)
                            val output = java.io.ByteArrayOutputStream()
                            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, output))
                            output.toByteArray()
                        }
                        api.uploadPhoto(bot.id, jpeg)
                        snackbar.showSnackbar("Photo saved on server")
                    }
                }, DialogAction("Cancel") { selected = null })
        }
    }
    ProfileFields(bot, openBot = true, enabled = online && !busy) { name, title, about ->
        save { checkNotNull(peer).editors().edit(bot.id, Identity(name, title, about)) }
    }

    SectionLabel("Agent")
    AgentRow("Model", bot.model?.model ?: "Server default", Icons.Rounded.Memory, "agent.row.model") { open("models") }
    AgentRow("Instructions", "Personality and standing rules", Icons.Rounded.Psychology, "agent.row.instructions") { open("instructions") }
    AgentRow("Memory", "What the bot keeps between conversations", Icons.AutoMirrored.Rounded.MenuBook, "agent.row.memory") { open("agent-memory") }
    AgentRow("Skills", "Installed playbooks", Icons.Rounded.Extension, "agent.row.skills") { open("agent-skills") }
    AgentRow("Connected apps", "Server connections and chat accounts", Icons.Rounded.Apps, "agent.row.apps") { open("apps") }
    AgentRow("Voice", "Live voice preference", Icons.Rounded.RecordVoiceOver, "agent.row.voice") { open("agent-voice") }
    AgentRow("Tools & permissions", "Workspace access and computer use", Icons.Rounded.Build, "agent.row.advanced") { open("agent-permissions") }
    AgentRow("Routines", "Scheduled and repeating work", Icons.Rounded.Schedule, "agent.row.routines", routines)
    AgentRow("Browser", "View this bot’s server tabs", Icons.Rounded.Language, "agent.row.browser") { browser(bot.threadId) }

    val original = remember(bot.body, bot.raw) {
        AgentAvatar.fromBody(bot.body)?.copy(
            hue = bot.raw["appearanceHue"]?.jsonPrimitive?.intOrNull,
            color = bot.raw.text("appearanceColor"),
        )
    }
    if (original != null) {
        var look by remember(bot.id, original) { mutableStateOf(original) }
        AgentLook(look, peer?.absent?.contains(AGENT_COLORS) != true, showPreview = false) { look = it }
        if (look != original) {
            Button(
                onClick = {
                    save { checkNotNull(peer).editors().edit(bot.id, Identity(bot.name, bot.title, bot.description), look, original) }
                },
                enabled = online && !busy,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).height(52.dp).testTag("profile.look.save"),
            ) { Text("Save look") }
        }
    }

    SectionLabel("Notifications on this phone")
    NotifyRuleChoices(bot.id)
    SectionLabel("Approvals")
    AgentRow("Approval settings", "Review the server’s policy for this bot", Icons.Rounded.Check, "profile.approvals") { open("agent-permissions") }
    SectionLabel("Conversations")
    AgentRow("Conversations", "Open and manage this bot’s tasks", Icons.AutoMirrored.Rounded.Chat, "profile.conversations") { tasks = true }
    if (tasks) ThreadsSheet(peer, bot.id, bot.name, { tasks = false }) { task -> tasks = false; thread(task) }

    SectionLabel("Actions")
    val prefs = LocalContext.current.widgets()
    val key = "chief:${ws.saved.place.id}"
    var chief by remember(key, bot.id) { mutableStateOf(prefs.getString(key, null) == bot.id) }
    SettingRow(if (chief) "Remove phone Chief of Staff" else "Make phone Chief of Staff",
        "Open this bot from Android Assistant on this server. No server permissions change.", onClick = {
            chief = !chief
            prefs.edit().putString(key, bot.id.takeIf { chief }).apply()
        })
    val version = remember(bot.avatarUrl) {
        runCatching { bot.avatarUrl?.let { android.net.Uri.parse(it).getQueryParameter("v") } }.getOrNull()
    }
    val current = peer
    if (online && version != null && current != null)
        SaveDocument("${bot.name}-avatar", "Download photo") { current.download(bot.id, version) }
    SaveDocument("${bot.name}.json", "Export profile preset") {
        buildJsonObject {
            put("name", bot.name)
            put("title", bot.title)
            put("description", bot.description)
            put("color", bot.color)
        }.toString().toByteArray()
    }
    AgentRow("Duplicate bot", "Copy its profile and settings", Icons.Rounded.ContentCopy, "profile.action.duplicate") {
        save { duplicated(checkNotNull(peer).editors().duplicate(bot.id, duplicateOperation).string("id")) }
    }
    AgentRow(if (bot.hidden) "Unarchive bot" else "Archive bot", "Manage where the bot appears on Home",
        Icons.Rounded.Archive, "profile.action.archive") { ws.setAgentHidden(bot.id, !bot.hidden) }
    AgentRow("Delete ${bot.name}", "Permanently remove this bot", Icons.Rounded.Delete, "profile.action.delete") {
        if (!busy) confirmDelete = true
    }
    if (confirmDelete) GlassDialog(
        title = "Delete ${bot.name}?",
        message = "This permanently removes the bot and its conversations from the server.",
        onDismiss = { confirmDelete = false },
        confirm = DialogAction("Delete", destructive = true, enabled = online) {
            confirmDelete = false
            save { ws.deleteBot(bot.id); deleted() }
        },
        dismiss = DialogAction("Cancel") { confirmDelete = false },
    )
    Spacer(Modifier.height(32.dp))
}

@Composable
private fun ProfileFields(bot: Bot, openBot: Boolean = false, enabled: Boolean = true, save: (String, String, String) -> Unit) {
    var name by rememberSaveable(bot.id, bot.name) { mutableStateOf(bot.name) }
    var title by rememberSaveable(bot.id, bot.title) { mutableStateOf(bot.title) }
    var description by rememberSaveable(bot.id, bot.description) { mutableStateOf(bot.description) }
    val changed = name.trim() != bot.name || title.trim() != bot.title || description != bot.description
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(name, { name = it.take(if (openBot) 80 else 100) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true, shape = RoundedCornerShape(24.dp), isError = name.isBlank())
        OutlinedTextField(title, { title = it.take(if (openBot) 120 else 200) }, Modifier.fillMaxWidth(), label = { Text("Title") }, singleLine = true, shape = RoundedCornerShape(24.dp))
        OutlinedTextField(description, { description = it.take(if (openBot) 2000 else 4000) }, Modifier.fillMaxWidth(), label = { Text("About") }, minLines = 2, maxLines = 6, shape = RoundedCornerShape(24.dp))
        if (changed) Button(onClick = { save(name.trim(), title.trim(), description) }, enabled = enabled && name.isNotBlank(), modifier = Modifier.align(Alignment.End)) { Text("Save") }
    }
}

@Composable
fun CreateBotScreen(model: AppModel, onBack: () -> Unit, created: (String) -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return Loading(Modifier.fillMaxSize())
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    fun toast(msg: String) { scope.launch { snackbar.showSnackbar(msg) } }
    var name by rememberSaveable { mutableStateOf("") }
    var color by rememberSaveable { mutableStateOf(BotColors.choices.random()) }
    var body by rememberSaveable { mutableStateOf(Avatars.bodies.random()) }
    var busy by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("create")) {
        GlassTopBar("New bot", onBack)
        Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
            BotAvatar(name.ifBlank { "New bot" }, body, color, 104.dp)
        }
        OutlinedTextField(
            name, { name = it.take(100) }, Modifier.fillMaxWidth().padding(horizontal = 20.dp).testTag("create.name"),
            label = { Text("Name") }, singleLine = true, shape = RoundedCornerShape(24.dp),
        )
        SectionLabel("Colour")
        ColorChoices(color) { color = it }
        SectionLabel("Look")
        BodyChoices(body, color) { body = it }
        Spacer(Modifier.height(20.dp))
        Button(
            onClick = {
                busy = true
                scope.launch {
                    try {
                        val bot = ws.createBot(name.trim(), color, body)
                        if (bot != null) created(bot.id) else toast("The workspace didn't create the bot")
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        toast(e.message ?: "Couldn't create the bot")
                    } finally {
                        busy = false
                    }
                }
            },
            enabled = name.isNotBlank() && !busy,
            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 16.dp),
            modifier = Modifier.align(Alignment.CenterHorizontally).testTag("create.submit"),
        ) {
            if (busy) LoadingIndicator(Modifier.size(20.dp)) else Text("Create ${name.trim().ifBlank { "bot" }}")
        }
        Spacer(Modifier.height(32.dp))
    }
}


/** All, only @mentions and asks, or muted: this phone's notification rule for one bot. */
@Composable
internal fun NotifyRuleChoices(botId: String) {
    val rule = bot.openbot.nativeapp.data.NoticeRules[botId]
    val scheme = MaterialTheme.colorScheme
    FlowRow(Modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("notify.rules"),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        bot.openbot.nativeapp.data.NotifyRule.entries.forEach { choice ->
            val chosen = choice == rule
            Box(
                Modifier.widthIn(min = 64.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp))
                    .background(if (chosen) scheme.secondaryContainer else scheme.surfaceContainer)
                    .clickable(role = Role.RadioButton) { bot.openbot.nativeapp.data.NoticeRules.set(botId, choice) }
                    .semantics { this.selected = chosen }
                    .padding(vertical = 12.dp, horizontal = 12.dp).testTag("notify.${choice.name}"),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    when (choice) { bot.openbot.nativeapp.data.NotifyRule.All -> "All"; bot.openbot.nativeapp.data.NotifyRule.Mentions -> "@mentions"; bot.openbot.nativeapp.data.NotifyRule.Muted -> "Muted" },
                    style = MaterialTheme.typography.labelLarge, maxLines = 1, softWrap = false,
                    color = if (chosen) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                )
            }
        }
    }
}
