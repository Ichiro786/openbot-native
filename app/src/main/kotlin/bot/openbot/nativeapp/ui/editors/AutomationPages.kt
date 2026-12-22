package bot.openbot.nativeapp.ui.editors

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import bot.openbot.nativeapp.ui.common.SectionLabel
import bot.openbot.nativeapp.ui.common.SettingRow
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.ZoneId

private fun JsonObject.label(vararg keys: String) = keys.firstNotNullOfOrNull { text(it) }

@Composable
internal fun Panel.routinePage(page: String, id: String) {
    if (page == "calendar") {
        SectionLabel("Manage schedules")
        load({ agents() }) { rows ->
            records(rows) { agent ->
                SettingRow(agent.string("name"), "Bot routines", Icons.Rounded.Schedule, onClick = { open("agent-routines", agent.string("id")) })
            }
        }
        if (api.has("channel-chats-v1")) load({ channels() }) { rows ->
            records(rows) { channel ->
                SettingRow(channel.string("name"), "Channel routines", Icons.Rounded.Groups, onClick = { open("channel-routines", channel.string("id")) })
            }
        }
        if (!api.has("routine-calendar-v1")) {
            SettingRow("Calendar unavailable", "This host does not share scheduled runs.", Icons.Rounded.EventBusy)
            return
        }
        load({
            val from = LocalDate.now()
            calendar(from.toString(), from.plusDays(30).toString())
        }) { snapshot ->
            for (key in listOf("scheduled", "history", "routines")) {
                SectionLabel(key.replaceFirstChar { it.uppercase() })
                records(runCatching { snapshot.rows(key) }.getOrDefault(emptyList())) { row ->
                    SettingRow(row.label("name", "title", "routineId", "id") ?: "Routine",
                        row.label("status", "at", "nextRunAt", "scheduledAt"), Icons.Rounded.Event)
                }
            }
        }
        return
    }
    val owner = RoutineOwner(if (page == "channel-routines") "channel" else "agent", id)
    SectionLabel("New routine")
    var name by remember { mutableStateOf("") }
    var instruction by remember { mutableStateOf("") }
    var time by remember { mutableStateOf("09:00") }
    var date by remember { mutableStateOf("") }
    var active by remember { mutableStateOf(true) }
    field("Name", name, 80) { name = it }
    field("Instruction", instruction, 100000, true) { instruction = it }
    field("Time (HH:mm)", time, 5) { time = it }
    field("Date for once (yyyy-MM-dd, blank for daily)", date, 10) { date = it }
    toggle("Active", active) { active = it }
    val zone = remember { ZoneId.systemDefault().id }
    action("Create routine", name.isNotBlank() && instruction.isNotBlank()) {
        saveRoutine(owner, null, name, instruction, active, zone, schedule(time, date))
    }
    SectionLabel("Routines")
    load({ routines(owner) }) { rows ->
        records(rows) { routine ->
            val routineId = routine.text("id").orEmpty()
            val schedule = runCatching { routine.record("trigger").record("schedule") }.getOrNull()
            SettingRow(routine.text("name").orEmpty(),
                listOfNotNull(schedule?.text("kind"), schedule?.text("time"), schedule?.text("date"))
                    .joinToString(" · ").ifEmpty { null })
            if (routineId.isNotEmpty()) {
                action("Test routine", warning = "Run ${routine.text("name")} now?") {
                    routineAction(owner, routineId, RoutineAction.TEST)
                }
                load({ routineAction(owner, routineId, RoutineAction.RUNS) }) { runs ->
                    records(runs) { run ->
                        SettingRow("Run", run.label("status", "startedAt", "at"))
                    }
                }
                action("Delete routine", warning = "Permanently delete ${routine.text("name")}?") {
                    routineAction(owner, routineId, RoutineAction.DELETE)
                }
            }
        }
    }
}

@Composable
internal fun Panel.workflowPage(page: String, id: String, child: String) {
    when (page) {
        "workflows" -> {
            var newTitle by remember { mutableStateOf("") }
            field("New workflow title", newTitle, 160) { newTitle = it }
            action("Create workflow", newTitle.isNotBlank()) { title(null, newTitle) }
            SectionLabel("Workflows")
            load({ workflows() }) { rows ->
                records(rows) { row ->
                    val summary = (row["summary"] as? JsonObject) ?: row
                    val workflowId = summary.text("id").orEmpty()
                    SettingRow(summary.label("title", "name") ?: "Workflow",
                        if (summary["paused"] == JsonPrimitive(true)) "Paused" else summary.text("status"),
                        onClick = if (workflowId.isEmpty()) null else ({ open("workflow", workflowId) }))
                }
            }
        }
        "workflow" -> load({ detail(id) }) { detail ->
            val summary = detail.record("summary")
            val revision = detail.count("revision")
            var editedTitle by remember { mutableStateOf(summary.text("title").orEmpty()) }
            field("Title", editedTitle, 160) { editedTitle = it }
            action("Rename", editedTitle.isNotBlank() && editedTitle != summary.text("title")) { title(id, editedTitle) }
            SettingRow("Revision", revision.toString())
            val graph = detail.record("graph")
            val steps = runCatching { chain(graph) }.getOrNull()
            if (steps == null) {
                Text("This workflow graph is not a single trigger to agent chain, so step editing " +
                    "is unavailable here. It is left unchanged on the host.",
                    style = MaterialTheme.typography.bodyMedium)
            } else {
                SectionLabel("Steps")
                records(steps) { node ->
                    val fields = runCatching { node.record("fields") }.getOrNull()
                    SettingRow(node.text("kind").orEmpty(),
                        fields?.label("task", "trigger", "agentId"))
                }
                var agentId by remember { mutableStateOf("") }
                var task by remember { mutableStateOf("") }
                load({ agents() }) { agents ->
                    records(agents) { agent ->
                        SettingRow(agent.text("name").orEmpty(),
                            if (agentId == agent.text("id")) "Selected" else null,
                            onClick = { agentId = agent.text("id").orEmpty() })
                    }
                }
                field("Step task", task, 20000, true) { task = it }
                action("Add agent step and save", agentId.isNotEmpty() && task.isNotBlank()) {
                    saveGraph(id, revision, appendAgent(graph, agentId, task))
                }
            }
            val request = remember { operationId() }
            action("Start run", warning = "Start a run of ${summary.text("title")}?") { startRun(id, request) }
            SettingRow("Runs", onClick = { open("runs", id) })
            SettingRow("Versions", onClick = { open("versions", id) })
            SettingRow("GitHub events", onClick = { open("github-events", id) })
            if (api.has("workflows-pause-v1")) {
                val paused = summary["paused"] == JsonPrimitive(true)
                action(if (paused) "Resume workflow" else "Pause workflow") { pause(id, !paused) }
            }
            action("Delete workflow", warning = "Permanently delete ${summary.text("title")}?",
                close = true) { deleteFlow(id) }
        }
        "versions" -> load({ versions(id) }) { rows ->
            records(rows) { version ->
                val versionId = version.text("id").orEmpty()
                SettingRow("Revision ${version["revision"] ?: ""}",
                    version.label("kind", "at", "createdAt"),
                    onClick = if (versionId.isEmpty()) null else ({ open("version", id, versionId) }))
            }
        }
        "version" -> load({ version(id, child) }) { graph ->
            val steps = runCatching { chain(graph) }.getOrNull()
            if (steps == null) Text("This version graph cannot be previewed as a simple chain here.")
            else records(steps) { node ->
                val fields = runCatching { node.record("fields") }.getOrNull()
                SettingRow(node.text("kind").orEmpty(), fields?.label("task", "trigger", "agentId"))
            }
            action("Restore this version", warning = "Replace the current workflow graph with this version?",
                close = true) { restore(id, child) }
        }
        "runs" -> load({ runs(id) }) { snapshot ->
            val rows = runCatching { snapshot.rows("runs") }.getOrDefault(emptyList())
            records(rows) { run ->
                val runId = run.text("id").orEmpty()
                SettingRow("Run", run.label("status", "startedAt", "at"),
                    onClick = if (runId.isEmpty()) null else ({ open("run", runId) }))
            }
        }
        "run" -> load({ runDetail(id) }) { snapshot ->
            val run = snapshot.record("run")
            SettingRow("Status", run.label("status", "state"))
            val steps = runCatching { snapshot.rows("steps") }.getOrDefault(emptyList()) +
                runCatching { run.rows("steps") }.getOrDefault(emptyList())
            records(steps) { step ->
                val stepId = step.text("id").orEmpty()
                SettingRow(step.label("title", "name", "kind") ?: "Step", step.label("status", "state"))
                if (stepId.isNotEmpty()) {
                    val request = remember(stepId) { operationId() }
                    action("Retry step", warning = "Retry this step?") { retryStep(stepId, request) }
                    action("Approve step") { decide(stepId, true) }
                    action("Reject step", warning = "Reject this step?") { decide(stepId, false) }
                }
            }
            action("Stop run", warning = "Stop this workflow run?", close = true) { stopRun(id) }
        }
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
