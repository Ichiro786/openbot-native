package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

// Pages for the server settings that host v0.96 and v0.97 added. Each part shows only when the host offers it.

@Composable
internal fun Panel.hostSettingPage(page: String) {
    when (page) {
        "screen-control" -> screenControlPage()
        "skill-defaults" -> skillDefaultsPage()
        "provider-accounts" -> providerAccountsPage()
    }
}

@Composable
private fun Panel.screenControlPage() = load({ screenPolicy() }) { policy ->
    Hint("This decides who may see and use the server’s screen from a phone or another computer.")
    PickRow("Who may control it", screenAccess, policy.access) { access ->
        // Letting every member in is the widest change, so it asks first.
        change(if (access == "members") "Let everyone on this server see and control the server’s screen?" else null) { setScreenPolicy(access, policy.askOnHost) }
    }
    if (policy.askAvailable) {
        toggle("Ask on the server’s computer first", policy.askOnHost) { on -> change { setScreenPolicy(policy.access, on) } }
        Hint(if (policy.askOnHost) "Someone at the server’s computer must allow each session." else "A session starts without a question on the server’s computer.")
    } else Hint("This computer can’t ask before a session starts, so the choice above decides alone.")
}

@Composable
private fun Panel.skillDefaultsPage() {
    if (api.has("agent-skill-limit-v1")) load({ skillLimit() }) { limit ->
        SectionLabel("Skills of one agent")
        PickRow("Most skills", limit.choices.map { it to "$it skills" }, limit.limit) { chosen -> change { setSkillLimit(chosen, limit.choices) } }
        Hint("An agent with more skills reads more before each task.")
    }
    if (api.has("new-agent-skills-v1")) {
        val team = LocalTeam.current
        load({
            val chosen = newAgentSkills()
            // Names come from the skills that agents already hold. The host keeps the ids.
            val known = linkedMapOf<String, String>()
            if (team != null) for (agent in agents().map { it.string("id") }.take(24)) {
                try { team.agentSkills(agent).installed.forEach { known.putIfAbsent(it.string("skillId"), it.string("name")) } }
                catch (e: CancellationException) { throw e } catch (_: Exception) {}
            }
            chosen to known
        }) { (chosen, known) ->
            SectionLabel("Skills for new agents")
            if (chosen.isEmpty()) Hint("New agents start without extra skills. Add one that your agents already use.")
            records(chosen) { id ->
                SettingRow(known[id] ?: id.substringAfterLast('/'), "Every new agent gets this", Icons.Rounded.AutoAwesome, trailing = {
                    TextButton({ change { setNewAgentSkill(id, false) } }, enabled = !busy) { Text("Remove") }
                })
            }
            val offer = known.filterKeys { it !in chosen }
            if (offer.isNotEmpty()) {
                SectionLabel("Add from your agents")
                records(offer.entries.toList()) { (id, name) ->
                    SettingRow(name, null, Icons.Rounded.Add, onClick = { change { setNewAgentSkill(id, true) } })
                }
            }
        }
    }
}

private fun percentLeft(window: UsageWindow) = "${(100 - window.percent).coerceIn(0.0, 100.0).toInt()}% left"

@Composable
private fun Panel.providerAccountsPage() {
    var said by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    said?.let { SettingRow(it, icon = Icons.Rounded.Info) }
    load({
        val labels = if (has("provider-accounts-v1")) post("provider-accounts-v1", "admin/providers/accounts/list").obj().rows("providers").associate { row ->
            row.string("provider") to row.rows("accounts").associate { it.string("id") to (it.text("label") ?: it.text("email") ?: if (it.string("id") == "default") "First account" else "Account") }
        } else emptyMap()
        Triple(labels, if (has("member-account-usage-v1")) accountUsage() else emptyList(), if (has("provider-account-speeds-v1")) accountSpeeds() else emptyList())
    }) { (labels, usage, speeds) ->
        fun account(provider: String, id: String) = labels[provider]?.get(id) ?: if (id == "default") "First account" else "Account"
        val providers = (usage.map { it.provider } + speeds.map { it.provider } + labels.keys).distinct()
        if (providers.isEmpty()) Empty("No provider accounts", "Sign in to a provider under Providers, and its accounts show here.")
        for (provider in providers) {
            SectionLabel(providerNames[provider] ?: provider)
            for (row in usage.filter { it.provider == provider }) {
                val main = row.primary ?: row.secondary
                SettingRow(account(provider, row.account), listOfNotNull(row.primary?.let(::percentLeft), row.secondary?.let { "${percentLeft(it)} this week" }.takeIf { row.primary != null },
                    main?.resets?.let { "renews ${moment(it)}" }, "credits ready".takeIf { row.credits }).joinToString(" · ").ifEmpty { "No reading yet" }, Icons.Rounded.DataUsage)
                main?.let { window ->
                    LinearProgressIndicator({ (window.percent / 100).toFloat().coerceIn(0f, 1f) }, Modifier.fillMaxWidth().padding(horizontal = 32.dp).clip(MaterialTheme.shapes.small))
                }
            }
            if (api.has("usage-refresh-v1") && usage.any { it.provider == provider }) press("Read usage again") {
                scope.launch {
                    said = try { if (api.refreshUsage(provider)) { updates++; null } else "${providerNames[provider] ?: provider} didn’t answer. The last reading stays." }
                    catch (e: CancellationException) { throw e } catch (_: Exception) { "The server couldn’t read the usage now." }
                }
            }
            val fast = speeds.filter { it.provider == provider }
            if (fast.isNotEmpty()) for ((id, models) in fast.groupBy { it.account }) SettingRow(account(provider, id),
                models.joinToString { listOfNotNull(it.model, "fast".takeIf { _ -> it.fast != null }, "fastest".takeIf { _ -> it.ultrafast != null }).joinToString(" ") }, Icons.Rounded.Speed)
            if (api.has("provider-download-v1")) providerDownload(provider)
        }
        if (api.has("custom-provider-unreadable-v1")) unreadable()
    }
}

@Composable
private fun Panel.providerDownload(provider: String) {
    val found by produceState<ProviderDownload?>(null, provider, updates) {
        value = try { api.providerDownload(provider) } catch (e: CancellationException) { throw e } catch (_: Exception) { null }
    }
    found?.takeIf { it.bytes > 0 }?.let { size ->
        SettingRow("Downloaded program", "${bytes(size.bytes)} in ${size.versions} ${if (size.versions == 1L) "version" else "versions"}", Icons.Rounded.Download, trailing = {
            TextButton({ change("Delete the downloaded ${providerNames[provider] ?: provider} program from the server? Agents on it stop until it downloads again.") { removeProviderDownload(provider) } }, enabled = !busy) { Text("Delete") }
        })
    }
}

@Composable
private fun Panel.unreadable() = load({ unreadableProviders() }) { rows ->
    if (rows.isEmpty()) return@load
    SectionLabel("Custom providers that couldn’t be read")
    Hint("The server couldn’t read the models of these providers. Remove one to stop the server from trying.")
    records(rows) { row ->
        SettingRow(row.name ?: row.key, if (row.wholeList) "No model could be read" else "Some models couldn’t be read", Icons.Rounded.ReportProblem, trailing = {
            TextButton({ change("Remove ${row.name ?: row.key} from this list?") { removeUnreadable(row.key) } }, enabled = !busy) { Text("Remove") }
        })
    }
}

