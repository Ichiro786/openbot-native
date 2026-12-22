package bot.openbot.nativeapp.ui.profile

import androidx.activity.compose.BackHandler
import bot.openbot.nativeapp.ui.common.DialogAction
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material.icons.rounded.Add
import bot.openbot.nativeapp.ui.common.GlassSheet
import bot.openbot.nativeapp.protocol.arr
import bot.openbot.nativeapp.protocol.removeSkill
import bot.openbot.nativeapp.protocol.importSkills
import bot.openbot.nativeapp.protocol.writeSkill
import bot.openbot.nativeapp.protocol.SkillDraft
import bot.openbot.nativeapp.ui.common.GlassDialog
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import bot.openbot.nativeapp.ui.common.behindDetail
import bot.openbot.nativeapp.ui.common.predictivePage
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.AppModel
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.protocol.Bot
import bot.openbot.nativeapp.protocol.HttpError
import bot.openbot.nativeapp.protocol.Instance
import bot.openbot.nativeapp.protocol.ModelCatalog
import bot.openbot.nativeapp.protocol.ModelSelection
import bot.openbot.nativeapp.protocol.ReasoningControl
import bot.openbot.nativeapp.protocol.Skill
import bot.openbot.nativeapp.protocol.WorkspaceClient
import bot.openbot.nativeapp.protocol.cwdPath
import bot.openbot.nativeapp.protocol.memoryEnabled
import bot.openbot.nativeapp.protocol.outboundEnabled
import bot.openbot.nativeapp.protocol.readsOtherChats
import bot.openbot.nativeapp.protocol.str
import bot.openbot.nativeapp.protocol.toolScope
import bot.openbot.nativeapp.protocol.PluginKind
import bot.openbot.nativeapp.ui.settings.BotVoicePage
import bot.openbot.nativeapp.ui.settings.PluginIcon
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import bot.openbot.nativeapp.ui.LocalSnackbar
import bot.openbot.nativeapp.ui.common.Empty
import bot.openbot.nativeapp.ui.common.GlassIconButton
import bot.openbot.nativeapp.ui.common.GlassTopBar
import bot.openbot.nativeapp.ui.common.Haptic
import bot.openbot.nativeapp.ui.common.Loading
import bot.openbot.nativeapp.ui.common.LoadingIndicator
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.rememberHaptic
import bot.openbot.nativeapp.ui.chat.MarkdownText
import kotlinx.coroutines.launch
import bot.openbot.nativeapp.protocol.connectedApps
import bot.openbot.nativeapp.protocol.connectorCatalog
import bot.openbot.nativeapp.protocol.connectorGrants
import bot.openbot.nativeapp.protocol.setBotConnectorTools
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** The agent's settings pages, by [page]: model, instructions, memory or skills. */
@Composable
fun AgentPage(model: AppModel, botId: String, page: String, onBack: () -> Unit) {
    val workspace by model.workspace.collectAsStateWithLifecycle()
    val ws = workspace ?: return Loading(Modifier.fillMaxSize())
    val state by ws.state.collectAsStateWithLifecycle()
    val bot = state.bots.firstOrNull { it.id == botId }
        ?: return Box(Modifier.fillMaxSize()) {
            GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "Back", onBack, Modifier.padding(12.dp))
            Empty("This bot is gone", "It was removed on the computer.", Modifier.align(Alignment.Center))
        }
    when (page) {
        "model" -> ModelPage(ws, bot, onBack)
        "instructions" -> InstructionsPage(ws, bot, onBack)
        "memory" -> MemoryPage(ws, bot, onBack)
        "skills" -> SkillsPage(ws, bot, onBack)
        "apps" -> BotAppsPage(ws, bot, onBack)
        "voice" -> BotVoicePage(model, ws, bot, onBack)
        "advanced" -> BotAdvancedPage(ws, bot, onBack)
        else -> Box(Modifier.fillMaxSize()) { GlassTopBar("", onBack) }
    }
}

/** What a page has fetched: nothing yet, the answer, or why it failed. */
private sealed interface Load<out T> {
    data object Waiting : Load<Nothing>
    data class Ready<T>(val value: T) : Load<T>
    data class Failed(val reason: String) : Load<Nothing>
}

private fun reason(e: Exception) = when (e) {
    is HttpError -> (e.answer as? JsonObject)?.str("error") ?: if (e.status == 403) "Only the workspace's owner can change this" else "The workspace answered ${e.status}"
    else -> e.message ?: "Something went wrong"
}

@Composable
private fun <T> rememberLoad(ws: Workspace, key: Any, fetch: suspend (WorkspaceClient) -> T): Pair<Load<T>, () -> Unit> {
    var attempt by remember { mutableIntStateOf(0) }
    var load by remember(key) { mutableStateOf<Load<T>>(Load.Waiting) }
    LaunchedEffect(key, attempt, ws.client) {
        val client = ws.client
        if (client == null) { load = Load.Failed("${ws.saved.shown} isn't connected"); return@LaunchedEffect }
        load = Load.Waiting
        load = try { Load.Ready(fetch(client)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { Load.Failed(reason(e)) }
    }
    return load to { attempt += 1 }
}

@Composable
private fun <T> Loaded(load: Load<T>, retry: () -> Unit, content: @Composable (T) -> Unit) {
    AnimatedContent(load, transitionSpec = { fadeIn() togetherWith fadeOut() }, contentKey = { it::class }, label = "load") { current ->
        when (current) {
            Load.Waiting -> Box(Modifier.fillMaxWidth().padding(48.dp), contentAlignment = Alignment.Center) { LoadingIndicator() }
            is Load.Failed -> Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(current.reason, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = retry) { Text("Try again") }
            }
            is Load.Ready -> content(current.value)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelPage(ws: Workspace, bot: Bot, onBack: () -> Unit) {
    val (load, retry) = rememberLoad(ws, bot.id) { it.instances() }
    val snackbar = LocalSnackbar.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    var chosen by remember(bot.model) { mutableStateOf(bot.model ?: ModelSelection()) }
    fun save(next: ModelSelection) {
        haptic(Haptic.CONFIRM)
        val before = chosen
        chosen = next
        scope.launch {
            try {
                ws.client?.setModel(bot.id, bot.threadId, next) ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
                snackbar.showSnackbar("${bot.name} now uses ${next.model ?: "the default model"}")
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                chosen = before
                snackbar.showSnackbar(reason(e))
            }
        }
    }
    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("agent.model")) {
        GlassTopBar("Model", onBack, subtitle = bot.name)
        Loaded(load, retry) { instances: List<Instance> ->
            val catalog = remember(instances, chosen.instanceId) { ModelCatalog.filter(instances, chosen.instanceId) }
            val ready = catalog.ready
            LazyColumn(Modifier.fillMaxSize().testTag("model.list")) {
                val current = ready.firstOrNull { it.id == chosen.instanceId } ?: catalog.selectedIssue
                val reasoning = ModelCatalog.reasoningFor(current, chosen.model, chosen)
                if (reasoning != null) item(key = "thinking") { Column {
                    SectionLabel("Thinking")
                    FlowRow(Modifier.padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        when (reasoning) {
                            is ReasoningControl.Effort -> (listOf<String?>(null) + reasoning.levels).forEach { level ->
                                FilterChip(
                                    selected = chosen.effort == level,
                                    onClick = { if (chosen.effort != level) save(chosen.copy(effort = level, variant = null)) },
                                    label = { Text(ModelCatalog.shortReasoningLabel(level) ?: "Default") },
                                    modifier = Modifier.testTag("effort.${level ?: "default"}"),
                                )
                            }
                            is ReasoningControl.Variant -> (listOf<String?>(null) + reasoning.variants.map { it.id }).forEach { variantId ->
                                FilterChip(
                                    selected = chosen.variant == variantId,
                                    onClick = { if (chosen.variant != variantId) save(chosen.copy(variant = variantId, effort = null)) },
                                    label = { Text(ModelCatalog.shortReasoningLabel(variantId, reasoning.variants) ?: "Default") },
                                    modifier = Modifier.testTag("effort.${variantId ?: "default"}"),
                                )
                            }
                        }
                    }
                } }
                ready.forEach { instance ->
                    item(key = "i.${instance.id}") { Column {
                        SectionLabel(instance.name)
                        instance.accountSubtitle?.let { sub ->
                            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp))
                        }
                    } }
                    items(instance.models, key = { "m.${instance.id}.${it.id}" }) { m ->
                        val selected = chosen.instanceId == instance.id && chosen.model == m.id
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(20.dp))
                                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                                .selectable(selected, role = Role.RadioButton) { if (!selected) save(ModelCatalog.selectModel(chosen, instance, m)) }
                                .padding(horizontal = 16.dp, vertical = 14.dp)
                                .testTag("model.${m.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(m.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                                m.provider?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                            }
                            if (selected) Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                if (ready.isEmpty()) item { Empty("No installed providers ready", "Connect or sign in to an AI provider in Settings, then choose it here.", Modifier.fillMaxWidth()) }
                item { Spacer(Modifier.height(32.dp)) }
            }
        }
    }
}

@Composable
private fun InstructionsPage(ws: Workspace, bot: Bot, onBack: () -> Unit) {
    val (load, retry) = rememberLoad(ws, bot.id) { it.soul(bot.id) }
    val snackbar = LocalSnackbar.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    Column(Modifier.fillMaxSize().imePadding().navigationBarsPadding().testTag("agent.instructions")) {
        GlassTopBar("Instructions", onBack, subtitle = bot.name)
        Loaded(load, retry) { soul ->
            var text by remember(soul) { mutableStateOf(soul.text) }
            var saving by remember { mutableStateOf(false) }
            val bytes = text.toByteArray().size
            val limit = soul.limit
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    "Who ${bot.name} is and how it works: its personality, what it should always or never do. It reads this before every turn.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    text, { text = it }, Modifier.fillMaxWidth().testTag("instructions.field"), minLines = 10,
                    shape = RoundedCornerShape(20.dp), isError = limit != null && bytes > limit,
                    supportingText = { Text(if (limit != null) "$bytes of $limit bytes" else "$bytes bytes") },
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (text != soul.text) TextButton(onClick = { text = soul.text }) { Text("Undo changes") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        enabled = text != soul.text && !saving && (limit == null || bytes <= limit),
                        onClick = {
                            saving = true
                            scope.launch {
                                try {
                                    ws.client?.setSoul(bot.id, text) ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
                                    haptic(Haptic.CONFIRM)
                                    snackbar.showSnackbar("Instructions saved")
                                    retry()
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                    snackbar.showSnackbar(reason(e))
                                } finally { saving = false }
                            }
                        },
                        modifier = Modifier.testTag("instructions.save"),
                    ) { if (saving) LoadingIndicator(Modifier.size(20.dp)) else Text("Save") }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@Composable
private fun MemoryPage(ws: Workspace, bot: Bot, onBack: () -> Unit) {
    val (load, retry) = rememberLoad(ws, bot.id) { it.memoryFiles(bot.id) }
    var open by remember { mutableStateOf<String?>(null) }
    val current = open
    Column(Modifier.fillMaxSize().behindDetail(current != null).navigationBarsPadding().testTag("agent.memory")) {
        GlassTopBar("Memory", onBack, subtitle = bot.name)
        Text(
            "What ${bot.name} keeps between conversations. MEMORY.md is the index it reads first; the notes hold the details.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
        Loaded(load, retry) { files: List<String> ->
            LazyColumn(Modifier.fillMaxSize()) {
                items(files, key = { it }) { path ->
                    Row(
                        Modifier.fillMaxWidth().clickable { open = path }.padding(horizontal = 24.dp, vertical = 16.dp).testTag("memory.file"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Rounded.Description, null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(16.dp))
                        Text(path.substringAfterLast('/'), style = MaterialTheme.typography.bodyLarge, fontWeight = if (path == "MEMORY.md") FontWeight.SemiBold else null, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
    if (current != null) MemoryNote(ws, bot, current, onBack = { open = null; retry() })
}

@Composable
private fun MemoryNote(ws: Workspace, bot: Bot, path: String, onBack: () -> Unit) {
    val (load, retry) = rememberLoad(ws, bot.id + path) { it.memoryFile(bot.id, path) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    var deleting by remember { mutableStateOf(false) }
    var dirty by remember(path) { mutableStateOf(false) }
    var saving by remember(path) { mutableStateOf(false) }
    var discard by remember(path) { mutableStateOf<(() -> Unit)?>(null) }
    val leave: () -> Unit = { if (!saving) { if (dirty) discard = onBack else onBack() } }
    Column(Modifier.fillMaxSize().predictivePage(onBack).imePadding().navigationBarsPadding().testTag("memory.note")) {
        GlassTopBar(path.substringAfterLast('/'), leave, subtitle = "${bot.name}'s memory") {
            if (path != "MEMORY.md" && !dirty && !saving) IconButton(onClick = { deleting = true }) { Icon(Icons.Rounded.Delete, "Delete this note") }
        }
        Loaded(load, retry) { (saved, hash) ->
            var text by remember(saved, hash) { mutableStateOf(saved) }
            var base by remember(hash) { mutableStateOf(hash) }
            var editing by remember { mutableStateOf(false) }
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).animateContentSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (editing) OutlinedTextField(text, { text = it; dirty = it != saved }, Modifier.fillMaxWidth(), enabled = !saving, minLines = 12, shape = RoundedCornerShape(20.dp))
                else if (text.isBlank()) Text("Nothing here yet.", style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                else SelectionContainer { MarkdownText(text, MaterialTheme.colorScheme.onSurface) }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    if (!editing) Button(onClick = { editing = true }, Modifier.testTag("memory.edit")) { Text("Edit") }
                    else {
                        TextButton(enabled = !saving, onClick = {
                            val cancel = { text = saved; editing = false; dirty = false }
                            if (dirty) discard = cancel else cancel()
                        }) { Text("Cancel") }
                        Spacer(Modifier.width(8.dp))
                        Button(enabled = dirty && !saving, onClick = {
                            saving = true
                            scope.launch {
                                try {
                                    base = ws.client?.saveMemoryFile(bot.id, path, text, base) ?: throw IllegalStateException("${ws.saved.shown} isn't connected")
                                    haptic(Haptic.CONFIRM)
                                    dirty = false
                                    editing = false
                                    retry()
                                    scope.launch { snackbar.showSnackbar("Saved") }
                                } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                    snackbar.showSnackbar(if (e is HttpError && e.status == 409) "${bot.name} changed this note meanwhile. Reopen it to see the new version." else reason(e))
                                } finally { saving = false }
                            }
                        }) { Text(if (saving) "Saving…" else "Save") }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
    // Intercept before predictivePage commits its exit animation.
    BackHandler(enabled = dirty || saving, onBack = leave)
    discard?.let { action ->
        GlassDialog("Discard changes?", "Your edits to this note have not been saved.", onDismiss = { discard = null },
            confirm = DialogAction("Discard", destructive = true) { discard = null; action() },
            dismiss = DialogAction("Keep editing") { discard = null })
    }
    if (deleting) GlassDialog(
        "Delete this note?",
        "${bot.name} forgets what ${path.substringAfterLast('/')} holds. The memory journal on the computer can bring it back.",
        onDismiss = { deleting = false },
        confirm = DialogAction("Delete", "memory.delete.confirm", destructive = true) {
            deleting = false
            scope.launch {
                try { checkNotNull(ws.client).deleteMemoryFile(bot.id, path); onBack() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(reason(e)) }
            }
        },
        dismiss = DialogAction("Cancel") { deleting = false },
        tag = "memory.delete",
    )
}

@Composable
private fun SkillsPage(ws: Workspace, bot: Bot, onBack: () -> Unit) {
    val (load, retry) = rememberLoad(ws, bot.id) { it.skills(bot.id) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    var reading by remember { mutableStateOf<Skill?>(null) }
    var adding by remember { mutableStateOf(false) }
    val skill = reading
    Column(Modifier.fillMaxSize().behindDetail(skill != null).navigationBarsPadding().testTag("agent.skills")) {
        GlassTopBar("Skills", onBack, subtitle = bot.name) {
            GlassIconButton(Icons.Rounded.Add, "Add a skill", { haptic(Haptic.TAP); adding = true }, Modifier.testTag("skills.add"))
        }
        Loaded(load, retry) { skills: List<Skill> ->
            var switched by remember(skills) { mutableStateOf(skills.associate { it.name to it.enabled }) }
            if (skills.isEmpty()) Empty("No skills yet", "Skills are playbooks ${bot.name} can follow. Write one, or import one from GitHub.", Modifier.fillMaxWidth())
            LazyColumn(Modifier.fillMaxSize()) {
                items(skills, key = { it.name }) { s ->
                    val on = switched[s.name] ?: s.enabled
                    Row(
                        Modifier.fillMaxWidth().clickable { reading = s }.padding(horizontal = 24.dp, vertical = 12.dp).testTag("skill.${s.name}"),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = MaterialTheme.typography.bodyLarge)
                            if (s.description.isNotBlank()) Text(s.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(on, { next ->
                            haptic(Haptic.TAP)
                            switched = switched + (s.name to next)
                            scope.launch {
                                try { ws.client?.setSkillEnabled(bot.id, s.name, next) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                                    switched = switched + (s.name to !next)
                                    snackbar.showSnackbar(reason(e))
                                }
                            }
                        })
                    }
                }
            }
        }
    }
    if (adding) AddSkillSheet(ws, bot, onDismiss = { adding = false }, onAdded = { message -> retry(); scope.launch { snackbar.showSnackbar(message) } })
    if (skill != null) SkillText(ws, bot, skill, onBack = { reading = null }, onRemoved = { reading = null; retry() })
}

/**
 * Adds a skill: written here as a SKILL.md (the skill-template route, on at once if asked), or imported from a GitHub
 * or skills.sh source (the import route; imports land off until someone reads them and turns them on).
 */
@Composable
private fun AddSkillSheet(ws: Workspace, bot: Bot, onDismiss: () -> Unit, onAdded: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    var importing by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var turnOn by remember { mutableStateOf(true) }
    var source by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val name = SkillDraft.slug(title)
    GlassSheet(onDismiss, tag = "skills.sheet") { sheet ->
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Add a skill", style = MaterialTheme.typography.titleLarge)
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SegmentedButton(!importing, { importing = false; problem = null }, SegmentedButtonDefaults.itemShape(0, 2), Modifier.testTag("skills.write")) { Text("Write one") }
                SegmentedButton(importing, { importing = true; problem = null }, SegmentedButtonDefaults.itemShape(1, 2), Modifier.testTag("skills.import")) { Text("Import") }
            }
            if (importing) {
                OutlinedTextField(source, { source = it }, Modifier.fillMaxWidth().testTag("skills.source"), label = { Text("GitHub or skills.sh URL, or owner/repo") }, singleLine = true, shape = RoundedCornerShape(20.dp))
                Text("Imported skills start off. Read each one, then turn it on.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth().testTag("skills.name"), label = { Text("Name") }, singleLine = true, shape = RoundedCornerShape(20.dp),
                    supportingText = { if (name.isNotEmpty() && name != title) Text("Saved as $name") })
                OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth().testTag("skills.description"), label = { Text("When ${bot.name} should use it") }, maxLines = 3, shape = RoundedCornerShape(20.dp))
                OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp).testTag("skills.body"), label = { Text("Steps to follow (Markdown)") }, shape = RoundedCornerShape(20.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Turn it on now", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Switch(turnOn, { turnOn = it }, Modifier.testTag("skills.on"))
                }
            }
            problem?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("skills.problem")) }
            Button(
                onClick = {
                    val client = ws.client ?: run { problem = "Not connected"; return@Button }
                    val local = if (importing) (if (source.isBlank()) "Paste where the skill lives." else null) else SkillDraft.problem(name, description, body)
                    if (local != null) { problem = local; return@Button }
                    busy = true; problem = null
                    scope.launch {
                        try {
                            val message = if (importing) {
                                val answer = client.importSkills(bot.id, source)
                                val count = answer.arr("installed")?.size ?: 0
                                "Imported $count ${if (count == 1) "skill" else "skills"}. Turn them on after reading them."
                            } else {
                                client.writeSkill(bot.id, name, description, body, turnOn)
                                "Added $name"
                            }
                            haptic(Haptic.CONFIRM)
                            sheet.close { onAdded(message) }
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                            problem = reason(e)
                        } finally { busy = false }
                    }
                },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth().height(52.dp).testTag("skills.save"),
            ) { Text(if (busy) "Saving…" else if (importing) "Import" else "Add skill") }
        }
    }
}

@Composable
private fun SkillText(ws: Workspace, bot: Bot, skill: Skill, onBack: () -> Unit, onRemoved: () -> Unit) {
    val (load, retry) = rememberLoad(ws, bot.id + skill.name) { it.skillText(bot.id, skill.name) }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    var deleting by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().predictivePage(onBack).navigationBarsPadding().testTag("skill.text")) {
        GlassTopBar(skill.name, onBack, subtitle = if (skill.enabled) "On" else "Off") {
            GlassIconButton(Icons.Rounded.Delete, "Remove skill", { deleting = true }, Modifier.testTag("skill.remove"))
        }
        Loaded(load, retry) { text: String ->
            SelectionContainer(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                MarkdownText(text, MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    if (deleting) GlassDialog(
        "Remove ${skill.name}?",
        "${bot.name} stops using it, and its files are deleted from the computer.",
        onDismiss = { deleting = false },
        confirm = DialogAction("Remove", "skill.remove.confirm", destructive = true) {
            deleting = false
            scope.launch {
                try { ws.client?.removeSkill(bot.id, skill.name); onRemoved() }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { snackbar.showSnackbar(reason(e)) }
            }
        },
        dismiss = DialogAction("Cancel") { deleting = false },
        tag = "skill.remove.dialog",
    )
}

/** A row that opens one of the agent's settings pages. */
@Composable
fun AgentRow(title: String, value: String?, icon: androidx.compose.ui.graphics.vector.ImageVector, tag: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
            .clip(androidx.compose.foundation.shape.RoundedCornerShape(24.dp))
            .background(scheme.surfaceContainerLow)
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp, vertical = 14.dp).testTag(tag),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).background(scheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = scheme.onSecondaryContainer)
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            if (value != null) Text(value, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = scheme.onSurfaceVariant)
    }
}


/** Builds the `connectorTools` JSON payload for `PATCH /api/bots/:id`, returning `null` when all apps are allowed. */
fun buildConnectorGrantsPayload(allConnectedSlugs: List<String>, enabledSlugs: Set<String>): JsonObject? {
    if (allConnectedSlugs.isNotEmpty() && allConnectedSlugs.all { it in enabledSlugs }) return null
    return buildJsonObject {
        allConnectedSlugs.forEach { slug ->
            if (slug in enabledSlugs) {
                put(slug, buildJsonObject { put("tools", "*") })
            }
        }
    }
}

@Composable
private fun BotAppsPage(ws: Workspace, bot: Bot, onBack: () -> Unit) {
    val (load, retry) = rememberLoad(ws, bot.id) { client ->
        val connected = client.connectedApps()
        val catalog = runCatching { client.connectorCatalog().cards }.getOrDefault(emptyList())
        val labels = catalog.associate { it.slug to it.label }
        val activeSlugs = (connected.services.filterValues { it.hasActive }.keys + connected.composioConnect).distinct().sorted()
        activeSlugs.map { slug -> slug to (labels[slug] ?: slug.replaceFirstChar { it.uppercase() }) }
    }
    val snackbar = LocalSnackbar.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()

    Column(Modifier.fillMaxSize().navigationBarsPadding().testTag("agent.apps")) {
        GlassTopBar("Connected apps", onBack, subtitle = bot.name)
        Loaded(load, retry) { apps: List<Pair<String, String>> ->
            val allSlugs = remember(apps) { apps.map { it.first } }
            val currentGrants = remember(bot.raw) { bot.connectorGrants() }
            var unrestricted by remember(bot.raw, apps) { mutableStateOf(currentGrants == null) }
            var enabled by remember(bot.raw, apps) {
                mutableStateOf(
                    if (currentGrants == null) allSlugs.toSet()
                    else allSlugs.filter { currentGrants[it] == true }.toSet()
                )
            }
            var saving by remember { mutableStateOf(false) }

            fun persist(nextUnrestricted: Boolean, nextEnabled: Set<String>) {
                val prevUnrestricted = unrestricted
                val prevEnabled = enabled
                unrestricted = nextUnrestricted
                enabled = nextEnabled
                saving = true
                haptic(Haptic.TAP)
                scope.launch {
                    try {
                        val payload = if (nextUnrestricted) null else buildConnectorGrantsPayload(allSlugs, nextEnabled)
                        val updated = ws.client?.setBotConnectorTools(bot.id, payload)
                        if (updated != null) ws.adoptImported(emptyList()) // state updates via SSE; refresh handled by patch
                        snackbar.showSnackbar("Updated ${bot.name}'s app access")
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        unrestricted = prevUnrestricted
                        enabled = prevEnabled
                        snackbar.showSnackbar(reason(e))
                    } finally {
                        saving = false
                    }
                }
            }

            if (apps.isEmpty()) {
                Empty(
                    "No connected apps yet",
                    "Connect apps in Settings → Apps & plugins, then control which ones ${bot.name} can use here.",
                    Modifier.fillMaxWidth(),
                )
            } else {
                LazyColumn(Modifier.fillMaxSize().testTag("agent.apps.list")) {
                    item(key = "all_toggle") {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Allow all connected apps", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    if (unrestricted) "${bot.name} can use every app connected to this workspace." else "Only the apps toggled on below are available to ${bot.name}.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = unrestricted,
                                enabled = !saving,
                                onCheckedChange = { all ->
                                    persist(all, if (all) allSlugs.toSet() else enabled)
                                },
                                modifier = Modifier.testTag("agent.apps.all"),
                            )
                        }
                    }
                    item(key = "hdr_apps") { SectionLabel("Workspace apps") }
                    items(apps, key = { it.first }) { (slug, label) ->
                        val isOn = unrestricted || slug in enabled
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PluginIcon(ws.client, slug = slug, label = label, kind = PluginKind.Composio, connected = isOn, size = 38.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(label, style = MaterialTheme.typography.bodyLarge)
                                Text(slug, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Spacer(Modifier.width(12.dp))
                            Switch(
                                checked = isOn,
                                enabled = !saving,
                                onCheckedChange = { next ->
                                    val base = if (unrestricted) allSlugs.toSet() else enabled
                                    val updated = if (next) base + slug else base - slug
                                    val nowAll = allSlugs.all { it in updated }
                                    persist(nowAll, updated)
                                },
                                modifier = Modifier.testTag("agent.app.$slug"),
                            )
                        }
                    }
                    item { Spacer(Modifier.height(28.dp)) }
                }
            }
        }
    }
}

@Composable
private fun BotAdvancedPage(ws: Workspace, bot: Bot, onBack: () -> Unit) {
    val snackbar = LocalSnackbar.current
    val haptic = rememberHaptic()
    val scope = rememberCoroutineScope()
    var cwd by remember(bot.id, bot.cwdPath) { mutableStateOf(bot.cwdPath) }
    var toolScopeVal by remember(bot.id, bot.toolScope) { mutableStateOf(bot.toolScope) }
    var readsOthers by remember(bot.id, bot.readsOtherChats) { mutableStateOf(bot.readsOtherChats) }
    var memoryOn by remember(bot.id, bot.memoryEnabled) { mutableStateOf(bot.memoryEnabled) }
    var outboundOn by remember(bot.id, bot.outboundEnabled) { mutableStateOf(bot.outboundEnabled) }

    fun patch(block: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        haptic(Haptic.TAP)
        ws.patchBot(bot.id, buildJsonObject(block))
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().testTag("agent.advanced")) {
        GlassTopBar("Tools & permissions", onBack, subtitle = bot.name)
        SectionLabel("Working folder")
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = cwd,
                onValueChange = { cwd = it.take(512) },
                modifier = Modifier.fillMaxWidth().testTag("advanced.cwd"),
                label = { Text("Working directory path (optional)") },
                placeholder = { Text("/Users/you/projects/app") },
                singleLine = true,
                shape = RoundedCornerShape(18.dp),
            )
            if (cwd.trim() != bot.cwdPath) {
                Button(
                    onClick = {
                        patch { put("cwd", cwd.trim()) }
                        scope.launch { snackbar.showSnackbar("Saved working folder") }
                    },
                    modifier = Modifier.align(Alignment.End),
                ) { Text("Save folder") }
            }
        }
        SectionLabel("Tool scope")
        val scopes = listOf("default" to "Default", "minimal" to "Minimal", "full" to "Full")
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp)) {
            scopes.forEachIndexed { idx, (value, label) ->
                SegmentedButton(
                    selected = toolScopeVal == value,
                    onClick = {
                        toolScopeVal = value
                        patch { put("toolScope", value) }
                    },
                    shape = SegmentedButtonDefaults.itemShape(idx, scopes.size),
                ) { Text(label, maxLines = 1) }
            }
        }
        SectionLabel("Capabilities & permissions")
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Read other chats", style = MaterialTheme.typography.bodyLarge)
                Text("Allow ${bot.name} to reference other conversations in this workspace", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(readsOthers, { readsOthers = it; patch { put("readsOtherChats", it) } })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Long-term memory", style = MaterialTheme.typography.bodyLarge)
                Text("Keep notes and context between conversations", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(memoryOn, { memoryOn = it; patch { put("memoryEnabled", it) } })
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Outbound network & messages", style = MaterialTheme.typography.bodyLarge)
                Text("Permit outbound requests and external notifications", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Switch(outboundOn, { outboundOn = it; patch { put("outbound", it) } })
        }
        Spacer(Modifier.height(28.dp))
    }
}
