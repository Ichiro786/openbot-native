package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import java.util.Locale

private class Door(val page: String, val title: String, val detail: String, val icon: ImageVector, vararg val needs: String)

private val directory = listOf(
    "Team" to listOf(
        Door("members", "Members", "People and invitations", Icons.Rounded.Groups),
        Door("roles", "Roles", "Who may see, use and change each agent", Icons.Rounded.Badge, "agent-access-v1"),
        Door("audit", "Audit log", "Who changed members, roles and access", Icons.Rounded.History, "server-audit-v1")),
    "Server" to listOf(
        Door("identity", "Name and logo", "How this server shows up for everyone", Icons.Rounded.Computer, "host-admin-v1"),
        Door("updates", "Updates and restart", "OpenBot’s version on the server", Icons.Rounded.SystemUpdate, "host-update-v1", "host-restart-v1"),
        Door("machine", "Computer", "Disk, memory and processor, with warnings", Icons.Rounded.Memory, "machine-resources-v1"),
        Door("programs", "Background programs", "What agents left running", Icons.Rounded.Terminal, "background-processes-v1"),
        Door("storage", "Storage", "What takes up space, and clean-up", Icons.Rounded.Storage, "storage-v1"),
        Door("sites", "Published sites", "Web pages that agents put online", Icons.Rounded.Public, "hosted-sites-v1"),
        Door("browser-profiles", "Browser profiles", "Separate sign-ins for agents, and proxies", Icons.Rounded.Language, "browser-profiles-v1"),
        Door("screen-control", "Screen control", "Who may see and control the server’s screen", Icons.Rounded.ScreenShare, "host-remote-control-policy-v1"),
        Door("transfer-server", "Copy or import", "Save agents to a file, or bring them in", Icons.Rounded.ImportExport, "instance-transfer-v1", "agent-import-v1")),
    "Agents" to listOf(
        Door("behavior", "Shared behavior", "Instructions, style, time zone and limits", Icons.Rounded.Psychology, "host-shared-instructions-v1", "host-personality-v1", "host-timezone-v1", "host-turn-limits-v1", "host-agent-limit-v1", "retention-v1"),
        Door("new-agents", "Defaults for agents", "Model and permissions of agents without their own", Icons.Rounded.SmartToy, "agent-defaults-v1", "default-model-v1"),
        Door("skill-defaults", "Skills", "How many each agent may hold, and which new agents get", Icons.Rounded.AutoAwesome, "agent-skill-limit-v1", "new-agent-skills-v1"),
        Door("voice-models", "Voice messages", "The model that turns speech into text", Icons.Rounded.Mic, "host-voice-model-v1"),
        Door("agent-programs", "Agent programs", "Other coding agents that OpenBot can run", Icons.Rounded.Apps, "acp-registry-v1", "custom-agents-v1"),
        Door("provider-environment", "Provider variables", "Settings that provider programs start with", Icons.Rounded.DataObject, "provider-environment-v1"),
        Door("provider-accounts", "Provider accounts", "Usage left, speed and downloaded programs", Icons.Rounded.DataUsage, "member-account-usage-v1", "provider-account-speeds-v1", "provider-download-v1", "custom-provider-unreadable-v1"),
        Door("account-sharing", "Sharing accounts", "Use several accounts of one provider together", Icons.Rounded.SwapHoriz, "provider-account-pool-v1", "provider-usage-reset-v1")),
    "Connections" to listOf(
        Door("google-apps", "Google apps", "Use this month and a spending limit", Icons.Rounded.Mail, "google-apps-usage-v1"),
        Door("github-repositories", "GitHub repositories", "Which ones agents can reach", Icons.Rounded.Code, "connectors-v1"),
        Door("openbot-mcp", "OpenBot for other apps", "Let other AI apps use your agents", Icons.Rounded.Hub, "openbot-mcp-v1")),
)

@Composable
internal fun Panel.serverAdminPage(page: String) {
    when (page) {
        "server" -> {
            if (api.has("remote-desktop")) SettingRow("Screen", "See and control the server’s computer", Icons.Rounded.DesktopWindows, onClick = { navigate(bot.openbot.nativeapp.ui.Routes.desktopViewer()) })
            for ((title, rows) in directory) {
                val shown = rows.filter { row -> row.needs.isEmpty() || row.needs.any(api::has) }
                if (shown.isNotEmpty()) SectionLabel(title)
                for (row in shown) SettingRow(row.title, row.detail, row.icon, onClick = { open(row.page) })
            }
            safeMode()
        }
        "identity" -> identityPage()
        "updates" -> updatesPage()
        "audit" -> load({ audit() }) { rows ->
            Hint("The newest changes come first. Nobody can edit this list.")
            records(rows) { SettingRow(it.text, moment(it.at)) }
        }
        "programs" -> load({ listOf(programs()) }) { (rows) ->
            if (rows == null) Empty("Not available here", "This server can’t tell which programs run on its system.")
            else {
                Hint("Programs that agents started and that still run after the agent finished.")
                records(rows) { program ->
                    SettingRow(program.command, listOfNotNull("since ${moment(program.started)}", program.ports.takeIf { it.isNotEmpty() }?.joinToString(prefix = "port ")).joinToString(" · "), Icons.Rounded.Terminal, trailing = {
                        TextButton({ change("Stop this program? Work that it hasn’t saved is lost.") { stopProgram(program.id) } }, enabled = !busy) { Text("Stop") }
                    })
                }
            }
        }
        "browser-profiles" -> browserProfilesPage()
        "sites" -> sitesPage()
        "machine" -> machinePage()
        "storage" -> storagePage()
        "behavior" -> behaviorPage()
        "voice-models" -> voiceModelPage()
    }
}

/** The host answers this only while it runs without its data, for example after a failed start. */
@Composable
private fun Panel.safeMode() {
    if (!api.has("server-safe-mode-v1")) return
    val state by produceState<JsonObject?>(null) {
        value = try { api.post("server-safe-mode-v1", "server/safe-mode").obj() }
            catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
    }
    state?.let { row ->
        SettingRow("This server runs in safe mode", if (row.text("reason") == "newer_database") "Its data was saved by a newer version. Update OpenBot on the server to ${row.text("appVersion")} or newer."
            else "It could not start normally. Open OpenBot on the server’s own computer to repair it.", Icons.Rounded.Warning)
    }
}

@Composable
private fun Panel.identityPage() {
    val ws by bot.openbot.nativeapp.ui.LocalModel.current.workspace.collectAsState()
    var name by remember { mutableStateOf(ws?.saved?.place?.label.orEmpty()) }
    var pick by remember { mutableStateOf(false) }
    Hint("Everyone on this server sees these.")
    field("Server name", name, 32) { name = it }
    action("Save name", name.isNotBlank() && name.trim().length <= 32 && name.trim() != ws?.saved?.place?.label) { setIdentity(name = name) }
    press("Choose a logo") { pick = true }
    action("Remove the logo", warning = "Remove this server’s logo for everyone?") { setIdentity(clearLogo = true) }
    if (pick) CropPhoto("Server logo", round = false, dismiss = { pick = false }) { jpeg -> pick = false; change { setIdentity(logo = jpeg) } }
}

@Composable
private fun Panel.updatesPage() {
    if (api.has("host-update-v1")) load({ updateStatus() }) { update ->
        LaunchedEffect(update.busy, updates) { if (update.busy) { delay(4000); updates++ } }
        SettingRow("Version ${update.current}", when {
            update.restart == "when-idle" -> if (update.waiting.isEmpty()) "Restarts when no agent works" else "Waits for ${update.waiting.joinToString()}"
            update.restart != null -> "Restarting now"
            update.phase == "checking" -> "Looking for an update…"
            update.phase == "downloading" -> "Downloading ${update.available.orEmpty()}" + (update.progress?.let { " · $it%" } ?: "")
            update.phase == "installing" -> "Installing ${update.available.orEmpty()}"
            update.phase == "ready" -> "${update.available.orEmpty()} is ready to install"
            update.available != null -> "${update.available} is available"
            update.phase == "up-to-date" -> "Up to date"
            else -> update.problem ?: "Not checked yet"
        }, Icons.Rounded.SystemUpdate)
        update.problem?.let { Hint(it) }
        if (update.phase == "downloading") update.progress?.let { progress -> LinearProgressIndicator({ progress / 100f }, Modifier.fillMaxWidth()) }
        when (update.remote) {
            "disabled" -> Hint("Updates from a phone are switched off on the server. Update it at its own computer.")
            "allowed" -> Unit
            else -> Hint("This server is updated another way, for example by its system or container.")
        }
        if (!update.busy) press("Look for an update") { change { checkUpdate() } }
        if (update.available != null && update.canStart) {
            action("Update when agents are done") { startUpdate(false) }
            action("Update now", warning = "Update and restart now? Agents at work stop.") { startUpdate(true) }
        }
        if (update.restart == "when-idle") action("Cancel the restart") { cancelUpdate() }
        SectionLabel("Automatic updates")
        toggle("Download updates by itself", update.download) { on -> change { updateSettings(on, update.install && on) } }
        toggle("Install when no agent works", update.install) { on -> change { updateSettings(update.download || on, on) } }
        if (api.has("host-update-early-access-v1")) load({ earlyAccess() }) { early -> toggle("Get new versions early", early) { on -> change { earlyAccess(on) } } }
    }
    if (api.has("host-restart-v1")) {
        SectionLabel("Restart")
        action("Restart the server", warning = "Restart OpenBot on this server? Agents at work stop, and everyone is offline for a moment.") { restartHost() }
    }
}

@Composable
private fun Panel.sitesPage() {
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    load({ sites() }) { (sites, use) ->
        val (used, limit) = use
        Hint("$used of $limit sites are online.")
        records(sites) { site ->
            SettingRow(site.title, listOfNotNull(when (site.status) { "live" -> bytes(site.size); "publishing" -> "Going online…"; "deleting" -> "Being removed…"; else -> "Didn’t work" }, site.expires?.let { "until ${moment(it)}" }).joinToString(" · "),
                Icons.Rounded.Public, onClick = { if (site.url.startsWith("https://")) runCatching { uri.openUri(site.url) } }, trailing = {
                    TextButton({ change("Take ${site.title} offline? Its address stops working.") { deleteSite(site.id) } }, enabled = !busy) { Text("Delete") }
                })
        }
    }
}

@Composable
private fun Panel.machinePage() {
    load({ machine() }) { machine ->
        LaunchedEffect(updates) { delay(10_000); updates++ }
        fun share(used: Long?, total: Long?) = if (used == null || total == null || total <= 0) null else (used * 100 / total).toInt()
        val memory = machine.memoryTotal?.let { total -> machine.memoryFree?.let { total - it } }
        for ((label, percent, detail) in listOf(
            Triple("Disk", share(machine.diskUsed, machine.diskTotal), machine.diskUsed?.let { "${bytes(it)} of ${machine.diskTotal?.let(::bytes)}" }),
            Triple("Memory", share(memory, machine.memoryTotal), memory?.let { "${bytes(it)} of ${machine.memoryTotal?.let(::bytes)}" }),
            Triple("Processor", machine.cpu?.toInt(), null))) {
            SettingRow(label, listOfNotNull(percent?.let { "$it%" } ?: "Unknown", detail).joinToString(" · "))
            if (percent != null) LinearProgressIndicator({ percent / 100f }, Modifier.fillMaxWidth().padding(horizontal = 20.dp))
        }
    }
    val people = members()
    load({ machineAlerts() }) { alerts ->
        var next by remember(alerts) { mutableStateOf(alerts) }
        SectionLabel("Warn above")
        for ((label, value, set) in listOf<Triple<String, Long, (Long) -> MachineAlerts>>(
            Triple("Disk", next.disk) { next.copy(disk = it) }, Triple("Memory", next.memory) { next.copy(memory = it) }, Triple("Processor", next.cpu) { next.copy(cpu = it) })) {
            Hint("$label: $value%")
            Slider(value.toFloat(), { next = set(it.toLong()) }, valueRange = 50f..99f, modifier = Modifier.padding(horizontal = 20.dp))
        }
        PickRow("Who gets the warning", listOf<Pair<String?, String>>(null to "The owner and admins") + people.map { it.id to (it.name ?: it.email) }, next.member) { next = next.copy(member = it) }
        action("Save warnings", next != alerts) { machineAlerts(next) }
    }
}

private val storageWords = mapOf("workspaces" to "Agents’ workspaces", "attachments" to "Files in chats", "generated" to "Files that agents made", "chats" to "Chats", "downloads" to "Downloads", "caches" to "Temporary copies", "runtimes" to "Agent programs", "logs" to "Logs", "shared" to "Shared files")

@Composable
private fun Panel.storagePage() {
    var fresh by remember { mutableStateOf(false) }
    val uri = androidx.compose.ui.platform.LocalUriHandler.current
    load({ storageUse(fresh) to agents().associate { it.string("id") to it.string("name") } }) { (use, names) ->
        use.free?.let { SettingRow("Free on this disk", bytes(it), Icons.Rounded.Storage) }
        SectionLabel("What takes up space")
        for ((category, size, removable) in use.parts) SettingRow(storageWords[category] ?: category.replace('-', ' ').replaceFirstChar { it.uppercase() }, bytes(size), trailing = {
            if (removable && category in setOf("caches", "logs")) TextButton({ change("Clear ${storageWords[category]?.lowercase()}? Nothing that you made is lost.") { clearStorage(category) } }, enabled = !busy) { Text("Clear") }
        })
        if (use.agents.isNotEmpty()) SectionLabel("By agent")
        for ((agent, size) in use.agents.take(20)) SettingRow(names[agent] ?: "Deleted agent", bytes(size))
        SectionLabel("Files, largest first")
        if (use.more) Hint("There are more files than this list shows.")
        records(use.files) { file ->
            SettingRow(file.name, listOfNotNull(bytes(file.size), file.chat, file.at.takeIf { it > 0 }?.let { moment(it) }).joinToString(" · "), trailing = {
                if (file.deletable) TextButton({ change("Delete ${file.name} from the server? Chats that use it lose it.") { deleteStored(file.id) } }, enabled = !busy) { Text("Delete") }
            })
        }
        press("Measure again") { fresh = true; updates++ }
    }
}

@Composable
private fun Panel.behaviorPage() {
    if (api.has("host-shared-instructions-v1")) load({ setting("host-shared-instructions-v1", "admin/host/shared-instructions") }) { row ->
        var on by remember { mutableStateOf(row.flag("enabled")) }
        var about by remember { mutableStateOf(row.text("aboutUser").orEmpty()) }
        var rules by remember { mutableStateOf(row.text("rules").orEmpty()) }
        SectionLabel("Shared instructions")
        toggle("Give these to every agent", on) { on = it }
        field("About you", about, 8000, true) { about = it }
        field("Rules for every agent", rules, 8000, true) { rules = it }
        action("Save instructions", about.length <= 8000 && rules.length <= 8000 && (on != row.flag("enabled") || about != row.text("aboutUser").orEmpty() || rules != row.text("rules").orEmpty())) {
            setting("host-shared-instructions-v1", "", "admin/host/shared-instructions/update", buildJsonObject { put("enabled", on); put("aboutUser", about); put("rules", rules) })
        }
    }
    if (api.has("host-personality-v1")) load({ setting("host-personality-v1", "host/personality") }) { row ->
        SectionLabel("How agents write")
        ChoiceChips(listOf("natural" to "Natural, like a colleague", "classic" to "Classic, like an assistant"), row.text("responseStyle"), !busy) { style ->
            change { setting("host-personality-v1", "", "admin/host/personality/update", buildJsonObject { put("responseStyle", style) }) }
        }
    }
    if (api.has("host-timezone-v1")) load({ setting("host-timezone-v1", "admin/host/timezone") }) { row ->
        SectionLabel("Time zone")
        var search by remember { mutableStateOf("") }
        val phone = java.time.ZoneId.systemDefault().id
        SettingRow(row.text("timezone") ?: "Same as the server’s computer", "The computer uses ${row.text("systemTimezone").orEmpty()}", Icons.Rounded.Schedule)
        fun set(zone: String?) = change { setting("host-timezone-v1", "", "admin/host/timezone/update", buildJsonObject { put("timezone", zone) }) }
        Row(Modifier.padding(horizontal = 12.dp)) {
            if (row.text("timezone") != phone) TextButton({ set(phone) }, enabled = !busy) { Text("Use $phone") }
            if (row.text("timezone") != null) TextButton({ set(null) }, enabled = !busy) { Text("Use the computer’s") }
        }
        field("Find a city or zone", search, 60) { search = it }
        if (search.trim().length >= 2) remember(search) { java.time.ZoneId.getAvailableZoneIds().filter { '/' in it && it.replace('_', ' ').contains(search.trim(), true) }.sorted().take(8) }
            .forEach { zone -> SettingRow(zone.replace('_', ' '), onClick = { set(zone) }) }
    }
    if (api.has("host-turn-limits-v1")) load({ setting("host-turn-limits-v1", "admin/host/turn-limits") }) { row ->
        fun JsonElement?.number() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
        val unlimited = row.text("turnLimit") == "unlimited"
        var turns by remember { mutableStateOf(row["turnLimit"].number()?.toString() ?: if (unlimited) "unlimited" else "auto") }
        var tasks by remember { mutableStateOf(row["agentTaskLimit"].number()?.toString() ?: "auto") }
        SectionLabel("Work at the same time")
        PickRow("Agents at work", listOf("auto" to (row["automaticTurnLimit"].number()?.let { "Automatic ($it)" } ?: "Automatic")) + listOf(1, 2, 4, 6, 8, 12, 16, 24, 32, 64, 128).map { "$it" to "$it" } +
            listOf("unlimited" to "No limit") + listOfNotNull((turns to turns).takeIf { turns.toIntOrNull() != null && turns.toInt() !in listOf(1, 2, 4, 6, 8, 12, 16, 24, 32, 64, 128) }), turns) { turns = it }
        PickRow("Tasks of one agent", listOf("auto" to "Default (${row["defaultAgentTaskLimit"].number()})") + (1..64).filter { it <= 8 || it % 8 == 0 || "$it" == tasks }.map { "$it" to "$it" }, tasks) { tasks = it }
        action("Save limits", turns != (row["turnLimit"].number()?.toString() ?: if (unlimited) "unlimited" else "auto") || tasks != (row["agentTaskLimit"].number()?.toString() ?: "auto")) {
            setting("host-turn-limits-v1", "", "admin/host/turn-limits/update", buildJsonObject {
                if (turns == "unlimited") put("turnLimit", turns) else put("turnLimit", turns.toIntOrNull())
                put("agentTaskLimit", tasks.toIntOrNull())
            })
        }
    }
    if (api.has("host-agent-limit-v1")) load({ setting("host-agent-limit-v1", "admin/host/agent-limit") }) { row ->
        var limit by remember { mutableStateOf((row["limit"] as? JsonPrimitive)?.intOrNull?.toString().orEmpty()) }
        val before = remember { limit }
        SectionLabel("Number of agents")
        Hint("${row.count("agentCount")} agents now. Leave it empty for the default of ${row.count("defaultLimit")}.")
        field("Most agents (1 to 500)", limit, 3) { limit = it.filter(Char::isDigit) }
        action("Save number", limit != before && (limit.isEmpty() || limit.toIntOrNull() in 1..500)) {
            setting("host-agent-limit-v1", "", "admin/host/agent-limit/update", buildJsonObject { put("limit", limit.toIntOrNull()) })
        }
    }
    if (api.has("retention-v1")) retention()
}

private val kept = listOf("threads" to "Closed threads", "memories" to "Old memories", "main" to "Main chats", "channels" to "Channels", "runs" to "Routine runs")

@Composable
private fun Panel.retention() = load({ setting("retention-v1", "admin/host/retention") }) { row ->
    var on by remember { mutableStateOf(row.flag("enabled")) }
    var kinds by remember { mutableStateOf((row["kinds"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }.toSet()) }
    var archive by remember { mutableStateOf(row.count("archiveDays").toString()) }
    var delete by remember { mutableStateOf(row.count("deleteDays").toString()) }
    var files by remember { mutableStateOf(row.flag("files")) }
    var preview by remember { mutableStateOf<JsonObject?>(null) }
    fun body() = buildJsonObject {
        put("enabled", on); put("kinds", JsonArray(kept.map { it.first }.filter { it in kinds }.map(::JsonPrimitive)))
        put("archiveDays", archive.toLong()); put("deleteDays", delete.toLong()); put("files", files)
    }
    SectionLabel("Clean up old chats")
    toggle("Archive and delete by age", on) { on = it }
    if (on) {
        ManyChips(kept, kinds) { kinds = it }
        field("Archive after days", archive, 5) { archive = it.filter(Char::isDigit) }
        field("Delete after days", delete, 5) { delete = it.filter(Char::isDigit) }
        toggle("Also delete their files", files) { files = it }
    }
    val valid = archive.toLongOrNull()?.let { it > 0 } == true && delete.toLongOrNull()?.let { it > 0 } == true && (!on || kinds.isNotEmpty())
    preview?.let { found ->
        fun total(key: String) = found.record(key).values.sumOf { (it as? JsonPrimitive)?.longOrNull ?: 0 }
        AskDialog("Turn on the clean-up?", "Now it would archive ${total("archive")} and delete ${total("delete")} items, with ${found.count("files")} files (${bytes(found.count("fileBytes"))}). Deleted chats can’t be brought back.", "Turn on", { preview = null }) {
            change { setting("retention-v1", "", "admin/host/retention/update", body()) }
        }
    }
    val scope = rememberCoroutineScope()
    if (valid && body().toString() != buildJsonObject { listOf("enabled", "kinds", "archiveDays", "deleteDays", "files").forEach { key -> row[key]?.let { put(key, it) } } }.toString()) {
        // Deleting by age can't be undone, so the host counts what it would remove before the switch goes on.
        if (on) press("Check and save clean-up") {
            scope.launch {
                try { preview = api.setting("retention-v1", "", "admin/host/retention/preview", body()) }
                catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { error = "The server couldn’t check this. Try again." }
            }
        } else action("Turn off clean-up") { setting("retention-v1", "", "admin/host/retention/update", body()) }
    }
}

private val voiceModels = mapOf("parakeet-tdt-0.6b-v3" to "Parakeet v3", "parakeet-unified-en-0.6b" to "Parakeet for English", "bark-3.0-plus" to "Bark 3 Plus", "whisper-turbo" to "Whisper Turbo", "cohere-transcribe-03-2026" to "Cohere Transcribe",
    "parakeet-ultra" to "Parakeet Ultra", "qwen3-asr-0.6b" to "Qwen3", "sense-voice-small" to "SenseVoice", "zipformer-thai" to "Zipformer for Thai", "lomasub-open" to "Lomasub",
    "elevenlabs-scribe-v2-realtime" to "ElevenLabs Scribe", "groq-whisper-large-v3-turbo" to "Whisper v3 Turbo by Groq", "groq-whisper-large-v3" to "Whisper v3 by Groq")

@Composable
private fun Panel.voiceModelPage() = load({ setting("host-voice-model-v1", "admin/host/voice-model") }) { row ->
    val models = row.rows("models")
    val using = row.string("modelId")
    LaunchedEffect(updates) { if (models.any { it.text("phase") == "downloading" }) { delay(3000); updates++ } }
    fun act(action: String, id: String, warning: String? = null) = change(warning) {
        setting("host-voice-model-v1", "", "admin/host/voice-model/change", buildJsonObject { put("action", action); put("modelId", id) })
    }
    Hint("The server turns voice messages into text itself. Pick the model that knows your language.")
    for (model in models) {
        val id = model.string("modelId")
        val phase = model.string("phase")
        SettingRow(voiceModels[id] ?: id, when (phase) {
            "ready" -> if (id == using) "In use" else "Downloaded"
            "downloading" -> "Downloading" + ((model["progress"] as? JsonPrimitive)?.doubleOrNull?.let { " · ${it.toInt()}%" } ?: "")
            "error" -> model.text("message") ?: "The download failed"
            else -> "Not downloaded"
        }, if (id == using) Icons.Rounded.CheckCircle else Icons.Rounded.Mic, trailing = {
            when {
                // A cloud model needs a key, which is entered at the server.
                id.startsWith("elevenlabs") || id.startsWith("groq") -> Unit
                phase == "downloading" -> TextButton({ act("cancel", id) }, enabled = !busy) { Text("Stop") }
                phase != "ready" -> TextButton({ act("download", id) }, enabled = !busy) { Text("Download") }
                id != using -> Row {
                    TextButton({ act("select", id) }, enabled = !busy) { Text("Use") }
                    TextButton({ act("remove", id, "Delete this model from the server? You can download it again.") }, enabled = !busy) { Text("Delete") }
                }
            }
        })
    }
    if (api.has("host-voice-language-v1")) {
        val languages = remember { listOf("automatic" to "Find out by itself") + "af am ar az be bg bn bs ca cs cy da de el en es et eu fa fi fr gl gu he hi hr hu hy id is it ja jw ka kk km kn ko lo lt lv mk ml mn mr ms mt my ne nl no pa pl pt ro ru si sk sl sq sr su sv sw ta te th tr uk ur uz vi yue zh".split(' ').map { it to Locale(it).getDisplayLanguage(Locale.getDefault()) }.sortedBy { it.second } }
        val chosen = row.text("language") ?: "automatic"
        PickRow("Spoken language", if (languages.any { it.first == chosen }) languages else languages + (chosen to Locale(chosen).getDisplayLanguage(Locale.getDefault())), chosen) { language ->
            change { setting("host-voice-language-v1", "", "admin/host/voice-model/language", buildJsonObject { put("language", language) }) }
        }
    }
}
