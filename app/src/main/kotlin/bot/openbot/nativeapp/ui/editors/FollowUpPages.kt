package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.LocalModel
import bot.openbot.nativeapp.ui.Routes
import bot.openbot.nativeapp.ui.chat.ThreadRow
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/** These pages are for every member, so they don't go through the administrator's editors. */
internal val memberPages = mapOf("dashboard" to "Dashboard", "threads" to "Threads", "follow-ups" to "Follow-ups", "offers" to "Offers", "mail" to "Mail", "mail-thread" to "Mail", "mail-write" to "Write a mail", "mail-accounts" to "Mail accounts", "mail-account" to "Mail account", "mail-rules" to "Sorting by sender", "mail-library" to "Templates and signatures")

/** One page that reads and changes a single record, for any member. */
internal class Desk<T>(private val scope: CoroutineScope, private val haptic: (Int) -> Unit) {
    var value by mutableStateOf<T?>(null)
    var busy by mutableStateOf(false)
    var problem by mutableStateOf<String?>(null)
    suspend fun read(run: suspend () -> T) {
        try { value = run(); problem = null } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = integrationError(e) }
    }
    fun act(run: suspend () -> T) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try { value = run(); haptic(Haptic.CONFIRM) } catch (e: CancellationException) { throw e }
            catch (e: RpcFailure.Http) { problem = e.detail ?: integrationError(e); haptic(Haptic.REJECT) }
            catch (e: Exception) { problem = integrationError(e); haptic(Haptic.REJECT) } finally { busy = false }
        }
    }
}

@Composable
internal fun <T> rememberDesk(key: Any?): Desk<T> {
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    return remember(key) { Desk(scope, haptic) }
}

@Composable
internal fun MemberPage(ws: Workspace, peer: IntegrationSession, page: String, id: String, child: String, revision: Long, back: () -> Unit, navigate: (String) -> Unit) {
    when (page) {
        "dashboard" -> return DashboardScreen(ws, peer, id, revision, navigate)
        "mail" -> return MailBoxPage(ws, peer, revision, navigate)
        "mail-thread" -> return MailThreadPage(ws, peer, child, revision, back, navigate)
        "mail-write" -> return MailWritePage(ws, peer, id, child, back)
        "mail-accounts" -> return MailAccountsPage(peer, revision, navigate)
        "mail-account" -> return MailAccountPage(peer, id, back)
        "mail-rules" -> return MailRulesPage(peer, revision)
        "mail-library" -> return MailLibraryPage(peer, revision)
    }
    Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
        when (page) {
            "threads" -> AllThreads(ws, peer, navigate)
            "follow-ups" -> FollowUpsPage(ws, peer, revision, navigate)
            "offers" -> OffersPage(ws, peer, revision, navigate)
        }
    }
}

@Composable
private fun AllThreads(ws: Workspace, peer: IntegrationSession, navigate: (String) -> Unit) {
    val model = LocalModel.current
    val state by ws.state.collectAsStateWithLifecycle()
    val events by peer.taskRevision.collectAsStateWithLifecycle()
    val desk = rememberDesk<List<Pair<String, AgentTask>>>(peer)
    var filter by remember { mutableStateOf("open") }
    val bots = state.bots.filterNot { it.hidden }
    LaunchedEffect(peer, events, bots.map { it.id }) { delay(200); desk.read { peer.allThreads(bots.map { it.id }) } }
    ChoiceChips(listOf("open" to "Open", "busy" to "Working", "closed" to "Archived"), filter) { filter = it }
    desk.problem?.let { Text(it, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error) }
    val rows = desk.value?.filter { (_, task) -> when (filter) { "busy" -> task.busy; "closed" -> task.closed; else -> !task.closed } }
    if (rows == null) { if (desk.problem == null) SettingsSkeleton(4); return }
    if (rows.isEmpty()) Hint(if (filter == "busy") "No thread is working now." else "No threads here.")
    records(rows) { (agent, task) ->
        val bot = bots.find { it.id == agent }
        ThreadRow(task, 0, bot?.name) {
            if (bot != null) {
                model.openTask.value = bot.threadId to task.id
                navigate(Routes.chat(bot.id))
            }
        }
    }
}

@Composable
private fun FollowUpsPage(ws: Workspace, peer: IntegrationSession, revision: Long, navigate: (String) -> Unit) {
    if (!peer.can(FOLLOW_UPS)) return Empty("Not on this server", "Follow-ups came with a later version of OpenBot.")
    val model = LocalModel.current
    val state by ws.state.collectAsStateWithLifecycle()
    val desk = rememberDesk<FollowUps>(peer)
    var tab by remember { mutableStateOf("open") }
    var settings by remember { mutableStateOf(false) }
    LaunchedEffect(peer, revision) { desk.read { peer.followUps() } }
    val all = desk.value
    if (desk.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    desk.problem?.let { Text(it, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error) }
    if (all == null) { if (desk.problem == null) SettingsSkeleton(4); return }
    LaunchedEffect(all.reviewing) { while (all.reviewing) { delay(5000); desk.read { peer.followUps() } } }
    if (settings) return FollowUpSettings(all, desk.busy, { settings = false }) { next, recent ->
        settings = false
        desk.act { peer.changeFollowUp("settings") { put("settings", next); put("revision", all.revision); put("recent", recent) } }
    }
    val on = all.settings["enabled"] == JsonPrimitive(true)
    SettingRow(if (on) "On" else "Off", if (on) all.checked?.let { "Last look ${moment(it)}" } ?: "The first look is still to come" else "Let OpenBot notice what still waits in your chats", Icons.Rounded.Tune, onClick = { settings = true })
    all.issue?.let { Hint(followIssues[it] ?: "The last check is incomplete.") }
    if (on) TextButton({ desk.act { peer.changeFollowUp("review") } }, Modifier.padding(horizontal = 12.dp), enabled = !desk.busy && !all.reviewing) { Text(if (all.reviewing) "Looking…" else "Look now") }
    if (peer.can(FOLLOW_CONTROLS)) FollowControlsPart(peer, all, state.bots.associate { it.id to it.name }, revision)
    ChoiceChips(listOf("open" to "Open", "later" to "Later", "done" to "Done"), tab) { tab = it }
    val now = System.currentTimeMillis()
    val rows = all.items.filter { item -> when (tab) { "later" -> item.state == "open" && (item.snoozed ?: 0) > now; "done" -> item.state != "open"; else -> item.state == "open" && (item.snoozed ?: 0) <= now } }
        .sortedWith(compareByDescending<FollowUp> { it.pinned }.thenByDescending { it.id in all.today })
    if (rows.isEmpty()) Hint(if (tab == "open") "Nothing waits for you." else "Nothing here.")
    for (item in rows) key(item.id) {
        val bot = state.bots.find { it.id == item.agent }
        fun act(action: String) = desk.act { peer.changeFollowUp("item") { put("id", item.id); put("action", action) } }
        Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
                Text(item.title, style = MaterialTheme.typography.titleMedium)
                Text(item.reason, style = MaterialTheme.typography.bodyMedium)
                Text("“${item.evidence}”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(listOfNotNull(followTopics.toMap()[item.topic], bot?.name, item.due?.let { "due ${it.take(10)}" }, item.snoozed?.takeIf { it > now }?.let { "back ${moment(it)}" }).joinToString(" · "), style = MaterialTheme.typography.labelMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (item.state == "open") {
                        if (bot != null && item.draft != null) FilledTonalButton({ model.composer(ws.saved.place.id, bot.id, null, bot.threadId).insert(item.draft); navigate(Routes.chat(bot.id)) }) { Text("Use the draft") }
                        TextButton({ act("done") }, enabled = !desk.busy) { Text("Done") }
                        if ((item.snoozed ?: 0) > now) TextButton({ act("unsnooze") }, enabled = !desk.busy) { Text("Bring back") }
                        else TextButton({ desk.act { peer.changeFollowUp("snooze") { put("id", item.id); put("until", wireTime(System.currentTimeMillis() + 86_400_000)) } } }, enabled = !desk.busy) { Text("Tomorrow") }
                        TextButton({ act(if (item.pinned) "unpin" else "pin") }, enabled = !desk.busy) { Text(if (item.pinned) "Unpin" else "Pin") }
                        TextButton({ act("dismiss") }, enabled = !desk.busy) { Text("Not needed") }
                    } else TextButton({ act("reopen") }, enabled = !desk.busy) { Text("Open again") }
                    if (bot != null && item.message != null) TextButton({ navigate(Routes.chat(bot.id, null, item.message)) }) { Text("In chat") }
                }
            }
        }
    }
}

/** How much OpenBot speaks up, what it reads, and the calendar events it noticed. */
@Composable
private fun FollowControlsPart(peer: IntegrationSession, follow: FollowUps, names: Map<String, String>, revision: Long) {
    val desk = rememberDesk<FollowControls>(peer)
    LaunchedEffect(peer, revision) { desk.read { peer.followControls() } }
    val controls = desk.value ?: return
    desk.problem?.let { Text(it, Modifier.padding(horizontal = 20.dp), color = MaterialTheme.colorScheme.error) }
    PickRow("Speaks up", attentionLevels, controls.attention) { level -> desk.act { peer.setAttention(controls.revision, level) } }
    // A source needs an agent that reads it. The one that reads it now stays; a new source goes to the first follow-up agent.
    val reader = follow.agents.firstOrNull()?.first
    if (follow.mailboxes.isNotEmpty() || controls.accounts.isNotEmpty()) SectionLabel("What it reads")
    for ((id, address) in follow.mailboxes) {
        val source = controls.mailboxes.find { it.id == id }
        SettingRow(address, source?.let { "Read by ${names[it.agent] ?: "an agent"}" } ?: "Not read", Icons.Rounded.Mail, trailing = {
            Switch(source != null, { on ->
                val next = if (on) reader?.let { controls.mailboxes + FollowSource(id, it) } else controls.mailboxes.filterNot { it.id == id }
                if (next != null && next.size <= 10) desk.act { peer.setFollowSources(controls.revision, next, controls.calendars) }
            }, enabled = !desk.busy && (source != null || reader != null && controls.mailboxes.size < 10))
        })
    }
    for (account in controls.accounts) {
        val source = controls.calendars.find { it.id == account.id }
        val agent = account.agents?.firstOrNull() ?: reader
        SettingRow(account.name, source?.let { "Read by ${names[it.agent] ?: "an agent"}" } ?: "Not read", Icons.Rounded.CalendarMonth, trailing = {
            Switch(source != null, { on ->
                val next = if (on) agent?.let { controls.calendars + FollowSource(account.id, it) } else controls.calendars.filterNot { it.id == account.id }
                if (next != null && next.size <= 5) desk.act { peer.setFollowSources(controls.revision, controls.mailboxes, next) }
            }, enabled = !desk.busy && (source != null || agent != null && controls.calendars.size < 5))
        })
    }
    controls.issue?.let { Hint(if (it == "access") "An agent can’t read a chosen calendar any more. Choose it again or connect it once more." else "The calendar couldn’t be reached.") }
    val open = controls.events.filter { it.state == "open" }.sortedBy { it.start }
    if (open.isNotEmpty()) {
        SectionLabel("From your calendar")
        records(open) { event ->
            SettingRow(event.title, listOfNotNull(event.reason, moment(event.start), names[event.agent]).joinToString(" · "), Icons.Rounded.Event, trailing = {
                Row {
                    TextButton({ desk.act { peer.clearFollowEvents(listOf(event.id), true) } }, enabled = !desk.busy) { Text("Done") }
                    TextButton({ desk.act { peer.clearFollowEvents(listOf(event.id), false) } }, enabled = !desk.busy) { Text("Not needed") }
                }
            })
        }
        if (open.size > 1) TextButton({ desk.act { peer.clearFollowEvents(open.map { it.id }, false) } }, Modifier.padding(horizontal = 12.dp), enabled = !desk.busy) { Text("Clear all ${open.size}") }
    }
    controls.cleared?.let { (count, at) ->
        SettingRow("$count cleared", "You can bring them back", Icons.AutoMirrored.Rounded.Undo, trailing = {
            TextButton({ desk.act { peer.restoreFollowEvents(at) } }, enabled = !desk.busy) { Text("Undo") }
        })
    }
}

@Composable
private fun FollowUpSettings(all: FollowUps, busy: Boolean, cancel: () -> Unit, save: (JsonObject, Boolean) -> Unit) {
    val old = all.settings
    fun words(key: String) = (old[key] as? JsonArray)?.map { it.jsonPrimitive.content }?.toSet()
    var on by remember { mutableStateOf(old.flag("enabled")) }
    var topics by remember { mutableStateOf(words("topics").orEmpty()) }
    var agents by remember { mutableStateOf(words("agentIds")) }
    var focus by remember { mutableStateOf(old.text("focus").orEmpty()) }
    var from by remember { mutableStateOf(old.count("startHour").toInt()) }
    var to by remember { mutableStateOf(old.count("endHour").toInt()) }
    var alerts by remember { mutableStateOf(old.flag("alerts")) }
    var github by remember { mutableStateOf(old.flag("github")) }
    var mailbox by remember { mutableStateOf(old.text("mailboxId")) }
    var reader by remember { mutableStateOf(old.text("mailAgentId")) }
    var recent by remember { mutableStateOf(false) }
    toggle("Notice what still waits", on) { on = it }
    if (on) {
        SectionLabel("What to look for")
        ManyChips(followTopics, topics) { topics = it }
        SectionLabel("Where to look")
        toggle("All agents’ chats", agents == null) { all -> agents = if (all) null else emptySet() }
        agents?.let { chosen -> ManyChips(all.agents, chosen) { agents = it } }
        if (all.mailboxes.isNotEmpty()) {
            PickRow("Mailbox", listOf<Pair<String?, String>>(null to "None") + all.mailboxes, mailbox) { mailbox = it; if (it == null) reader = null else if (reader == null) reader = all.agents.firstOrNull()?.first }
            if (mailbox != null) PickRow("Agent that reads it", all.agents.filter { agents == null || it.first in agents.orEmpty() }.map { it.first as String? to it.second }.ifEmpty { listOf(null to "Choose an agent above first") }, reader) { reader = it }
        }
        if (all.github) toggle("Pull requests on GitHub", github) { github = it }
        field("Anything to pay attention to", focus, 400, true) { focus = it }
        SectionLabel("When")
        PickRow("From", (0..23).map { it to "%02d:00".format(it) }, from) { from = it; if (to <= it) to = it + 1 }
        PickRow("Until", (from + 1..24).map { it to "%02d:00".format(it) }, to) { to = it }
        toggle("Tell me about new ones", alerts) { alerts = it }
        if (!old.flag("enabled")) toggle("Also look through the last days", recent) { recent = it }
    }
    val valid = !on || topics.isNotEmpty() && agents?.isEmpty() != true && focus.length <= 400 && (mailbox == null || reader != null && (agents == null || reader in agents.orEmpty()))
    Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
        Button({
            save(buildJsonObject {
                put("enabled", on); put("topics", JsonArray(followTopics.map { it.first }.filter { it in topics }.map(::JsonPrimitive))); put("timezone", java.time.ZoneId.systemDefault().id)
                put("startHour", from); put("endHour", to); put("alerts", alerts)
                put("agentIds", agents?.let { JsonArray(it.map(::JsonPrimitive)) } ?: JsonNull); put("focus", focus); put("mailboxId", mailbox); put("mailAgentId", reader); put("github", github)
            }, recent)
        }, Modifier.fillMaxWidth(), enabled = valid && !busy) { Text("Save") }
        TextButton(cancel, Modifier.fillMaxWidth()) { Text("Cancel") }
    }
}

@Composable
private fun OffersPage(ws: Workspace, peer: IntegrationSession, revision: Long, navigate: (String) -> Unit) {
    if (!peer.can(ASSISTANCE)) return Empty("Not on this server", "Offers came with a later version of OpenBot.")
    val model = LocalModel.current
    val state by ws.state.collectAsStateWithLifecycle()
    val desk = rememberDesk<Assistance>(peer)
    LaunchedEffect(peer, revision) { desk.read { peer.assistance() } }
    val all = desk.value
    if (desk.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    desk.problem?.let { Text(it, Modifier.padding(20.dp), color = MaterialTheme.colorScheme.error) }
    if (all == null) { if (desk.problem == null) SettingsSkeleton(4); return }
    val agent = all.settings.text("agentId")
    val bot = state.bots.find { it.id == agent }
    all.issue?.let { Hint(assistanceIssues[it] ?: "Offers are paused.") }
    if (all.offers.isEmpty()) Hint(if (agent == null) "Choose an agent below. It then looks for clashes, work that can go on, and next steps, and offers to help." else "No offers now.")
    for (offer in all.offers) key(offer.id) {
        fun act(action: String) = desk.act { peer.changeAssistance(all.revision, "offer") { put("id", offer.id); put("version", offer.version); put("action", action) } }
        Surface(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.padding(16.dp), Arrangement.spacedBy(6.dp)) {
                Text(offer.message, style = MaterialTheme.typography.titleSmall)
                offer.sources.firstOrNull()?.let { Text("“${it.second}”", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (bot != null) FilledTonalButton({
                        // Accepting only opens the chat with the draft, so nothing is sent before the person sends it.
                        desk.act { peer.changeAssistance(all.revision, "offer") { put("id", offer.id); put("version", offer.version); put("action", "accept") }.also {
                            model.composer(ws.saved.place.id, bot.id, null, bot.threadId).insert(offer.draft)
                            navigate(Routes.chat(bot.id))
                        } }
                    }, enabled = !desk.busy) { Text("Yes, please") }
                    TextButton({ act(if (offer.later == null) "later" else "resume") }, enabled = !desk.busy) { Text(if (offer.later == null) "Later" else "Now after all") }
                    TextButton({ act("dismiss") }, enabled = !desk.busy) { Text("No thanks") }
                    TextButton({ act("stop") }, enabled = !desk.busy) { Text("Stop offers like this") }
                }
            }
        }
    }
    SectionLabel("Settings")
    fun set(change: Map<String, JsonElement>) = desk.act { peer.changeAssistance(all.revision, "settings") { put("settings", JsonObject(all.settings + change)) } }
    val names = state.bots.associate { it.id to it.name }
    PickRow("Agent and model", listOf<Pair<String?, String>>(null to "Off") + all.choices.map { it.string("agentId") + "|" + it.string("selection") to "${names[it.string("agentId")] ?: "Agent"} · ${it.string("model")}" + if (it.flag("priced")) "" else " · no known price" },
        agent?.let { "$it|${all.settings.text("selection")}" }) { choice ->
        val unpriced = all.choices.find { "${it.string("agentId")}|${it.string("selection")}" == choice }?.flag("priced") == false
        set(mapOf("agentId" to (choice?.substringBefore('|')?.let(::JsonPrimitive) ?: JsonNull), "selection" to (choice?.substringAfter('|')?.let(::JsonPrimitive) ?: JsonNull)) + if (unpriced) mapOf("allowUnpriced" to JsonPrimitive(true)) else emptyMap())
    }
    if (agent != null) {
        PickRow("How often", listOf("quiet" to "Rarely", "normal" to "Now and then", "active" to "Often"), all.settings.string("frequency")) { set(mapOf("frequency" to JsonPrimitive(it))) }
        toggle("Tell me when there is an offer", all.settings.flag("contact")) { set(mapOf("contact" to JsonPrimitive(it))) }
        val limit = (all.settings["dailyLimitCents"] as? JsonPrimitive)?.longOrNull
        PickRow("Most to spend in a day", (listOf<Long?>(null, 25, 50, 100, 200, 500, 1000) + limit).distinct().map { it to (it?.let { cents -> "$" + "%.2f".format(cents / 100.0) } ?: "No limit") }, limit) { set(mapOf("dailyLimitCents" to (it?.let(::JsonPrimitive) ?: JsonNull))) }
        val reserve = all.settings.count("reservePercent")
        PickRow("Keep for yourself", (listOf(0L, 10, 20, 30, 50) + reserve).distinct().sorted().map { it to if (it == 0L) "Nothing" else "$it% of the account’s limit" }, reserve) { set(mapOf("reservePercent" to JsonPrimitive(it))) }
        if (all.cost > 0) Hint("Used today: $" + "%.2f".format(all.cost / 1_000_000.0))
    }
}
