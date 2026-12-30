package bot.openbot.nativeapp.ui.editors

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.data.Workspace
import bot.openbot.nativeapp.ui.LocalModel
import bot.openbot.nativeapp.ui.chat.ModelChips
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** A workflow that is being changed. It lives as long as the app does, so turning the phone or opening a step loses nothing. */
internal class FlowDraft(detail: JsonObject) {
    val id = detail.record("summary").string("id")
    var title = detail.record("summary").string("title")
    var revision = detail.count("revision")
    var saved by mutableStateOf(detail.record("graph"))
    var graph by mutableStateOf(saved)
    val locked = saved.flowIsNewer((detail["format"] as? JsonPrimitive)?.longOrNull)
    val threads = ((detail["hostFormat"] as? JsonPrimitive)?.longOrNull ?: 1) >= 6
    var triggers by mutableStateOf(detail.rows("triggers"))
    val changed get() = graph != saved
}
internal object FlowDrafts { val open = mutableStateMapOf<String, FlowDraft>() }

private val stepNames = mapOf("trigger" to "Start", "agent" to "Agent", "llm" to "Model", "condition" to "Question", "approval" to "Approval", "output" to "Send", "prompt" to "Text", "asset" to "File", "image" to "Picture")
internal val flowTriggers = listOf("manual" to "When I start it", "schedule" to "On a schedule", "webhook" to "When a webhook comes in", "github" to "On a GitHub event", "email" to "When mail comes in", "discord" to "When mentioned in Discord", "slack" to "When mentioned in Slack", "telegram" to "When mentioned in Telegram", "message" to "On a message")
private val stepIcons = mapOf("trigger" to Icons.Rounded.PlayCircle, "agent" to Icons.Rounded.SmartToy, "llm" to Icons.Rounded.Memory, "condition" to Icons.Rounded.CallSplit, "approval" to Icons.Rounded.HowToReg, "output" to Icons.Rounded.Send, "prompt" to Icons.Rounded.Notes, "asset" to Icons.Rounded.AttachFile, "image" to Icons.Rounded.Image)
internal val flowTargets = listOf("notify" to "A notification", "chat-channel" to "An OpenBot channel", "file" to "A file", "channel" to "Another chat app", "email" to "Mail", "github" to "GitHub", "discord" to "Discord", "slack" to "Slack", "telegram" to "Telegram")

internal fun JsonObject.stepTitle(agents: Map<String, String>): String = setting("stepName").ifBlank {
    when (nodeKind) {
        "agent" -> agents[setting("agentId")] ?: "Agent"
        "trigger" -> flowTriggers.toMap()[setting("trigger")] ?: "Start"
        "image" -> if (setting("media") == "video") "Video" else "Picture"
        "output" -> "Send: " + (flowTargets.toMap()[setting("target")] ?: setting("target")).lowercase()
        else -> stepNames[nodeKind] ?: nodeKind
    }
}
internal fun JsonObject.stepText(): String = when (nodeKind) {
    "agent" -> setting("task"); "llm", "image" -> setting("prompt"); "condition" -> setting("rule"); "approval" -> setting("question"); "prompt" -> setting("text"); "asset" -> setting("file")
    "output" -> setting("message").ifBlank { setting("title") }
    "trigger" -> (get("schedule") as? JsonObject)?.takeIf { it.validSchedule() }?.scheduleText().orEmpty()
    else -> ""
}

@Composable
private fun Panel.StepRow(row: FlowStep, agents: Map<String, String>, problem: String?, click: (() -> Unit)?, trailing: @Composable () -> Unit = {}) {
    Row(Modifier.padding(start = (row.depth.coerceAtMost(6) * 20).dp)) {
        val branch = row.from.firstNotNullOfOrNull { it.text("branch") }
        SettingRow((when (branch) { "yes" -> "If yes: "; "no" -> "If no: "; else -> "" }) + row.node.stepTitle(agents), problem ?: row.node.stepText().take(160).ifBlank { null } ?: if (row.loose) "Not connected" else null,
            if (problem != null) Icons.Rounded.ErrorOutline else stepIcons[row.node.nodeKind] ?: Icons.Rounded.Extension, onClick = click, trailing = trailing)
    }
}

@Composable
private fun Panel.agentNames(show: @Composable (Map<String, String>) -> Unit) = load({ agents().associate { it.text("id").orEmpty() to it.text("name").orEmpty() } }) { show(it) }

/** Changes one workflow step by step. Nothing reaches the server before Save. */
@Composable
internal fun Panel.workflowEditPage(id: String) {
    val draft = FlowDrafts.open[id]
    if (draft == null) {
        load({ detail(id) }) { found -> LaunchedEffect(found) { FlowDrafts.open[id] = FlowDraft(found) } }
        return
    }
    var adding by remember { mutableStateOf<Pair<String, String?>?>(null) }
    var conflict by remember { mutableStateOf<JsonObject?>(null) }
    var linking by remember { mutableStateOf<String?>(null) }
    if (draft.locked) Hint("This workflow uses something newer than this app. You can look at it and run it here, and change it on a computer.")
    agentNames { agents ->
        val problems = draft.graph.flowProblems(agents.keys)
        val rows = draft.graph.flowRows()
        val loose = rows.filter { it.loose }
        (rows - loose.toSet()).forEach { row -> key(row.node.nodeId) { FlowEditRow(draft, row, agents, problems[row.node.nodeId], { adding = it }, { linking = it }) } }
        if (loose.isNotEmpty()) {
            SectionLabel("Not connected")
            Hint("These steps don’t run until a line leads to them.")
            loose.forEach { row -> key(row.node.nodeId) { FlowEditRow(draft, row, agents, problems[row.node.nodeId], { adding = it }, { linking = it }) } }
        }
        val notes = draft.graph.rows("nodes").size - draft.graph.flowSteps().size
        if (notes > 0) Hint("$notes notes and drawings stay as they are.")
        if (draft.changed) {
            action("Save workflow", problems.isEmpty() && !draft.locked) {
                try {
                    draft.revision = saveGraph(id, draft.revision, draft.graph)
                    draft.saved = draft.graph
                    draft.triggers = detail(id).rows("triggers")
                } catch (e: FlowConflict) { conflict = e.detail }
            }
            if (problems.isNotEmpty()) Hint(problems.size.let { if (it == 1) "One step needs something first." else "$it steps need something first." })
            press("Drop my changes") { draft.graph = draft.saved }
        }
        adding?.let { (after, branch) ->
            GlassSheet({ adding = null }, tag = "flow.add") { sheet ->
                Text("Add a step", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
                flowKinds.filter { (kind, _) -> kind !in setOf("image", "video", "asset") || api.has("workflows-media-v1") }.forEach { (kind, about) ->
                    val fits = draft.graph.addFlowStep(after, kind, branch)
                    if (fits != null) SettingRow(if (kind == "video") "Video" else stepNames[kind] ?: kind, about, stepIcons[kind] ?: Icons.Rounded.Movie, onClick = {
                        sheet.close { adding = null; draft.graph.addFlowStep(after, kind, branch)?.let { (graph, made) -> draft.graph = graph; open("workflow-step", id, made) } }
                    })
                }
            }
        }
        linking?.let { from ->
            val first = draft.graph.flowSteps().find { it.nodeId == from }
            GlassSheet({ linking = null }, tag = "flow.link") { sheet ->
                Text("Go on to", Modifier.padding(horizontal = 24.dp), style = MaterialTheme.typography.titleLarge)
                Hint("Going back to an earlier step makes a loop.")
                draft.graph.flowSteps().filter { it.nodeId != from }.forEach { to ->
                    (if (first?.nodeKind == "condition") listOf("yes", "no") else listOf(null)).forEach { branch ->
                        draft.graph.linkFlow(from, to.nodeId, branch)?.let { next ->
                            SettingRow((branch?.let { "If $it: " } ?: "") + to.stepTitle(agents), to.stepText().take(80).ifBlank { null }, stepIcons[to.nodeKind], onClick = { sheet.close { linking = null; draft.graph = next } })
                        }
                    }
                }
            }
        }
    }
    conflict?.let { theirs ->
        GlassDialog("Someone saved this workflow", "It changed on the server while you were working on it. Keep your version and replace theirs, or drop yours and load theirs?", { conflict = null },
            DialogAction("Keep mine", destructive = true) { conflict = null; change { draft.revision = saveGraph(id, theirs.count("revision"), draft.graph); draft.saved = draft.graph } },
            DialogAction("Load theirs") { conflict = null; FlowDrafts.open[id] = FlowDraft(theirs) })
    }
}

@Composable
private fun Panel.FlowEditRow(draft: FlowDraft, row: FlowStep, agents: Map<String, String>, problem: String?, add: (Pair<String, String?>) -> Unit, link: (String) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val id = row.node.nodeId
    StepRow(row, agents, problem, { open("workflow-step", draft.id, id) }) {
        if (!draft.locked) Box {
            IconButton({ menu = true }) { Icon(Icons.Rounded.MoreVert, "Options for ${row.node.stepTitle(agents)}") }
            DropdownMenu(menu, { menu = false }) {
                val kind = row.node.nodeKind
                if (kind == "condition") { DropdownMenuItem({ Text("Add a step on yes") }, { menu = false; add(id to "yes") }); DropdownMenuItem({ Text("Add a step on no") }, { menu = false; add(id to "no") }) }
                else DropdownMenuItem({ Text(if (kind == "output") "Add a text for it" else if (kind in setOf("prompt", "asset")) "Nothing to add here" else "Add a step after") }, { menu = false; add(id to null) }, enabled = kind !in setOf("prompt", "asset"))
                if (kind != "output") DropdownMenuItem({ Text("Go on to another step") }, { menu = false; link(id) })
                row.from.forEach { edge -> DropdownMenuItem({ Text("Cut the line from " + (draft.graph.flowSteps().find { it.nodeId == edge.string("from") }?.stepTitle(agents) ?: "a step")) }, { menu = false; draft.graph = draft.graph.cutFlow(edge.string("id")) }) }
                draft.graph.copyFlowStep(id)?.let { (graph, _) -> DropdownMenuItem({ Text("Copy") }, { menu = false; draft.graph = graph }) }
                if (kind != "trigger") DropdownMenuItem({ Text("Delete") }, { menu = false; draft.graph = draft.graph.removeFlowStep(id) })
            }
        }
    }
}

/** Everything that one step can be told. */
@Composable
internal fun Panel.workflowStepPage(id: String, step: String) {
    val draft = FlowDrafts.open[id] ?: return workflowEditPage(id)
    val node = draft.graph.flowSteps().find { it.nodeId == step } ?: return Hint("This step is no longer there.")
    fun set(vararg changes: Pair<String, Any?>) {
        if (draft.locked) return
        draft.graph = draft.graph.setFlowFields(step, changes.associate { (key, value) -> key to when (value) { null -> null; is JsonElement -> value; is Boolean -> JsonPrimitive(value); is Number -> JsonPrimitive(value); else -> JsonPrimitive(value.toString()) } })
    }
    @Composable fun words(key: String, label: String, limit: Int = 20_000) = field(label, node.setting(key), limit, true) { set(key to it) }
    val names = draft.graph.flowNames(step)
    if (node.nodeKind != "trigger") field("Name of this step", node.setting("stepName"), 80) { set("stepName" to it.ifEmpty { null }) }
    when (node.nodeKind) {
        "trigger" -> flowTrigger(draft, node, ::set)
        "agent" -> {
            load({ agents() }) { rows -> PickRow("Agent", rows.map { it.text("id").orEmpty() to it.text("name").orEmpty() }, node.setting("agentId")) { set("agentId" to it) } }
            words("task", "What should it do?")
            if (draft.threads) toggle("Run in a thread of its own", node.setting("runIn") == "thread") { set("runIn" to if (it) "thread" else "chat") }
            if (api.has("workflows-answers-v1")) answerFields(node.setting("answer")) { set("answer" to it.ifEmpty { null }) }
        }
        "llm" -> {
            words("prompt", "What should the model answer?")
            words("system", "How it should behave (optional)")
            flowModel(node, ::set)
            if (api.has("workflows-answers-v1")) answerFields(node.setting("answer")) { set("answer" to it.ifEmpty { null }) }
        }
        "condition" -> {
            if (names.isEmpty() || node.setting("check").isBlank()) { words("rule", "Question with a yes or no answer"); flowModel(node, ::set) }
            if (api.has("workflows-answers-v1") && (names.isNotEmpty() || node.setting("check").isNotBlank())) {
                field("Or a check without a model", node.setting("check"), 2_000) { set("check" to it.ifEmpty { null }) }
                Hint("For example: ${names.firstOrNull() ?: "score"} = \"done\", or ${names.firstOrNull() ?: "score"} > 5.")
            }
        }
        "approval" -> { words("question", "What do you want to be asked?"); Hint("The run waits until you approve or decline.") }
        "prompt" -> words("text", "Text")
        "asset" -> flowFile(node, ::set)
        "image" -> flowPicture(node, ::set)
        "output" -> flowOutput(draft, node, ::set)
    }
    if (names.isNotEmpty() && node.nodeKind !in setOf("trigger", "asset")) Hint("You can use these from earlier steps: " + names.joinToString { "{{$it}}" })
    if (node.nodeKind !in setOf("trigger", "prompt", "asset")) {
        val request = remember { operationId() }
        if (draft.changed) Hint("Save the workflow to run this step.") else {
            action("Run from here", warning = "Start a run at this step?") { val run = startRun(id, request, step); open("run", run.string("id"), id) }
            action("Run only this step", warning = "Run this step alone?") { runOneStep(id, step, operationId()) }
        }
    }
    if (node.nodeKind != "trigger" && !draft.locked) press("Delete this step") { draft.graph = draft.graph.removeFlowStep(step); back() }
}

@Composable
private fun answerFields(value: String, change: (String) -> Unit) {
    field("Fields that it answers with (optional)", value, 4_000, true, change)
    Hint("One to a line, such as score: number, reason: text, or kind: bug | idea. Later steps can use them.")
}

@Composable
private fun flowModel(node: JsonObject, set: (Array<Pair<String, Any?>>) -> Unit) {
    val peer = LocalTeam.current ?: return
    var open by remember { mutableStateOf(false) }
    val now = node.setting("model").takeIf { it.isNotBlank() }?.let { ModelChoice(node.setting("provider"), it, effort = node.setting("effort").ifBlank { null }) }
    SettingRow("Model", now?.let { it.model + (it.effort?.let { level -> " · $level" } ?: "") } ?: "Server default", Icons.Rounded.Memory, onClick = { open = !open })
    if (open) ModelChips(peer, now) { set(arrayOf("provider" to it?.provider, "model" to it?.model, "effort" to it?.effort)) }
}

@Composable
private fun Panel.flowTrigger(draft: FlowDraft, node: JsonObject, set: (Array<Pair<String, Any?>>) -> Unit) {
    val type = node.setting("trigger")
    val offered = flowTriggers.filter { (key, _) ->
        when (key) { type, "manual", "schedule", "webhook" -> true; "github" -> api.has("workflows-github-v1"); "email" -> api.has("workflows-email-v1"); "discord", "slack", "telegram" -> api.has("workflows-chats-v1"); else -> false }
    }
    PickRow("Starts", offered, type) { next ->
        if (next == type || draft.locked) return@PickRow
        set(arrayOf("trigger" to next, "connectionId" to if (next in setOf("discord", "slack", "telegram", "email")) "" else null, "placeId" to if (next in setOf("discord", "slack")) "" else null, "event" to when (next) { "github" -> "issue.opened"; "discord", "slack", "telegram" -> "mention"; else -> null },
            "filters" to if (next == "github") "notBot" else null, "timezone" to if (next == "schedule") java.time.ZoneId.systemDefault().id else null))
        draft.graph = draft.graph.setFlowSchedule(node.nodeId, if (next == "schedule") blankSchedule("daily", "09:00") else null)
    }
    when (type) {
        "schedule" -> {
            val schedule = node["schedule"] as? JsonObject ?: blankSchedule("daily", "09:00")
            val kind = schedule.text("kind")
            ChoiceChips(scheduleKinds.filter { it.first != "webhook" && it.first != "advanced" }, kind) { next -> if (next != kind) draft.graph = draft.graph.setFlowSchedule(node.nodeId, blankSchedule(next.orEmpty(), schedule.text("time") ?: "09:00")) }
            key(kind) { ScheduleFields(schedule, node.setting("timezone").ifBlank { "the server’s time zone" }) { name, value -> draft.graph = draft.graph.setFlowSchedule(node.nodeId, JsonObject(schedule + (name to value))) } }
        }
        "webhook" -> {
            val context = LocalContext.current
            val url = draft.triggers.find { it.text("nodeId") == node.nodeId }?.text("webhookUrl")
            if (url == null) Hint("Save the workflow, and the server makes the address.") else {
                SettingRow("Address", url, Icons.Rounded.Link, onClick = { copySecret(context, "Webhook address", url) }) { Icon(Icons.Rounded.ContentCopy, "Copy") }
                var secret by remember { mutableStateOf<WebhookSecret?>(null) }
                action("Make a new secret", warning = "The sender stops working until it has the new secret.") { secret = renewFlowSecret(draft.id, node.nodeId) }
                secret?.let { made ->
                    PrivateScreen()
                    Hint("The server shows this once. Copy it into the service that sends the webhook.")
                    SettingRow("Copy the secret", icon = Icons.Rounded.Key, onClick = { copySecret(context, "Webhook secret", made.secret) })
                    made.token?.let { token -> SettingRow("Copy the address with its token", "For services that can’t sign what they send", Icons.Rounded.Link, onClick = { copySecret(context, "Webhook address", url + (if ('?' in url) "&" else "?") + "token=" + token) }) }
                }
            }
            if (api.has("workflows-answers-v1")) answerFields(node.setting("answer")) { set(arrayOf("answer" to it.ifEmpty { null })) }
        }
        "github" -> flowGithub(draft, node, set)
        "email" -> {
            val peer = LocalTeam.current
            var box by remember { mutableStateOf<MailOverview?>(null) }
            LaunchedEffect(peer) { try { box = peer?.takeIf { it.can(MAIL) }?.mailOverview() } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
            val all = box
            if (all == null) Hint("The mailboxes show when the server answers.") else {
                PickRow("Mailbox", all.accounts.map { it.id to it.address }, node.setting("connectionId")) { set(arrayOf("connectionId" to it, "folder" to null)) }
                PickRow("Folder", listOf("" to "Inbox") + all.folders.filter { it.account == node.setting("connectionId") && it.selectable && all.rules.any { rule -> rule.folder == it.path } }.map { it.path to it.shown() }, node.setting("folder")) { set(arrayOf("folder" to it.ifEmpty { null })) }
            }
            field("Only from this sender (optional)", node.setting("from"), 200) { set(arrayOf("from" to it.ifEmpty { null })) }
            field("Only when it says (optional)", node.setting("text"), 200) { set(arrayOf("text" to it.ifEmpty { null })) }
            toggle("Only with files", node.setting("files") == "only") { set(arrayOf("files" to if (it) "only" else null)) }
        }
        "discord", "slack", "telegram" -> {
            flowPlace(type, node, set, any = true)
            field("Only when it says (optional)", node.setting("text"), 200) { set(arrayOf("text" to it.ifEmpty { null })) }
        }
        "message" -> Hint("This start can only be changed on a computer.")
    }
}

/** The connection and the place in it, for a chat app. */
@Composable
private fun Panel.flowPlace(app: String, node: JsonObject, set: (Array<Pair<String, Any?>>) -> Unit, any: Boolean, follow: Boolean = false) {
    load({ flowChats() }) { chats ->
        val mine = chats.filter { it.app == app }
        val now = node.setting("connectionId")
        if (mine.isEmpty() && !follow) Hint("Connect ${app.replaceFirstChar(Char::uppercase)} to this server first, in its settings.")
        PickRow("Connection", (if (follow) listOf("trigger" to "Where the message came from") else emptyList()) + mine.map { it.id to it.name } + (if (now.isNotBlank() && now != "trigger" && mine.none { it.id == now }) listOf(now to "As set") else emptyList()), now) { set(arrayOf("connectionId" to it, "placeId" to "")) }
        val places = mine.find { it.id == now }?.places.orEmpty()
        if (places.isNotEmpty() && app != "telegram") PickRow("Channel", (if (any) listOf("" to "Any channel") else emptyList()) + places, node.setting("placeId")) { set(arrayOf("placeId" to it)) }
    }
}

private val githubEvents = listOf("issue.opened" to "An issue is opened", "issue.closed" to "An issue is closed", "issue.labeled" to "An issue gets a label", "pr.opened" to "A pull request is opened", "pr.updated" to "A pull request gets commits", "pr.reviewRequested" to "A review is asked for",
    "pr.reviewSubmitted" to "A review is given", "pr.checksFailed" to "Checks fail", "pr.merged" to "A pull request is merged", "comment" to "A comment is written", "mention" to "OpenBot is mentioned", "assigned" to "OpenBot is assigned")
private val githubActions = listOf("comment" to "Comment", "label.add" to "Add labels", "label.remove" to "Remove labels", "assign" to "Assign someone", "review.request" to "Ask for a review", "review.approve" to "Approve", "review.changes" to "Ask for changes", "close" to "Close", "reopen" to "Open again", "issue.create" to "Open an issue")

@Composable
private fun Panel.flowGithub(draft: FlowDraft, node: JsonObject, set: (Array<Pair<String, Any?>>) -> Unit) {
    val request = remember { operationId() }
    load({ flowRepositories() }) { catalog ->
        if (!catalog.flag("connected")) Hint("Connect GitHub to this server first, in its settings.")
        val rows = catalog.rows("repositories")
        val now = node.setting("repositories").lines().filter { it.isNotBlank() }.ifEmpty { listOf(node.setting("repository")).filter { it.isNotBlank() } }
        ManyChips(rows.map { it.string("fullName") to it.string("fullName") } + now.filter { name -> rows.none { it.text("fullName") == name } }.map { it to it }, now.toSet()) { next -> set(arrayOf("repository" to next.firstOrNull().orEmpty(), "repositories" to next.joinToString("\n"))) }
        rows.filter { it.text("fullName") in now && it["events"] == JsonPrimitive(false) }.forEach { Hint("GitHub doesn’t send events from ${it.text("fullName")} yet.") }
    }
    val event = node.setting("event")
    PickRow("When", githubEvents, event) { set(arrayOf("event" to it)) }
    val filters = node.setting("filters").lines().filter { it.isNotBlank() }.toSet()
    SectionLabel("Only when")
    ManyChips(listOf("notBot" to "The author isn’t a bot", "firstTime" to "It’s their first time", "title" to "The title has a word") + if (event.startsWith("pr.")) listOf("branch" to "It goes to a branch") else emptyList(), filters) { set(arrayOf("filters" to it.joinToString("\n"))) }
    if ("title" in filters) field("Word in the title", node.setting("titleText"), 200) { set(arrayOf("titleText" to it)) }
    if ("branch" in filters) field("Branch", node.setting("branch"), 200) { set(arrayOf("branch" to it)) }
    field("Only with these labels, one to a line (optional)", node.setting("labels"), 2_000, true) { set(arrayOf("labels" to it.ifEmpty { null })) }
    if (!draft.changed) action("Run with the last event", warning = "Start a run with the newest event that GitHub sent?") { runLastEvent(draft.id, node.nodeId, request) }
}

@Composable
private fun Panel.flowOutput(draft: FlowDraft, node: JsonObject, set: (Array<Pair<String, Any?>>) -> Unit) {
    val target = node.setting("target").ifBlank { "notify" }
    val started = draft.graph.flowSteps().firstOrNull { it.nodeKind == "trigger" }?.setting("trigger")
    val offered = flowTargets.filter { (key, _) ->
        when (key) { target, "notify", "file" -> true; "chat-channel" -> api.has("workflows-channels-v1"); "github" -> api.has("workflows-github-v1"); "email" -> api.has("workflows-email-v1"); "channel" -> api.has("routine-results-v1"); else -> api.has("workflows-chats-v1") }
    }
    PickRow("Send to", offered, target) { next ->
        if (next == target) return@PickRow
        val follow = next == started
        set(arrayOf("target" to next, "connectionId" to if (next in setOf("discord", "slack", "telegram", "email")) if (follow) "trigger" else "" else null, "placeId" to null, "emoji" to null, "channelId" to null,
            "repository" to if (next == "github" && follow) "trigger" else null, "item" to if (next == "github") if (follow) "event" else "input" else null,
            "action" to when (next) { "github" -> "comment"; "discord", "slack", "telegram" -> if (follow) "reply" else "post"; "email" -> if (follow) "reply" else "send"; else -> null }))
    }
    val act = node.setting("action")
    @Composable fun message(label: String) = field(label, node.setting("message"), 20_000, true) { set(arrayOf("message" to it.ifEmpty { null })) }
    when (target) {
        "chat-channel" -> { load({ channels() }) { rows -> PickRow("Channel", rows.map { it.text("id").orEmpty() to it.text("name").orEmpty() }, node.setting("channelId")) { set(arrayOf("channelId" to it)) } }; message("Message (empty sends the result)") }
        "channel" -> { load({ flowChats() }) { chats ->
            val all = chats.flatMap { chat -> chat.places.map { "${chat.id}|${it.first}" to "${it.second} · ${chat.name}" } }
            PickRow("Place", all, "${node.setting("connectionId")}|${node.setting("placeId")}") { set(arrayOf("connectionId" to it.substringBefore('|'), "placeId" to it.substringAfter('|'))) }
        }; message("Message (empty sends the result)") }
        "discord", "slack", "telegram" -> {
            flowPlace(target, node, set, any = false, follow = started == target)
            ChoiceChips((if (started == target) listOf("reply" to "Reply") else emptyList()) + listOf("post" to "Post", "react" to "React"), act) { set(arrayOf("action" to it)) }
            if (act == "react") ChoiceChips((if (target == "telegram") listOf("👍", "👀", "🎉", "👌") else listOf("✅", "👀", "🎉", "❌")).map { it to it }, node.setting("emoji")) { set(arrayOf("emoji" to it)) } else message("Message (empty sends the result)")
        }
        "email" -> {
            val peer = LocalTeam.current
            var box by remember { mutableStateOf<MailOverview?>(null) }
            LaunchedEffect(peer) { try { box = peer?.takeIf { it.can(MAIL) }?.mailOverview() } catch (e: CancellationException) { throw e } catch (_: Exception) { } }
            if (started == "email") ChoiceChips(listOf("reply" to "Answer the mail", "send" to "Send a new mail"), act) { set(arrayOf("action" to it)) }
            PickRow("From", (if (started == "email") listOf("trigger" to "The mailbox it came to") else emptyList()) + box?.accounts.orEmpty().map { it.id to it.address }, node.setting("connectionId")) { set(arrayOf("connectionId" to it)) }
            if (act != "reply") { field("To", node.setting("to"), 2_000) { set(arrayOf("to" to it)) }; field("Subject", node.setting("title"), 1_000) { set(arrayOf("title" to it)) } }
            message("Text (empty sends the result)")
            toggle("Only save it as a draft", node.setting("mode") == "draft") { set(arrayOf("mode" to if (it) "draft" else "send")) }
        }
        "github" -> {
            load({ flowRepositories() }) { catalog -> PickRow("Repository", (if (started == "github") listOf("trigger" to "Where it started") else emptyList()) + catalog.rows("repositories").filter { it["canWrite"] == JsonPrimitive(true) }.map { it.string("fullName") to it.string("fullName") }, node.setting("repository")) { set(arrayOf("repository" to it)) } }
            PickRow("What to do", githubActions, act) { set(arrayOf("action" to it)) }
            if (act != "issue.create") PickRow("On", (if (started == "github") listOf("event" to "What started the run") else emptyList()) + listOf("input" to "The number in the result"), node.setting("item")) { set(arrayOf("item" to it)) }
            if (act == "issue.create") field("Title", node.setting("title"), 1_000) { set(arrayOf("title" to it)) }
            if (act in setOf("label.add", "label.remove", "issue.create")) field("Labels, one to a line", node.setting("labels"), 2_000, true) { set(arrayOf("labels" to it)) }
            if (act in setOf("assign", "review.request")) field("GitHub name of the person", node.setting("person"), 200) { set(arrayOf("person" to it)) }
            if (act == "close") ChoiceChips(listOf("completed" to "Done", "notPlanned" to "Not planned"), node.setting("reason").ifBlank { "completed" }) { set(arrayOf("reason" to it)) }
            if (act in setOf("comment", "review.approve", "review.changes", "close", "issue.create")) message("Text (empty sends the result)")
        }
        else -> { field("Title (optional)", node.setting("title"), 200) { set(arrayOf("title" to it.ifEmpty { null })) }; message("Message (empty sends the result)") }
    }
}

@Composable
private fun Panel.flowPicture(node: JsonObject, set: (Array<Pair<String, Any?>>) -> Unit) {
    val video = node.setting("media") == "video"
    val kind = if (video) "video" else "image"
    field(if (video) "What should the video show?" else "What should the picture show?", node.setting("prompt"), 20_000, true) { set(arrayOf("prompt" to it)) }
    Hint("Text and pictures from earlier steps go in too.")
    load({ flowMedia() }) { models ->
        // These two need only a signed-in subscription, so no list from the server names them.
        val own = listOf("gpt-image" to "GPT Image · ChatGPT subscription").filter { !video } + listOf("grok-imagine" to "Grok Imagine · Grok subscription")
        val mine = models.filter { kind in it.kinds }
        val now = node.setting("model")
        PickRow("Model", listOf("" to "Automatic") + own + mine.map { it.id to it.name } + (if (now.isNotBlank() && own.none { it.first == now } && mine.none { it.id == now }) listOf(now to "$now · not available") else emptyList()), now) { set(arrayOf("model" to it.ifEmpty { null })) }
        val model = mine.find { it.id == now }
        val aspects = model?.aspects?.ifEmpty { null } ?: if (video) listOf("1:1", "4:3", "16:9", "9:16") else listOf("1:1", "4:3", "16:9", "9:16", "4:5", "5:4")
        PickRow("Shape", aspects.map { it to it } + if (!video) listOf("custom" to "Own size") else emptyList(), node.setting("aspect").ifBlank { aspects.first() }) { set(arrayOf("aspect" to it, "width" to if (it == "custom") 1024 else null, "height" to if (it == "custom") 1024 else null)) }
        if (node.setting("aspect") == "custom") for (side in listOf("width", "height")) field(if (side == "width") "Width (64 to 4096)" else "Height (64 to 4096)", node.setting(side), 4) { text -> set(arrayOf(side to (text.filter(Char::isDigit).toIntOrNull() ?: 0))) }
        if (video) {
            val lengths = model?.durations?.ifEmpty { null } ?: listOf(6, 10)
            PickRow("Length", lengths.map { it to "$it seconds" }, node.setting("duration").toIntOrNull() ?: lengths.first()) { set(arrayOf("duration" to it)) }
        } else if (model == null || model.transparent) toggle("See-through background", node.setting("background") == "transparent") { set(arrayOf("background" to if (it) "transparent" else "solid")) }
        val sizes = model?.resolutions?.ifEmpty { null } ?: if (video) listOf("480p", "720p") else emptyList()
        if (sizes.isNotEmpty()) PickRow("Resolution", sizes.map { it to it }, node.setting("resolution").ifBlank { if ("720p" in sizes) "720p" else sizes.first() }) { set(arrayOf("resolution" to it)) }
        if (video && now == "grok-imagine") PickRow("Voice", listOf("" to "None", "ara" to "Ara", "eve" to "Eve", "leo" to "Leo", "rex" to "Rex"), node.setting("voice")) { set(arrayOf("voice" to it.ifEmpty { null })) }
    }
}

@Composable
private fun Panel.flowFile(node: JsonObject, set: (Array<Pair<String, Any?>>) -> Unit) {
    val ws = LocalModel.current.workspace.collectAsState().value
    val context = LocalContext.current
    SettingRow("File", node.setting("file").ifBlank { if (node.setting("fileId").isBlank()) "None yet" else "As set" }, Icons.Rounded.AttachFile)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && ws != null) change {
            val type = context.contentResolver.getType(uri).orEmpty()
            val name = uri.lastPathSegment?.substringAfterLast('/')?.take(200) ?: "picture"
            val bytes = withContext(Dispatchers.IO) { checkNotNull(context.contentResolver.openInputStream(uri)).use { it.readBytes() } }
            val sent = ws.uploadAttachment(name, type, bytes) { }
            set(arrayOf("fileId" to keepFlowPicture(sent.path), "file" to sent.name, "media" to null))
        }
    }
    press("Choose a picture from this phone") { pick.launch(arrayOf("image/png", "image/jpeg", "image/webp")) }
    var library by remember { mutableStateOf(false) }
    press("Choose from the server’s library") { library = true }
    if (library) load({ library().files }) { files ->
        val fit = files.filter { it.text("mimeType").orEmpty().let { type -> type in setOf("image/png", "image/jpeg", "image/webp") || api.has("workflows-media-clips-v1") && (type.startsWith("video/") || type.startsWith("audio/")) } }
        if (fit.isEmpty()) Hint("No picture, video or sound is in the library.")
        records(fit) { file -> SettingRow(file.text("name").orEmpty(), file.text("mimeType"), Icons.Rounded.Image, onClick = {
            val type = file.text("mimeType").orEmpty()
            set(arrayOf("fileId" to file.text("id"), "file" to file.text("name"), "media" to when { type.startsWith("video/") -> "video"; type.startsWith("audio/") -> "audio"; else -> null })); library = false
        }) }
    }
}

/** Tells an agent of the server what to change, and shows what it did. */
@Composable
internal fun Panel.workflowAskPage(id: String) {
    val peer = LocalTeam.current ?: return Hint("Waiting for the server.")
    if (!peer.can(FLOW_BUILDER)) return Hint("This server can’t change a workflow by itself. It came with a later version of OpenBot.")
    val scope = rememberCoroutineScope()
    var agent by remember { mutableStateOf<String?>(null) }
    var task by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf<List<bot.openbot.nativeapp.protocol.Message>>(emptyList()) }
    var working by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    var text by remember { mutableStateOf("") }
    val events by peer.taskRevision.collectAsState()
    suspend fun read() { val owner = agent; val thread = task; if (owner != null && thread != null) peer.readThread(owner, thread).let { messages = it.messages; working = it.turn != null } }
    LaunchedEffect(peer) { try { peer.openFlowBuilder(id).let { agent = it.first; task = it.second }; read() } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = integrationError(e) } }
    LaunchedEffect(peer, events, working) { try { read(); while (working) { delay(3000); read() } } catch (e: CancellationException) { throw e } catch (e: Exception) { problem = integrationError(e) } }
    if (FlowDrafts.open[id]?.changed == true) Hint("You have changes that aren’t saved. Save them first, or they clash with what the agent changes.")
    messages.filter { it.kind == "text" && it.text.isNotBlank() }.takeLast(30).forEach { row ->
        Surface(Modifier.fillMaxWidth().padding(start = if (row.isUser) 48.dp else 12.dp, end = if (row.isUser) 12.dp else 48.dp), shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp), color = if (row.isUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer) {
            Text(flowBuilderText(row.text), Modifier.padding(14.dp))
        }
    }
    if (messages.isEmpty() && problem == null) Hint("Say what should change, such as: also send the result to me by mail.")
    if (working) LinearProgressIndicator(Modifier.fillMaxWidth())
    problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    field("What should change?", text, 20_000, true) { text = it }
    press("Ask", text.isNotBlank() && !working && agent != null) {
        val said = text
        text = ""
        working = true
        problem = null
        scope.launch {
            try { task = peer.askFlowBuilder(id, said, operationId(), emptyList()); FlowDrafts.open.remove(id); read() } catch (e: CancellationException) { throw e }
            catch (e: Exception) { text = said; working = false; problem = integrationError(e) }
        }
    }
    press("See the workflow") { FlowDrafts.open.remove(id); open("workflow", id) }
}
