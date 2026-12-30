package bot.openbot.nativeapp.ui.editors

import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.ZoneId

private fun JsonObject.label(vararg keys: String) = keys.firstNotNullOfOrNull { text(it) }

private val runWords = mapOf("running" to "Running", "approval" to "Waits for you", "stopping" to "Stopping", "done" to "Done", "failed" to "Failed", "stopped" to "Stopped", "skipped" to "Skipped")
private val runIcons = mapOf("running" to Icons.Rounded.PlayCircle, "approval" to Icons.Rounded.NotificationImportant, "stopping" to Icons.Rounded.StopCircle, "done" to Icons.Rounded.CheckCircle, "failed" to Icons.Rounded.ErrorOutline, "stopped" to Icons.Rounded.StopCircle, "skipped" to Icons.Rounded.SkipNext)
private val runSources = mapOf("manual" to "started by hand", "schedule" to "on schedule", "webhook" to "from a webhook", "github" to "from GitHub", "discord" to "from Discord", "telegram" to "from Telegram", "slack" to "from Slack", "email" to "from a mail")

@Composable
internal fun Panel.workflowPage(page: String, id: String, child: String) {
    when (page) {
        "workflows" -> workflowList(id)
        "workflow" -> workflowDetail(id)
        "workflow-edit" -> workflowEditPage(id)
        "workflow-step" -> workflowStepPage(id, child)
        "workflow-ask" -> workflowAskPage(id)
        "workflow-queue" -> workflowQueue(id)
        "versions" -> load({ versions(id) }) { rows ->
            Hint("The server keeps a version when you save, before a run and before you go back to an older one.")
            records(rows) { version ->
                val versionId = version.text("id").orEmpty()
                SettingRow("Revision ${version["revision"] ?: ""}", listOfNotNull(when (version.text("kind")) { "run" -> "before a run"; "restore" -> "before going back"; else -> "saved" }, version.text("at")?.millis()?.let { moment(it) }).joinToString(" · "),
                    Icons.Rounded.History, onClick = if (versionId.isEmpty()) null else ({ open("version", id, versionId) }))
            }
        }
        "version" -> load({ version(id, child) to agents().associate { it.text("id").orEmpty() to it.text("name").orEmpty() } }) { (graph, agents) ->
            graph.flowRows().forEach { row -> SettingRow(row.node.stepTitle(agents), row.node.stepText().take(160).ifBlank { null }) }
            action("Go back to this version", warning = "Replace the workflow as it is now with this version? What it is now is kept as a version too.",
                close = true) { restore(id, child); FlowDrafts.open.remove(id) }
        }
        "runs" -> workflowRuns(id)
        "run" -> workflowRun(id, child)
        "github-events" -> {
            if (!api.has("workflows-github-v1")) Text("Workflow GitHub events are not offered by this host.")
            else load({ github(id) }) { rows ->
                records(rows) { delivery ->
                    SettingRow(delivery.label("event", "type", "action") ?: "Delivery",
                        delivery.label("status", "at", "receivedAt", "repository"))
                }
            }
        }
        else -> Text("Editor unavailable")
    }
}

@Composable
private fun Panel.workflowList(folder: String) {
    var creating by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Pair<String, String>?>(null) }
    var placing by remember { mutableStateOf<String?>(null) }
    val folded = api.has(FLOW_FOLDERS)
    press("New workflow") { creating = true }
    if (creating) TextDialog("New workflow", "", "Name", 160, { creating = false }, "Create") { name -> change { val made = createFlow(name, newGraph()); open("workflow-edit", made) } }
    load({ workflows() to if (folded) flowFolders() else null }) { (rows, folders) ->
        val here = rows.filter { (folders?.placed?.get(it.text("id")) ?: "") == folder }
        if (folder.isEmpty()) folders?.folders?.forEach { (id, name) ->
            SettingRow(name, folders.placed.values.count { it == id }.let { if (it == 1) "1 workflow" else "$it workflows" }, Icons.Rounded.Folder, onClick = { open("workflows", id) }) {
                IconButton({ naming = id to name }) { Icon(Icons.Rounded.Edit, "Rename $name") }
            }
        }
        if (folded && folder.isEmpty()) SettingRow("New folder", icon = Icons.Rounded.CreateNewFolder, onClick = { naming = "" to "" })
        if (here.isEmpty()) Hint(if (folder.isEmpty()) "No workflow yet. A workflow runs steps one after another: agents, models, questions and messages." else "This folder is empty.")
        records(here) { row ->
            val flow = row.text("id").orEmpty()
            val last = row["lastRun"] as? JsonObject
            SettingRow(row.text("title") ?: "Workflow", if (row["paused"] == JsonPrimitive(true)) "Paused" else last?.let { "${runWords[it.text("status")] ?: "Ran"} · ${moment(it.string("at").millis())}" } ?: "Never run",
                if (last?.text("status") == "approval") Icons.Rounded.NotificationImportant else Icons.Rounded.AccountTree, onClick = { open("workflow", flow) }) {
                if (folded && folders?.folders?.isNotEmpty() == true) IconButton({ placing = flow }) { Icon(Icons.Rounded.DriveFileMove, "Move to a folder") }
            }
        }
        placing?.let { flow -> GlassDialog("Move to", { placing = null }, DialogAction("Close") { placing = null }, scrollBody = true) {
            (listOf<Pair<String?, String>>(null to "No folder") + folders?.folders.orEmpty()).forEach { (id, name) -> SettingRow(name, icon = Icons.Rounded.Folder, onClick = { placing = null; change { changeFlowFolder("place") { put("workflowIds", JsonArray(listOf(JsonPrimitive(flow)))); put("folderId", id) } } }) }
        } }
    }
    naming?.let { (id, name) -> TextDialog(if (id.isEmpty()) "New folder" else "Rename folder", name, "Name", 80, { naming = null }) { text ->
        change { if (id.isEmpty()) changeFlowFolder("create") { put("id", operationId()); put("name", text) } else changeFlowFolder("rename") { put("folderId", id); put("name", text) } }
    } }
    if (folder.isNotEmpty()) action("Delete this folder", warning = "Delete the folder? Its workflows stay and go back to the list.", close = true) { changeFlowFolder("delete") { put("folderId", folder) } }
}

@Composable
private fun Panel.workflowDetail(id: String) {
    var renaming by remember { mutableStateOf(false) }
    val peer = LocalTeam.current
    load({ detail(id) to agents().associate { it.text("id").orEmpty() to it.text("name").orEmpty() } }) { (detail, agents) ->
        val summary = detail.record("summary")
        val graph = detail.record("graph")
        val paused = summary["paused"] == JsonPrimitive(true)
        LaunchedEffect(detail) { FlowDrafts.open[id]?.let { if (!it.changed) FlowDrafts.open.remove(id) } }
        SettingRow(summary.string("title"), if (paused) "Paused" else (summary["lastRun"] as? JsonObject)?.let { "${runWords[it.text("status")] ?: "Ran"} · ${moment(it.string("at").millis())}" } ?: "Never run", Icons.Rounded.AccountTree, onClick = { renaming = true }) { Icon(Icons.Rounded.Edit, "Rename") }
        detail.rows("triggers").forEach { trigger -> trigger.text("nextDueAt")?.let { Hint("Next run: ${moment(it.millis())}") } }
        val request = remember { operationId() }
        action("Run now", graph.flowProblems(agents.keys).isEmpty(), "Start a run of ${summary.text("title")}?") { val run = startRun(id, request); open("run", run.string("id"), id) }
        SectionLabel("Steps")
        graph.flowRows().forEach { row -> SettingRow((row.from.firstNotNullOfOrNull { it.text("branch") }?.let { "If $it: " } ?: "") + row.node.stepTitle(agents), row.node.stepText().take(160).ifBlank { null }) }
        SettingRow(if (FlowDrafts.open[id]?.changed == true) "Go on editing" else "Edit the steps", icon = Icons.Rounded.Edit, onClick = { open("workflow-edit", id) })
        if (peer?.can(FLOW_BUILDER) == true) SettingRow("Change it by asking", "An agent of the server edits it for you", Icons.Rounded.AutoAwesome, onClick = { open("workflow-ask", id) })
        SectionLabel("More")
        SettingRow("Runs", icon = Icons.Rounded.History, onClick = { open("runs", id) })
        SettingRow("Versions", icon = Icons.Rounded.Restore, onClick = { open("versions", id) })
        if (graph.flowSteps().any { it.setting("trigger") == "github" }) SettingRow("GitHub events", icon = Icons.Rounded.Code, onClick = { open("github-events", id) })
        if (api.has(FLOW_QUEUE)) {
            val overlap = summary["concurrency"] as? JsonObject
            val mode = overlap?.text("mode") ?: "skip"
            PickRow("When it starts again while it runs", listOf("skip" to "Skip the new start", "queue" to "Wait in line", "parallel" to "Run both"), mode) { next -> change { setFlowOverlap(id, next, 3) } }
            if (mode == "parallel") PickRow("Runs at the same time", listOf(2, 3, 5, 10).map { it to "$it" }, (overlap?.get("limit") as? JsonPrimitive)?.intOrNull ?: 3) { most -> change { setFlowOverlap(id, "parallel", most) } }
            if (mode != "skip") SettingRow("Waiting starts", icon = Icons.Rounded.HourglassEmpty, onClick = { open("workflow-queue", id) })
        }
        if (api.has("workflows-portable-v1")) SaveDocument("${summary.string("title")}.json", "Save as a file") {
            val file = api.exportFlow(id)
            file.text("text")?.toByteArray() ?: throw RpcFailure.Http(400, "The server can’t make a file of this workflow.")
        }
        if (api.has("workflows-pause-v1")) action(if (paused) "Resume" else "Pause", warning = if (paused) null else "It doesn’t start by itself until you resume it.") { pause(id, !paused) }
        action("Delete workflow", warning = "Permanently delete ${summary.text("title")} and its runs, for everyone on this server?", close = true) { deleteFlow(id); FlowDrafts.open.remove(id) }
        if (renaming) TextDialog("Rename", summary.string("title"), "Name", 160, { renaming = false }) { name -> change { title(id, name) } }
    }
}

@Composable
private fun Panel.workflowQueue(id: String) = load({ flowQueue(id) }) { queue ->
    Hint(if (queue.count("total") == 0L) "Nothing waits." else "${queue.count("total")} starts wait for their turn.")
    records(queue.rows("items")) { item ->
        val waiting = item.string("id")
        SettingRow(item.string("item").ifBlank { "Start ${runSources[item.text("source")] ?: ""}" }, moment(item.string("receivedAt").millis()), Icons.Rounded.HourglassEmpty) {
            IconButton({ change { queuedFlow(id, waiting, true) } }, enabled = !busy) { Icon(Icons.Rounded.PlayArrow, "Run now") }
            IconButton({ change { queuedFlow(id, waiting, false) } }, enabled = !busy) { Icon(Icons.Rounded.Close, "Remove") }
        }
    }
    if (queue.count("total") > 0) action("Remove all", warning = "Drop every start that waits?") { clearFlowQueue(id) }
    action("Stop all runs", warning = "Stop every run of this workflow that is going on?") { stopAllFlowRuns(id) }
}

@Composable
private fun Panel.workflowRuns(id: String) {
    var older by remember { mutableStateOf<List<JsonObject>>(emptyList()) }
    var next by remember { mutableStateOf<String?>(null) }
    var paged by remember { mutableStateOf(false) }
    load({ runs(id) }) { page ->
        LaunchedEffect(page) { if (!paged) next = page.text("nextBefore") }
        records((page.rows("runs") + older).distinctBy { it.record("run").text("id") }) { row ->
            val run = row.record("run")
            SettingRow("Run ${run["number"]?.jsonPrimitive?.contentOrNull ?: ""}", listOfNotNull(runWords[run.text("status")] ?: run.text("status"), run.text("item") ?: runSources[run.text("source")], moment(run.string("startedAt").millis())).joinToString(" · "), runIcons[run.text("status")],
                onClick = { open("run", run.string("id"), id) })
        }
        next?.let { before -> action("Show older runs") { val more = runs(id, before); older = older + more.rows("runs"); next = more.text("nextBefore"); paged = true } }
    }
}

@Composable
private fun Panel.workflowRun(id: String, workflow: String) {
    load({
        val found = runDetail(id)
        val flow = found.record("run").string("workflowId").ifBlank { workflow }
        // A deleted workflow leaves its runs without the names of their steps.
        val graph = try { detail(flow).record("graph") } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { null }
        Triple(found, graph, agents().associate { it.text("id").orEmpty() to it.text("name").orEmpty() })
    }) { (found, graph, agents) ->
        val run = found.record("run")
        val status = run.string("status")
        LaunchedEffect(status, updates) { if (status in setOf("running", "stopping")) { kotlinx.coroutines.delay(4000); updates++ } }
        SettingRow("Run ${run["number"]?.jsonPrimitive?.contentOrNull ?: ""}", listOfNotNull(runWords[status] ?: status, runSources[run.text("source")], moment(run.string("startedAt").millis())).joinToString(" · "), runIcons[status])
        run.text("error")?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        val order = graph?.flowRows()?.map { it.node.nodeId }.orEmpty()
        found.rows("steps").sortedBy { step -> order.indexOf(step.text("nodeId")).let { if (it < 0) 999 else it } }.forEach { step -> key(step.string("id")) {
            var open by remember { mutableStateOf(false) }
            val stepId = step.string("id")
            val node = graph?.flowSteps()?.find { it.nodeId == step.text("nodeId") }
            val state = step.string("status")
            SettingRow(node?.stepTitle(agents) ?: "A step that was removed", listOfNotNull(if (step["waiting"] == JsonPrimitive(true)) "In line" else runWords[state] ?: state, step.text("branch")?.let { "answer: $it" }, step["attempt"]?.jsonPrimitive?.intOrNull?.takeIf { it > 1 }?.let { "try $it" }).joinToString(" · "),
                runIcons[state], onClick = if (step.text("output") != null || step.text("error") != null) ({ open = !open }) else null)
            if (state == "approval") {
                Text(node?.setting("question")?.ifBlank { null } ?: "Approve to go on.")
                action("Approve") { decide(stepId, true) }
                action("Decline", warning = "Decline? The run stops here.") { decide(stepId, false) }
            }
            (step["startWait"] as? JsonObject)?.let { wait -> Hint("${wait.string("provider")} didn’t start." + (wait.text("retryAt")?.let { " Next try ${moment(it.millis())}." } ?: "")) }
            if (step["inputShortened"] == JsonPrimitive(true)) Hint("What it got was too long, so it saw only a part.")
            if (open) {
                step.text("error")?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                step.text("output")?.let { output -> androidx.compose.foundation.text.selection.SelectionContainer { Text(output) } }
            }
            if (state == "failed" || state == "stopped") { val request = remember(stepId) { operationId() }; action("Try this step again") { retryStep(stepId, request) } }
            if (state == "running") action("Stop this step", warning = "Stop only this step?") { stopStep(stepId) }
        } }
        if (status in setOf("running", "approval")) action("Stop the run", warning = "Stop this run? Steps that haven’t run are skipped.") { stopRun(id) }
    }
}
