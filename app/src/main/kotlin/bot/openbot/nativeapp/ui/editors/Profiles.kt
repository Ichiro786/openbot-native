package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Chat
import androidx.compose.material.icons.rounded.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import bot.openbot.nativeapp.protocol.Bot
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import bot.openbot.nativeapp.data.AgentAvatar
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.avatar.BotAvatar
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import bot.openbot.nativeapp.ui.common.DragColumn
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*

@Composable
internal fun Panel.directory() {
    SettingRow("New bot",icon = Icons.Rounded.PersonAdd, onClick = { open("new-agent") })
    SettingRow("New channel",icon = Icons.Rounded.GroupAdd, onClick = { open("new-channel") })
    SectionLabel("Server")
    SettingRow("Server settings", "Members, roles, updates, storage and more", Icons.Rounded.Settings, onClick = { open("server") })
    for ((page, icon) in listOf("usage" to Icons.Rounded.BarChart, "dashboard" to Icons.Rounded.Dashboard,
        "library" to Icons.Rounded.Folder, "tables" to Icons.Rounded.TableChart, "calendar" to Icons.Rounded.CalendarMonth,
        "workflows" to Icons.Rounded.AccountTree, "local-servers" to Icons.Rounded.Dns, "deleted-chats" to Icons.Rounded.RestoreFromTrash)) {
        SettingRow(page.replace('-',' ').replaceFirstChar { it.uppercase() }, icon = icon, onClick = { open(page) })
    }
    if (api.has("email-v1")) SettingRow("Mail", icon = Icons.Rounded.Mail, onClick = { open("mail") })
    SectionLabel("Agents")
    load({ agents() to colors() }) { (agents, colors) ->
        if (api.has("context-reset-v1") && agents.isNotEmpty()) {
            action("Clear all working contexts", warning = "Reset context for ${agents.size} bots? History stays on the server. If a reset fails, earlier resets remain in effect.") {
                for (agent in agents) clearContext(agent.string("id"))
            }
        }
        records(agents) { agent ->
            val name = agent.string("name")
            val look = agent.avatar(colors[agent.string("id")])
            SettingRow(name,agent.text("model"),leading = { BotAvatar(name,look.body,look.hex,40.dp) },
                onClick = { open("agent",agent.string("id")) })
        }
    }
    SectionLabel("Channels")
    load({ channels() }) { channels ->
        records(channels) { channel ->
            SettingRow(channel.string("name"),if (channel["archived"] == JsonPrimitive(true)) "Archived" else channel.text("title"), Icons.Rounded.Groups,
                onClick = { open("channel",channel.string("id")) })
        }
    }
}

@Composable
private fun identityFields(initial: Identity, title: Boolean, channel: Boolean, form: AgentForm? = null): Identity {
    var draft by remember { mutableStateOf(form?.identity ?: initial) }
    SideEffect { form?.identity = draft }
    field("Name",draft.name,80) { draft = draft.copy(name = it) }
    if (title) field("Title",draft.title,120) { draft = draft.copy(title = it) }
    field(if (channel) "Instructions" else "Role description",draft.instructions,2000,true) {
        draft = draft.copy(instructions = it)
    }
    return draft
}

// The editor survives a dropped peer. A retry with the same payload must reuse the host operation ID.
internal class AgentForm {
    var identity: Identity? = null
    var avatar by mutableStateOf<AgentAvatar?>(null)
    var model by mutableStateOf<ModelChoice?>(null)
    var partial by mutableStateOf<ColorSaveFailed?>(null)
    val initial by lazy { AgentAvatar("mobile:" + operationId().replace("-", "")) }
    private var sent: Triple<Identity, AgentAvatar, ModelChoice?>? = null
    private var operation = ""
    fun operation(identity: Identity, avatar: AgentAvatar, model: ModelChoice?): String {
        val payload = Triple(identity, avatar, model)
        if (sent != payload) {
            sent = payload
            operation = operationId()
        }
        return operation
    }
}

@Composable
internal fun newAgent(form: AgentForm, panel: Panel?, bots: List<Bot>) {
    val avatar = form.avatar ?: form.initial
    AgentHero(avatar)
    val draft = identityFields(Identity("", "", ""), false, false, form)
    val colors = panel?.api?.has(AGENT_COLORS) != false
    AgentLook(avatar, colors, showPreview = false) { form.avatar = it }
    val customModel = panel?.api?.has("agent-create-model") != false
    val model = form.model.takeIf { customModel }
    val available = if (customModel) providerPicker(panel, model, bots) { form.model = it } else {
        Text("This host chooses the initial model.")
        true
    }
    if (panel == null) {
        Button({}, enabled = false, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Create bot") }
    } else {
        val valid = available && runCatching { draft.validate() }.isSuccess
        panel.action("Create bot", valid, close = true) {
            create(draft, model, avatar.seed, avatar.hue, form.operation(draft, avatar, model), avatar.color.takeIf { colors })
        }
    }
}

@Composable
internal fun Panel.agent(id: String) {
    val saved = form.partial
    if (saved != null) {
        Text("Bot saved. The server did not confirm its colour.", color = MaterialTheme.colorScheme.error)
        action("Retry colour", close = true) { saveColor(saved.agentId, saved.color) }
        return
    }
    load({
        val agent = agents().single { it.text("id") == id }
        agent.string("description")
        agent.string("title")
        agent to agent.avatar(colors()[id])
    }) { (agent, original) ->
        val initial = Identity(agent.text("name").orEmpty(), agent.text("title").orEmpty(), agent.text("description").orEmpty())
        val avatar = form.avatar ?: original
        AgentHero(avatar)
        val draft = identityFields(initial, true, false, form)
        AgentLook(avatar, api.has(AGENT_COLORS), showPreview = false) { form.avatar = it }
        val valid = runCatching { draft.validate() }.isSuccess
        action("Save profile", valid && (draft != initial || avatar != original), close = true) {
            edit(id, draft, avatar, original)
        }
        SettingRow("Backup models",onClick = { open("backups",id) })
        SettingRow("Template",onClick = { open("template",id) })
        SettingRow("Usage",onClick = { open("usage",id) })
        SettingRow("Routines",onClick = { open("agent-routines",id) })
        val operation = remember { operationId() }
        action("Duplicate agent",warning="Create a copy of ${initial.name}?",close=true) { duplicate(id,operation) }
        eraseHistory(initial.name, agent = id)
        action("Delete agent",warning="Permanently delete ${initial.name} and its data?",close=true) { deleteAgent(id) }
    }
}

/** Deletes the messages but keeps the agent or channel and its settings. */
@Composable
private fun Panel.eraseHistory(name: String, agent: String? = null, channel: String? = null) {
    if (!api.has("chat-history-v1")) return
    var provider by remember { mutableStateOf(false) }
    SectionLabel("Chat history")
    if (api.has("agent-delete-provider-history-v1")) toggle("Also delete what the provider keeps", provider) { provider = it }
    action("Delete chat history", warning = "Delete every message ${if (agent != null) "of $name’s main chat" else "in $name"}? " +
        (if (provider) "What the provider keeps of them goes too. " else "") + "Settings, memory and files stay. This can’t be undone.") {
        deleteHistory(agent, channel, provider)
    }
}

internal fun ModelChoice.label() = listOfNotNull(provider,model,account,effort).joinToString(" · ")

@Composable
private fun choices(options: List<ModelChoice>, select: (ModelChoice) -> Unit) {
    var filter by remember { mutableStateOf("") }
    field("Find a model",filter,160) { filter = it }
    records(options.filter { it.label().contains(filter,true) }) { model ->
        SettingRow(model.label(),onClick = { select(model) })
    }
}

@Composable
internal fun Panel.modelsPage(id: String, backup: Boolean) {
    load({
        val current = agents().single { it.text("id") == id }
        val saved = if (backup) backups(id) else null
        Triple(current,saved,models())
    }) { (current,saved,options) ->
        val primary = ModelChoice(current.text("provider").orEmpty(),current.text("model").orEmpty())
        SettingRow("Current model",primary.label())
        if (!backup) {
            var choice by remember { mutableStateOf<ModelChoice?>(null) }
            action("Apply model",choice != null,warning="Request a change to ${choice?.label()}? It may be queued.",close=true) {
                setModel(id,requireNotNull(choice))
            }
            choice?.let { Text(it.label()) }
            choices(options) { choice = it }
        } else {
            var order by remember { mutableStateOf(saved?.order.orEmpty()) }
            var automatic by remember { mutableStateOf(saved?.automatic == true) }
            var switchAt by remember { mutableStateOf(saved?.switchAt ?: if (api.has(SWITCH_PERCENT)) 0L else null) }
            toggle("Switch automatically",automatic) { automatic = it }
            switchAt?.let { at ->
                if (automatic) PickRow("Move on", (listOf(0L, 5, 10, 20, 30, 50) + at).distinct().sorted().map { it to if (it == 0L) "At the limit" else "With $it% left" }, at) { switchAt = it }
            }
            if (order.size > 1) Hint("Hold a model and move it to change the order.")
            DragColumn(order, { it.label() }, move = { from, to -> order = order.toMutableList().apply { add(to, removeAt(from)) } }) { model ->
                SettingRow("${order.indexOf(model)+1}. ${model.label()}", icon = Icons.Rounded.DragHandle, trailing = {
                    TextButton(onClick = { order = order - model }) { Text("Remove") }
                })
            }
            action("Save backups",close=true) { backups(id,Backups(automatic,order,switchAt)) }
            if (order.size < 8) choices(options.filter { it != primary && it !in order }) { order = order + it }
        }
    }
}

@Composable
internal fun Panel.filePage(id: String) {
    load({ instructions(id) }) { file ->
        val original = file.string("text")
        var contents by remember { mutableStateOf(original) }
        SettingRow("Personality and standing rules", file.string("fileName"), Icons.Rounded.EditNote)
        OutlinedTextField(contents, { contents = it }, Modifier.fillMaxWidth().heightIn(min = 320.dp),
            label = { Text("Instructions") }, placeholder = { Text("How should this bot behave?") },
            shape = RoundedCornerShape(28.dp), minLines = 12, maxLines = 24,
            isError = contents.length > 32000, supportingText = { Text("${contents.length} / 32000 characters") })
        action("Save instructions",contents != original && contents.length <= 32000,close=true) {
            instructions(id,contents,original)
        }
    }
}

@Composable
internal fun Panel.template(id: String) {
    load({ preview(id).apply { string("name"); string("description") } }) { preview ->
        SectionLabel(preview.string("name"))
        Text(preview.string("description"))
        for (key in listOf("skills","routines")) {
            SectionLabel(key.replaceFirstChar { it.uppercase() })
            records(preview.rows(key)) { entry ->
                Text(entry.text("name").orEmpty())
                entry.text("markdown")?.let { Text(it) }
                entry.text("instruction")?.let { Text(it) }
            }
        }
        val publication = preview["publication"] as? JsonObject
        if (publication == null) {
            action("Publish template",warning="Share this profile, avatar, skills and routines by link? Check them for private information first.") {
                publish(id,true)
            }
        } else {
            androidx.compose.foundation.text.selection.SelectionContainer { Text(publication.text("shareUrl").orEmpty()) }
            action("Unpublish",warning="Stop sharing this template?") { publish(id,false) }
        }
    }
}

@Composable
internal fun Panel.channel(id: String, preselect: String) {
    val creating = id.isEmpty()
    load({
        val channel = if (creating) emptyBody else channels().single { it.text("id") == id }.apply {
            string("instructions")
            string("title")
            rows("members").forEach { it.string("agentId") }
            flag("archived")
        }
        channel to agents()
    }) { (channel,agents) ->
        val target = remember { id.ifEmpty { "channel-${operationId()}" } }
        val initial = Identity(channel.text("name").orEmpty(),channel.text("title").orEmpty(),channel.text("instructions").orEmpty())
        if (!creating && channel.flag("archived")) {
            action("Restore ${initial.name}",close=true) { archive(id,false) }
        } else {
            val draft = identityFields(initial,true,true)
            val original = if (creating) agents.map { it.string("id") }.filter { it in preselect.split(",") }
                else channel.rows("members").map { it.string("agentId") }
            var members by remember { mutableStateOf(original) }
            var lead by remember { mutableStateOf(channel.text("leadAgentId") ?: members.firstOrNull()) }
            val operation = remember(draft,members,lead) { operationId() }
            val valid = runCatching { draft.validate() }.isSuccess
            action(if (creating) "Create channel" else "Save channel",valid,close=true) {
                saveChannel(target,draft,members,lead,!creating,operation)
            }
            if (!creating) {
                SettingRow("Memory",onClick = { open("memories",id) })
                SettingRow("Folders",onClick = { open("channel-folders",id) })
                SettingRow("Routines",onClick = { open("channel-routines",id) })
                action("Delete",warning="Delete ${initial.name}? You can bring it back from Deleted channels.",close=true) { archive(id,true) }
                channelExtras(channel)
                eraseHistory(initial.name, channel = id)
            }
            SectionLabel("Members")
            records(agents) { agent ->
                val member = agent.string("id")
                toggle(agent.string("name"),member in members) {
                    members = if (it) members + member else members - member
                    if (lead !in members) lead = members.firstOrNull()
                }
                if (member in members) SettingRow(if (lead == member) "Lead agent" else "Make lead",onClick = { lead = member })
            }
        }
        if (!creating && api.has("channel-delete-v1")) {
            action("Delete channel",warning="Permanently delete ${initial.name} and its history?",close=true) { deleteChannel(id) }
        }
    }
}

@Composable
internal fun Panel.channelRecords(id: String, page: String) {
    if (page == "memories") load({ memories(id) }) { memories ->
        var value by remember { mutableStateOf("") }
        field("New memory",value,500,true) { value = it }
        action("Add memory",value.isNotBlank() && value.length <= 500) { memory(id,null,value) }
        records(memories) { row ->
            var text by remember { mutableStateOf(row.string("text")) }
            field("Memory",text,500,true) { text = it }
            action("Update",text.isNotBlank() && text.length <= 500) { memory(id,row.string("id"),text) }
            action("Delete memory",warning="Permanently remove this memory?") { memory(id,row.string("id"),null) }
        }
    } else load({ channelFolders(id).onEach { it.string("path") } }) { folders ->
        var path by remember { mutableStateOf("") }
        field("Host folder path",path,4096) { path = it }
        action("Add folder",path.isNotBlank(),warning="Grant this channel access to $path? This may replace nested folders.") {
            changeFolder(id,path,true)
        }
        records(folders) { folder ->
            val current = folder.string("path")
            Text(current)
            action("Remove folder",warning="Remove channel access to $current?") { changeFolder(id,current,false) }
        }
    }
}


@Composable
internal fun Panel.agentMemory(id: String) {
    if (api.has("agent-builtin-memory-v1")) load({
        post("agent-builtin-memory-v1", "admin/agents/builtin-memory", ref("agentId", id)).obj().flag("memory")
    }) { enabled ->
        action(if (enabled) "Disable built-in memory" else "Enable built-in memory") {
            post("agent-builtin-memory-v1", "admin/agents/builtin-memory/update", buildJsonObject {
                put("agentId", segment(id)); put("memory", !enabled)
            }, write = true)
        }
    }
    if (api.has("agent-memory-archive-v1")) SettingRow("Archived memories", "What it no longer uses", Icons.Rounded.Archive, onClick = { open("archived-memories", id) })
    var policy by remember { mutableStateOf<Map<String, JsonObject>>(emptyMap()) }
    if (api.has("agent-memories-v1")) load({ selections(id) }) { rows -> SideEffect { policy = rows } }
    load({ agentMemories(id) }) { rows ->
        var draft by remember { mutableStateOf("") }
        field("New memory", draft, 500, multi = true) { draft = it }
        action("Save memory", draft.isNotBlank()) { addAgentMemory(id, draft.trim()); draft = "" }
        var filter by remember(id) { mutableStateOf<String?>(null) }
        fun matches(memory: JsonObject, category: String?): Boolean {
            val selection = policy[memory.string("id")]
            return when (category) {
                null -> true
                "automatic" -> selection?.get("userControlled") == JsonPrimitive(false)
                else -> selection?.text("inclusion") == category
            }
        }
        if (rows.isNotEmpty() && policy.isNotEmpty()) {
            SectionLabel("Memory constellation")
            val colors = MaterialTheme.colorScheme
            val groups = listOf("Essential", "Searchable", "Automatic")
            val counts = groups.map { group -> rows.count { matches(it, group.lowercase()) } }
            val tones = listOf(colors.primary, colors.secondary, colors.tertiary)
            Canvas(Modifier.fillMaxWidth().height(104.dp)) {
                for ((index, count) in counts.withIndex()) {
                    val center = Offset(size.width * (index + .5f) / 3, size.height / 2)
                    val tone = tones[index].copy(alpha = if (filter == null || filter == groups[index].lowercase()) 1f else .25f)
                    val radius = minOf(size.width / 7, size.height * .42f)
                    for (n in 0 until minOf(24, count)) {
                        val angle = n * 2.4
                        val distance = radius * kotlin.math.sqrt(n / 24f)
                        val point = center + Offset(kotlin.math.cos(angle).toFloat(), kotlin.math.sin(angle).toFloat()) * distance
                        drawLine(tone.copy(alpha = .18f), center, point, 1.dp.toPx())
                        drawCircle(tone, if (n == 0) 5.dp.toPx() else 2.5.dp.toPx(), point)
                    }
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                FilterChip(filter == null, { filter = null }, { Text("All · ${rows.size}") })
                for ((index, group) in groups.withIndex()) {
                    val category = group.lowercase()
                    FilterChip(filter == category, { filter = category }, { Text("$group · ${counts[index]}") })
                }
            }
        }
        records(rows.filter { matches(it, filter) }) { memory ->
            val memoryId = memory.string("id")
            val original = memory.string("text")
            var edit by remember(memoryId, original) { mutableStateOf(original) }
            field("Memory", edit, 500, multi = true) { edit = it }
            action("Update memory", edit.isNotBlank() && edit.trim() != original) {
                editMemory(id, memoryId, edit.trim())
            }
            policy[memoryId]?.let { selection ->
                val essential = selection.string("inclusion") == "essential"
                val revision = selection.count("revision")
                SettingRow(if (essential) "Always included" else "Searchable",
                    if (selection.flag("userControlled")) "Manual" else "Automatic")
                action(if (essential) "Make searchable" else "Always include") {
                    inclusion(id, memoryId, revision, if (essential) "searchable" else "essential")
                }
                if (selection.flag("userControlled")) action("Use automatic inclusion") {
                    inclusion(id, memoryId, revision, "automatic")
                }
            }
            action("Delete memory", warning = "Delete this memory from the bot?") {
                removeAgentMemory(id, memory.string("id"))
            }
        }
    }
}

@Composable
internal fun Panel.agentVoicePage(id: String) {
    load({ agentVoice(id) }) { record ->
        val current = record.text("live")
        val scheme = MaterialTheme.colorScheme
        SettingRow("Current voice", current?.replaceFirstChar { it.uppercase() } ?: "Server default",
            Icons.Rounded.RecordVoiceOver)
        LookCard("Choose a voice") {
            FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf(null) + liveVoices).forEach { voice ->
                    val selected = voice == current
                    Surface(
                        Modifier.selectable(selected, enabled = !busy && !selected, role = Role.RadioButton) {
                            change { setAgentVoice(id, voice) }
                        },
                        shape = RoundedCornerShape(24.dp),
                        color = if (selected) scheme.secondaryContainer else scheme.surfaceContainerHigh,
                        border = if (selected) BorderStroke(2.dp, scheme.primary) else null,
                    ) {
                        Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 12.dp),
                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(if (selected) Icons.Rounded.CheckCircle else Icons.Rounded.GraphicEq, null,
                                Modifier.size(20.dp), tint = scheme.primary)
                            Text(voice?.replaceFirstChar { it.uppercase() } ?: "Server default",
                                style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Panel.permission(label: String, icon: ImageVector, checked: Boolean, detail: String,
    warning: String? = null, locked: Boolean = false, save: suspend Editors.() -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
        .toggleable(checked, enabled = !busy && !locked, role = Role.Switch) { change(warning, run = save) }
        .padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(40.dp).background(scheme.secondaryContainer, CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = scheme.onSecondaryContainer)
        }
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.titleSmall)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
        }
        Switch(checked, null, enabled = !busy && !locked)
    }
}

@Composable
internal fun Panel.agentPermissions(id: String, peer: IntegrationSession) {
    if (api.has("agent-admin-v1")) load({ agentAccess(id) }) { value ->
        LookCard("Workspace & approvals") {
            val full = value.string("access") == "full"
            permission("Full access", Icons.Rounded.FolderOpen, full,
                if (full) "Can work outside the workspace" else "Workspace only",
                if (full) null else "Allow this bot to work outside its workspace?") {
                agentSetting(id, "access", JsonPrimitive(if (full) "workspace" else "full"))
            }
            val auto = value.flag("autoApprove")
            val locked = value["autoApproveLocked"] != JsonPrimitive(false)
            permission("Auto-approve", Icons.Rounded.VerifiedUser, auto,
                if (locked) "Managed by the server" else if (auto) "No review required" else "Review each request",
                if (auto) null else "Let the server approve this bot’s requests without review?", locked) {
                agentSetting(id, "autoApprove", JsonPrimitive(!auto))
            }
        }
    }
    if (api.has("agent-host-settings-v1")) load({ computerAccess(id) }) { value ->
        LookCard("Tools") {
            for ((key, name) in listOf("computerUse" to "Computer use", "allowAutomation" to "Automation")) {
                val enabled = value.flag(key)
                permission(name, if (key == "computerUse") Icons.Rounded.Computer else Icons.Rounded.Bolt,
                    enabled, if (enabled) "Allowed" else "Blocked",
                    if (enabled) null else "Allow ${name.lowercase()} for this bot?") {
                    agentSetting(id, key, JsonPrimitive(!enabled))
                }
            }
        }
    }
    SettingRow("Advanced", "Long work, limits and its own program", Icons.Rounded.Tune, onClick = { open("agent-advanced", id) })
    if (!api.has("agent-admin-v1") && !api.has("agent-host-settings-v1"))
        SettingRow("Permissions unavailable", "This server does not expose per-bot permissions.", Icons.Rounded.Lock)
    if (api.has("mcp-access-v1") && "mcp-servers-v1" !in peer.absent) load({
        // github-agent-access-v1 adds the GitHub connector to the list, under the host's own id.
        val snapshot = post(if (has(GITHUB_ACCESS)) GITHUB_ACCESS else "mcp-access-v1", "mcp-access").obj()
        snapshot.count("revision")
        snapshot to peer.mcpServers()
    }) { (snapshot, servers) ->
        val rules = snapshot["servers"] as? JsonObject
        val github = (rules?.get(GITHUB_SERVER) as? JsonObject)?.takeIf { servers.none { it.id == GITHUB_SERVER } }
        if (github != null) LookCard("GitHub") {
            val bots = github["agents"] as? JsonArray
            val granted = bots?.contains(JsonPrimitive(id)) ?: true
            permission("GitHub repositories", Icons.Rounded.Code, granted, when { bots == null -> "All bots"; granted -> "Allowed"; else -> "Blocked" },
                "Change this bot’s access to GitHub?", locked = bots == null) { grant(GITHUB_SERVER, snapshot.count("revision"), github, id, !granted) }
        }
        if (servers.isEmpty()) SettingRow("No MCP servers", "Manage servers", Icons.Rounded.Dns,
            onClick = { navigate(bot.openbot.nativeapp.ui.Routes.MCP_SERVERS) })
        else LookCard("MCP access") {
            for (server in servers) {
                val access = rules?.get(server.id) as? JsonObject
                val bots = access?.get("agents") as? JsonArray
                val granted = bots?.contains(JsonPrimitive(id)) ?: (rules != null)
                permission(server.name, Icons.Rounded.Dns, granted,
                    when {
                        rules == null -> "Access unavailable"
                        bots == null -> "All bots"
                        granted -> "Allowed"
                        else -> "Blocked"
                    }, "Change this bot’s access to ${server.name}?", locked = bots == null) {
                    grant(server.id, snapshot.count("revision"), requireNotNull(access), id, !granted)
                }
            }
        }
    }
    if (api.has("context-reset-v1")) SettingRow("Clear working context", "Keep chat history", Icons.Rounded.RestartAlt,
        onClick = { change("Reset this bot’s working context? This does not delete chat history.") { clearContext(id) } })
}
