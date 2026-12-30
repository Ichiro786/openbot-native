package bot.openbot.nativeapp.ui.editors

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

@Composable
internal fun Panel.providerAdminPage(page: String, id: String) {
    when (page) {
        "new-agents" -> agentDefaultsPage()
        "agent-programs" -> agentProgramsPage()
        "provider-environment" -> variablesPage()
        "google-apps" -> googlePage()
        "openbot-mcp" -> mcpKeysPage()
        "account-sharing" -> sharingPage()
        "github-repositories" -> {
            var search by remember { mutableStateOf("") }
            load({ repositories() }) { found ->
                if (found.names.isEmpty()) return@load Empty("No repositories", "Connect GitHub under Connectors, and choose the repositories that OpenBot may use.")
                field("Search", search, 100) { search = it }
                val rows = found.names.filter { it.first.contains(search.trim(), ignoreCase = true) }
                Hint(if (found.total > found.names.size) "The first ${found.names.size} of ${found.total} repositories." else "${found.total} repositories.")
                records(rows) { (name, private) -> SettingRow(name, if (private) "Private" else "Public", Icons.Rounded.Code) }
            }
        }
    }
}

@Composable
private fun Panel.agentDefaultsPage() {
    if (api.has("default-model-v1")) load({ setting("default-model-v1", "default-model") }) { row ->
        SectionLabel("Model")
        SettingRow(listOfNotNull(row.text("provider")?.let { providerNames[it] ?: it }, row.text("model") ?: "the provider’s own choice", row.text("effort")).joinToString(" · "), "For agents that have no model of their own", Icons.Rounded.Memory)
        var picking by remember { mutableStateOf(false) }
        press("Choose another model") { picking = true }
        if (picking) load({ models() }) { models ->
            records(models) { model -> SettingRow(model.model, providerNames[model.provider] ?: model.provider, onClick = {
                change { setting("default-model-v1", "", "admin/host/default-model/update", buildJsonObject { put("provider", model.provider); put("model", model.model); put("effort", model.effort) }) }
            }) }
        }
    }
    if (api.has("agent-defaults-v1")) load({ setting("agent-defaults-v1", "admin/agents/defaults") to agents().associate { it.string("id") to it.string("name") } }) { (all, names) ->
        val row = all.record("defaults")
        fun set(key: String, value: JsonElement) = change { setting("agent-defaults-v1", "", "admin/agents/defaults/update", buildJsonObject { put(key, value) }) }
        SectionLabel("Every agent, unless changed on it")
        for ((key, label) in listOf("allowAutomation" to "Make its own routines", "allowNewChat" to "Start a fresh chat by itself", "quickAcknowledgement" to "Answer with a short line before long work", "commitCoAuthor" to "Name itself as co-author of commits"))
            toggle(label, row.flag(key)) { set(key, JsonPrimitive(it)) }
        PickRow("A message while it works", listOf("steer" to "Joins the work", "queue" to "Waits until the work is done"), all.string("busyMessageMode")) { set("busyMessageMode", JsonPrimitive(it)) }
        val runs = row.count("automationRunsPerHour")
        PickRow("Routine runs in an hour", (listOf(1L, 2, 5, 10, 20, 30, 60, 100) + runs).distinct().sorted().map { it to "At most $it" }, runs) { set("automationRunsPerHour", JsonPrimitive(it)) }
        val plan = (row["planStartAfterMs"] as? JsonPrimitive)?.longOrNull
        PickRow("Start a plan without an answer", (listOf<Long?>(null, 60_000, 300_000, 900_000, 1_800_000, 3_600_000) + plan).distinct().map { it to (it?.let { ms -> "After ${ms / 60_000} minutes" } ?: "Never") }, plan) { set("planStartAfterMs", it?.let(::JsonPrimitive) ?: JsonNull) }
        // Agents that go their own way, with the way back.
        val own = all.rows("agents").flatMap { agent ->
            listOf("allowAutomation" to "makes its own routines", "allowNewChat" to "starts fresh chats", "quickAcknowledgement" to "answers with a short line", "busyMessageMode" to "handles messages while it works").filter { agent[it.first] !in listOf(null, JsonNull) }
                .map { (key, words) -> Triple(agent.string("agentId"), key, words) }
        }
        if (own.isNotEmpty()) SectionLabel("Agents with a setting of their own")
        for ((agent, key, words) in own) SettingRow(names[agent] ?: "Agent", "Its own setting for how it $words", trailing = {
            TextButton({ change { setting("agent-defaults-v1", "", "admin/agents/defaults/choice", buildJsonObject { put("agentIds", JsonArray(listOf(JsonPrimitive(agent)))); put("setting", key); put("choice", "default") }) } }, enabled = !busy) { Text("Use default") }
        })
    }
}

@Composable
private fun Panel.agentProgramsPage() {
    if (api.has("custom-agents-v1")) {
        var editing by remember { mutableStateOf<CustomProgram?>(null) }
        load({ customPrograms() }) { programs ->
            SectionLabel("On this server")
            if (programs.isEmpty()) Hint("None yet. An agent can use such a program in place of a provider.")
            for (program in programs) SettingRow(program.name, joinArgs(listOf(program.command) + program.args), if (program.found) Icons.Rounded.Terminal else Icons.Rounded.Warning, onClick = { editing = program })
            press("Add a program by hand", programs.size < 16) { editing = CustomProgram(java.util.UUID.randomUUID().toString(), "", "", emptyList(), emptyList(), null, true) }
            editing?.let { ProgramDialog(it, programs.any { row -> row.id == it.id }, { editing = null }) }
        }
    }
    if (api.has("acp-registry-v1")) {
        var query by remember { mutableStateOf("") }
        var asked by remember { mutableStateOf("") }
        SectionLabel("Catalog")
        field("Search the catalog", query, 100) { query = it }
        LaunchedEffect(query) { delay(400); asked = query }
        key(asked) {
            load({ agentPrograms(asked) }) { rows ->
                LaunchedEffect(updates, rows) { if (rows.any { it.state == "installing" }) { delay(3000); updates++ } }
                records(rows) { program ->
                    SettingRow(program.name, listOfNotNull(when {
                        program.state == "installing" -> "Installing…"
                        program.state == "failed" -> program.problem ?: "The installation failed"
                        program.installed == null -> null
                        program.installed == program.version -> "Installed"
                        else -> "Installed ${program.installed}, ${program.version} is available"
                    }, program.about.ifEmpty { null }).joinToString(" · "), Icons.Rounded.Apps, trailing = {
                        when {
                            program.state == "installing" -> TextButton({ change { stopProgramInstall(program.id) } }) { Text("Stop") }
                            program.installed == program.version -> TextButton({ change("Remove ${program.name} from the server? Agents that use it stop working.") { removeProgram(program.id) } }, enabled = !busy) { Text("Remove") }
                            else -> TextButton({ change("Install ${program.name} on the server? It is another company’s program and runs with the server’s rights.") { installProgram(program) } }, enabled = !busy) { Text(if (program.installed == null) "Install" else "Update") }
                        }
                    })
                }
            }
        }
    }
}

@Composable
private fun Panel.ProgramDialog(program: CustomProgram, exists: Boolean, dismiss: () -> Unit) {
    PrivateScreen()
    var name by remember { mutableStateOf(program.name) }
    var command by remember { mutableStateOf(program.command) }
    var args by remember { mutableStateOf(joinArgs(program.args)) }
    var usage by remember { mutableStateOf(program.usage.orEmpty()) }
    var environment by remember { mutableStateOf(program.environment.joinToString("\n") { it.first }) }
    val lines = environment.lines().map(String::trim).filter(String::isNotEmpty).map { line -> line.substringBefore('=').trim() to if ('=' in line) line.substringAfter('=') else null }
    val valid = name.isNotBlank() && command.isNotBlank() && lines.size <= 16 && lines.all { variableName.matches(it.first) } && splitArgs(args).size <= 32
    GlassDialog(if (exists) program.name else "Add a program", dismiss, DialogAction("Save", enabled = valid && !busy) {
        dismiss()
        change { saveProgram(program.copy(name = name, command = command, args = splitArgs(args), environment = lines, usage = usage)) }
    }, DialogAction("Cancel", onClick = dismiss), scrollBody = true) {
        Text("The program has to be on the server and speak the Agent Client Protocol.")
        DialogField(name, { name = it.take(80) }, "Name")
        DialogField(command, { command = it.take(1024) }, "Command")
        DialogField(args, { args = it }, "Arguments")
        DialogField(usage, { usage = it.take(256) }, "Command that shows its limits (optional)")
        OutlinedTextField(environment, { environment = it }, label = { Text("Variables, one per line: NAME=value") }, minLines = 2)
        Text("A name without a value keeps the one that is saved. Values are never shown again.", style = MaterialTheme.typography.bodySmall)
        if (exists) TextButton({ dismiss(); change("Delete ${program.name}? Agents that use it stop working.") { deleteProgram(program.id) } }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
    }
}

@Composable
private fun Panel.variablesPage() {
    PrivateScreen()
    var provider by remember { mutableStateOf("claude") }
    ChoiceChips(listOf("claude", "codex", "antigravity").map { it to (providerNames[it] ?: it) }, provider) { provider = it }
    Hint("The provider’s program starts with these, for example to use a proxy. They take effect for new work.")
    key(provider) {
        load({ variables(provider) }) { rows ->
            var adding by remember { mutableStateOf(false) }
            if (rows.isEmpty()) Hint("No variables yet.")
            for (row in rows) SettingRow(row.name, if (row.hidden) "Hidden" else row.value, if (row.hidden) Icons.Rounded.Lock else Icons.Rounded.DataObject, trailing = {
                TextButton({ change("Delete ${row.name}?") { saveVariables(provider, rows - row) } }, enabled = !busy) { Text("Delete") }
            })
            press("Add a variable", rows.size < 32) { adding = true }
            if (adding) {
                var name by remember { mutableStateOf("") }
                var value by remember { mutableStateOf("") }
                var hidden by remember { mutableStateOf(true) }
                GlassDialog("Add a variable", { adding = false }, DialogAction("Save", enabled = variableName.matches(name.trim()) && value.length <= 8192) {
                    adding = false
                    change { saveVariables(provider, rows.filterNot { it.name == name.trim() } + Variable(name.trim(), value, hidden, true)) }
                }, DialogAction("Cancel") { adding = false }, scrollBody = true) {
                    DialogField(name, { name = it.take(128) }, "Name")
                    DialogField(value, { value = it }, "Value")
                    toggle("Never show it again", hidden) { hidden = it }
                }
            }
        }
    }
}

@Composable
private fun Panel.googlePage() = load({ googleUse() }) { use ->
    val total = use.calls.sumOf { it.second }
    SectionLabel("This month")
    SettingRow("$total requests", "${use.free} are free. The count starts again ${moment(use.resets)}.", Icons.Rounded.Mail)
    for ((name, count) in use.calls) SettingRow(name, "$count requests")
    if (use.paid > 0) SettingRow("${use.paid} credits used", "${use.perCredit} requests cost one credit")
    when (use.stopped) {
        "limit" -> SettingRow("Agents stopped using Google apps", "The limit is reached", Icons.Rounded.Warning)
        "credits" -> SettingRow("Agents stopped using Google apps", "The server has no credits left", Icons.Rounded.Warning)
    }
    SectionLabel("Limit")
    var text by remember { mutableStateOf(use.limit?.toString().orEmpty()) }
    Hint("The most credits that Google apps may use in a month. Empty means no limit, and 0 keeps to the free requests.")
    field("Credits a month", text, 6) { text = it.filter(Char::isDigit) }
    action("Save limit", text != use.limit?.toString().orEmpty() && (text.isEmpty() || text.toLongOrNull() in 0L..100_000L)) { setGoogleLimit(text.toLongOrNull()) }
}

@Composable
private fun Panel.sharingPage() {
    var said by remember { mutableStateOf<String?>(null) }
    var reset by remember { mutableStateOf<Triple<String, String, String>?>(null) }
    val scope = rememberCoroutineScope()
    said?.let { SettingRow(it, icon = Icons.Rounded.Info) }
    load({
        val accounts = post("provider-accounts-v1", "admin/providers/accounts/list").obj().rows("providers").associate { row ->
            row.string("provider") to row.rows("accounts").map { it.string("id") to (it.text("label") ?: it.text("email") ?: if (it.string("id") == "default") "First account" else "Account") }
        }
        accounts to if (has("provider-account-pool-v1")) pools().associateBy { it.provider } else emptyMap()
    }) { (all, pools) ->
        val several = all.filter { it.value.size > 1 }
        if (several.isEmpty() && api.has("provider-account-pool-v1")) Hint("Sharing needs two accounts of one provider. Add one under Providers.")
        for ((provider, accounts) in all) {
            if (accounts.isEmpty()) continue
            val pool = pools[provider]
            val resets by produceState(emptyMap<String, Long>(), provider, updates) {
                if (api.has("provider-usage-reset-v1")) value = try { api.usageResets(provider) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { emptyMap() }
            }
            if (accounts.size < 2 && resets.values.none { it > 0 }) continue
            SectionLabel(providerNames[provider] ?: provider)
            if (accounts.size > 1 && api.has("provider-account-pool-v1")) {
                toggle("Use the accounts together", pool != null) { on -> change { setPool(provider, on, pool?.leftOut.orEmpty()) } }
                if (pool == null) Hint("When one reaches its limit, agents go on with the next.")
                else {
                    for ((id, label) in accounts) toggle(label + if (pool.inUse == id) " (in use)" else "", id !in pool.leftOut) { on ->
                        val out = if (on) pool.leftOut - id else pool.leftOut + id
                        if (out.size < accounts.size) change { setPool(provider, true, out) }
                    }
                    if (api.has("provider-account-pool-strategy-v1")) PickRow("Order", listOf(false to "One after the other", true to "Spread the work"), pool.spread) { spread -> change { setSpread(provider, spread) } }
                }
            }
            for ((id, label) in accounts) resets[id]?.takeIf { it > 0 }?.let { left ->
                SettingRow("Limit resets on $label", "$left left", Icons.Rounded.RestartAlt, trailing = { TextButton({ reset = Triple(provider, id, label) }, enabled = !busy) { Text("Use one") } })
            }
        }
    }
    reset?.let { (provider, id, label) ->
        AskDialog("Use a limit reset?", "This starts the limit of $label again and uses up one reset. You can’t take it back.", "Use it", { reset = null }) {
            scope.launch {
                busy = true
                said = try { api.useReset(provider, id) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { "Couldn’t confirm the reset. Look at the limit before you try again." } finally { busy = false }
                updates++
            }
        }
    }
}

@Composable
private fun Panel.mcpKeysPage() {
    val context = LocalContext.current
    var adding by remember { mutableStateOf(false) }
    var made by remember { mutableStateOf<Pair<String, String>?>(null) }
    val scope = rememberCoroutineScope()
    made?.let { (url, key) ->
        PrivateScreen()
        SectionLabel("Your new key")
        Hint("Put both into the other app as an MCP server. The key is shown only now.")
        SettingRow("Copy the address", url, Icons.Rounded.Link, onClick = { copySecret(context, "OpenBot address", url) })
        SettingRow("Copy the key", "Whoever has it can use the agents that you chose", Icons.Rounded.Key, onClick = { copySecret(context, "OpenBot key", key) })
        press("I saved it") { made = null; reload() }
        return
    }
    load({ mcpKeys() }) { state ->
        Hint("Another AI app can then give work to your agents, with a key that has only the rights you choose.")
        SectionLabel("Keys")
        val names = state.agents.toMap()
        if (state.keys.isEmpty()) Hint("No keys yet.")
        for (key in state.keys) SettingRow(key.name, listOfNotNull(key.agents.joinToString { names[it] ?: "Agent" }, "${key.used} of ${key.perHour} runs this hour", key.expires?.let { "until ${moment(it.millis())}" }).joinToString(" · "), Icons.Rounded.Key, trailing = {
            TextButton({ change("Revoke ${key.name}? The app that uses it loses access at once.") { revokeMcpKey(key.name) } }, enabled = !busy) { Text("Revoke") }
        })
        press("Make a key", state.agents.isNotEmpty()) { adding = true }
        if (state.activity.isNotEmpty()) {
            SectionLabel("Activity")
            records(state.activity) { (at, name, text) -> SettingRow(name, "$text · ${moment(at)}") }
        }
        if (adding) {
            var name by remember { mutableStateOf("") }
            var agents by remember { mutableStateOf(emptySet<String>()) }
            var rights by remember { mutableStateOf(setOf("tasks", "chats")) }
            var runs by remember { mutableIntStateOf(20) }
            val free = name.trim().let { it.length in 1..48 && state.keys.none { key -> key.name.equals(it, true) } }
            GlassDialog("Make a key", { adding = false }, DialogAction("Make it", enabled = free && agents.isNotEmpty() && rights.isNotEmpty() && !busy) {
                adding = false
                scope.launch {
                    busy = true
                    try { made = api.makeMcpKey(name, agents.toList(), rights.toList(), runs).made ?: error("No key") }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: RpcFailure.Http) { error = e.detail ?: "The server couldn’t make this key." }
                    catch (_: Exception) { error = "Couldn’t confirm the key. If it is in the list, revoke it and make another." }
                    finally { busy = false }
                }
            }, DialogAction("Cancel") { adding = false }, scrollBody = true) {
                DialogField(name, { name = it.take(48) }, "Name, for example the app’s")
                Text("Agents")
                ManyChips(state.agents, agents) { agents = it }
                Text("Rights")
                ManyChips(mcpRights.filter { it.first in state.rights }, rights) { rights = it }
                ChoiceChips(listOf(5, 20, 60, 200).map { it to "$it runs an hour" }, runs) { runs = it }
            }
        }
    }
}
