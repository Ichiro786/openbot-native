package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*
import kotlinx.coroutines.launch

@Composable
internal fun Panel.directory() {
    SettingRow("New agent",onClick = { open("new-agent") })
    SettingRow("New channel",onClick = { open("new-channel") })
    SectionLabel("Server")
    for (page in listOf("usage","dashboard","library","tables","calendar","workflows","local-servers")) {
        SettingRow(page.replace('-',' ').replaceFirstChar { it.uppercase() },onClick = { open(page) })
    }
    if (api.has("email-v1")) {
        SectionLabel("Email · Experimental")
        load({
            val folders = post("email-v1", "email/overview").obj().rows("folders")
            val sent = folders.filter { it.text("role") == "sent" }.flatMap { folder ->
                runCatching {
                    post("email-v1", "email/list", buildJsonObject {
                        put("accountId", folder.string("accountId")); put("folderPath", folder.string("path"))
                    }).obj().rows("threads")
                }.getOrDefault(emptyList())
            }
            folders to sent
        }) { (folders, sent) ->
            if (folders.isEmpty()) Text("No mail folders")
            records(folders) { folder ->
                SettingRow(folder.string("name"), "${folder.count("unread")} unread · ${folder.count("total")} messages")
            }
            if (sent.isNotEmpty()) {
                SectionLabel("Sent")
                records(sent) { thread ->
                    val recipients = listOf("to", "recipients", "cc").flatMap { key ->
                        (thread[key] as? JsonArray).orEmpty().mapNotNull { person ->
                            (person as? JsonObject)?.let { it.text("name") ?: it.text("address") }
                                ?: (person as? JsonPrimitive)?.contentOrNull
                        }
                    }.distinct()
                    SettingRow(thread.text("subject")?.ifBlank { "(no subject)" } ?: "(no subject)",
                        if (recipients.isEmpty()) thread.text("preview") else "To ${recipients.joinToString(", ")}")
                }
            }
        }
    }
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
            SettingRow(channel.string("name"),if (channel["archived"] == JsonPrimitive(true)) "Archived" else channel.text("title"),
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
internal fun Panel.agent(id: String) {
    val saved = form.partial
    if (saved != null) {
        Text("Bot saved. The server did not confirm its colour.", color = MaterialTheme.colorScheme.error)
        action("Retry colour", close = true) { saveColor(saved.agentId, saved.color) }
        return
    }
    val creating = id.isEmpty()
    load({
        if (creating) emptyBody to form.initial
        else {
            val agent = agents().single { it.text("id") == id }
            agent.string("description")
            agent.string("title")
            agent to agent.avatar(colors()[id])
        }
    }) { (agent, original) ->
        val initial = Identity(agent.text("name").orEmpty(), agent.text("title").orEmpty(), agent.text("description").orEmpty())
        val avatar = form.avatar ?: original
        AgentHero(avatar)
        val draft = identityFields(initial, !creating, false, form)
        AgentLook(avatar, api.has(AGENT_COLORS), showPreview = false) { form.avatar = it }
        val valid = runCatching { draft.validate() }.isSuccess
        if (creating) {
            val model = form.model
            if (api.has("agent-create-model")) providerPicker(model) { form.model = it }
            else Text("This host chooses the initial model.")
            action("Create bot", valid, close = true) {
                create(draft, model, avatar.seed, avatar.hue, form.operation(draft, avatar, model), avatar.color)
            }
        } else {
            action("Save profile", valid && (draft != initial || avatar != original), close = true) {
                edit(id, draft, avatar, original)
            }
            SettingRow("Backup models",onClick = { open("backups",id) })
            SettingRow("Template",onClick = { open("template",id) })
            SettingRow("Usage",onClick = { open("usage",id) })
            SettingRow("Routines",onClick = { open("agent-routines",id) })
            val operation = remember { operationId() }
            action("Duplicate agent",warning="Create a copy of ${initial.name}?",close=true) { duplicate(id,operation) }
            action("Delete agent",warning="Permanently delete ${initial.name} and its data?",close=true) { deleteAgent(id) }
        }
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
            toggle("Switch automatically",automatic) { automatic = it }
            order.forEachIndexed { index, model ->
                SettingRow("${index+1}. ${model.label()}",trailing = {
                    Row {
                        if (index > 0) TextButton(onClick = {
                            order = order.toMutableList().apply { add(index-1,removeAt(index)) }
                        }) { Text("Up") }
                        TextButton(onClick = { order = order - model }) { Text("Remove") }
                    }
                })
            }
            action("Save backups",close=true) { backups(id,Backups(automatic,order)) }
            if (order.size < 8) choices(options.filter { it != primary && it !in order }) { order = order + it }
        }
    }
}

@Composable
internal fun Panel.filePage(id: String) {
    load({ instructions(id) }) { file ->
        val original = file.string("text")
        var contents by remember { mutableStateOf(original) }
        SettingRow("Personality and standing rules", file.string("fileName") + " · " + contents.length + " / 32000 characters")
        OutlinedTextField(contents, { contents = it.take(32000) }, Modifier.fillMaxWidth().heightIn(min = 320.dp),
            label = { Text("Instructions") }, placeholder = { Text("How should this bot behave?") },
            shape = RoundedCornerShape(28.dp), minLines = 12, maxLines = 24)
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
                action("Archive",warning="Archive ${initial.name}?",close=true) { archive(id,true) }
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
internal fun Panel.agentSkillsPage(id: String, peer: IntegrationSession) {
    load({ peer.agentSkills(id) }) { skills ->
        if (skills.installed.isEmpty()) {
            SettingRow("No skills installed", "Add playbooks from Marketplace, then they appear here to enable or disable.")
        }
        records(skills.installed) { skill ->
            val enabled = skill["enabled"] != JsonPrimitive(false)
            val scope = rememberCoroutineScope()
            SettingRow(skill.string("name"), if (enabled) "Enabled" else "Disabled", trailing = {
                if (skills.manage) Switch(enabled, { on -> scope.launch { runCatching { peer.enableSkill(id, skill.string("skillId"), on) }; reload() } })
            })
        }
    }
}

@Composable
internal fun Panel.agentVoicePage(id: String) {
    load({ agentVoice(id) }) { record ->
        val current = record.text("live")
        SettingRow("Current voice", current?.replaceFirstChar { it.uppercase() } ?: "Server default")
        SectionLabel("Choose a voice")
        val voiceScope = rememberCoroutineScope()
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(null) + liveVoices).forEach { voice ->
                val label = voice?.replaceFirstChar { it.uppercase() } ?: "Server default"
                val chosen = voice == current
                Box(Modifier.clip(RoundedCornerShape(20.dp))
                    .background(if (chosen) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerLow)
                    .clickable(enabled = !chosen) { voiceScope.launch { runCatching { api.setAgentVoice(id, voice) }; back() } }
                    .padding(horizontal = 18.dp, vertical = 14.dp)) {
                    Text((if (chosen) "✓ " else "") + label, style = MaterialTheme.typography.labelLarge,
                        color = if (chosen) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurface, maxLines = 1)
                }
            }
        }
    }
}

@Composable
internal fun Panel.agentPermissions(id: String, peer: IntegrationSession) {
    if (api.has("agent-admin-v1")) load({ agentAccess(id) }) { value ->
        SettingRow("Access", if (value.string("access") == "full") "Full access" else "Workspace only")
        val full = value.string("access") == "full"
        action(if (full) "Limit to workspace" else "Allow full access",
            warning = if (full) null else "Allow this bot to work outside its workspace?") {
            agentSetting(id, "access", JsonPrimitive(if (full) "workspace" else "full"))
        }
        val auto = value.flag("autoApprove")
        if (value["autoApproveLocked"] == JsonPrimitive(false)) {
            action(if (auto) "Require review" else "Enable automatic approvals",
                warning = if (auto) null else "Let the server approve this bot’s requests without review?") {
                agentSetting(id, "autoApprove", JsonPrimitive(!auto))
            }
        }
        SettingRow("Approvals", if (value.flag("autoApprove")) "Server auto-approves" else "Review required")
    }
    if (api.has("agent-host-settings-v1")) load({ computerAccess(id) }) { value ->
        for ((key, name) in listOf("computerUse" to "computer use", "allowAutomation" to "automation")) {
            val enabled = value.flag(key)
            action(if (enabled) "Disable $name" else "Allow $name",
                warning = if (enabled) null else "Allow $name for this bot?") {
                agentSetting(id, key, JsonPrimitive(!enabled))
            }
        }
        SettingRow("Messages during a turn", value.text("busyMessageMode") ?: value.string("defaultBusyMessageMode"))
    }
    if (!api.has("agent-admin-v1") && !api.has("agent-host-settings-v1"))
        Text("This server does not expose per-bot permissions.")
    if (api.has("context-reset-v1")) action("Clear working context",
        warning = "Reset this bot’s working context? This does not delete chat history.") { clearContext(id) }
    if (api.has("mcp-access-v1") && "mcp-servers-v1" !in peer.absent) load({
        val snapshot = post("mcp-access-v1", "mcp-access").obj()
        snapshot.count("revision")
        snapshot to peer.mcpServers()
    }) { (snapshot, servers) ->
        SectionLabel("MCP access")
        val rules = snapshot["servers"] as? JsonObject
        for (server in servers) {
            val access = rules?.get(server.id) as? JsonObject
            val bots = access?.get("agents") as? JsonArray
            if (bots != null) {
                val granted = JsonPrimitive(id) in bots
                action(if (granted) "Revoke · ${server.name}" else "Grant · ${server.name}",
                    warning = "Change this bot’s access to ${server.name}?") {
                    grant(server.id, snapshot.count("revision"), access, id, !granted)
                }
            } else SettingRow(server.name, if (rules == null) "Access unavailable" else "All bots")
        }
    }
}
