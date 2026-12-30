package bot.openbot.nativeapp.ui.editors

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import bot.openbot.nativeapp.ui.chat.ModelChips
import bot.openbot.nativeapp.ui.common.*
import io.github.ichiro786.openbotnative.data.openbot.*
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal val scheduleKinds = listOf("daily" to "Every day", "weekdays" to "Weekdays", "weekly" to "Weekly", "monthly" to "Monthly", "hourly" to "Hourly", "interval" to "Repeating",
    "once" to "Once", "custom" to "Cron", "webhook" to "Webhook")

@Composable
internal fun Panel.routinePage(page: String, id: String) {
    if (page == "calendar") return calendarPage()
    val owner = remember(page, id) { RoutineOwner(if (page == "channel-routines") "channel" else "agent", id) }
    var editing by remember { mutableStateOf<RoutineRow?>(null) }
    var creating by remember { mutableStateOf(false) }
    once.value?.let { SecretDialog(it) { once.value = null } }
    if (creating || editing != null) return routineEditor(owner, editing, { creating = false; editing = null }) { once.value = it }
    FilledTonalButton({ creating = true }, Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Icon(Icons.Rounded.Add, null); Spacer(Modifier.width(8.dp)); Text("New routine") }
    load({ routineRows(owner) }) { rows ->
        records(rows) { row -> key(row.id) { routineRow(owner, row, { editing = row }) { once.value = it } } }
    }
}

@Composable
private fun Panel.routineRow(owner: RoutineOwner, row: RoutineRow, edit: () -> Unit, secret: (WebhookSecret) -> Unit) {
    var open by remember { mutableStateOf(false) }
    var showing by remember { mutableStateOf<String?>(null) }
    var typing by remember { mutableStateOf(false) }
    val draft = row.draft
    SettingRow(draft.name, listOfNotNull(
        when {
            row.ended != null -> if (row.cutOff) "Stopped at its end time" else "Finished"
            row.hold != null -> row.hold.words()
            row.pausedByRun -> "Paused by its last run"
            !draft.active -> "Off"
            else -> null
        },
        if (draft.webhook != null) "Starts from a webhook" else draft.schedule?.scheduleText(),
        row.next?.takeIf { draft.active && row.ended == null && draft.webhook == null }?.let { "next ${moment(it)}" },
    ).joinToString(" · "), if (draft.webhook != null) Icons.Rounded.Webhook else if (row.hold != null) Icons.Rounded.WarningAmber else Icons.Rounded.Schedule, onClick = { open = !open })
    if (!open) return
    Column(Modifier.padding(start = 12.dp), Arrangement.spacedBy(8.dp)) {
        Hint(draft.instruction.take(400))
        row.script?.let { script ->
            SettingRow("Check script", "$script runs first, and the agent starts only if it finds something", Icons.Rounded.Code) {
                if (api.has("routine-check-scripts-v1")) TextButton({ change("Remove the check script? The agent then runs every time.") { removeCheckScript(owner, row.id) } }) { Text("Remove") }
            }
        }
        draft.webhook?.let { hook ->
            val clipboard = LocalClipboardManager.current
            hook.url?.let { url -> SettingRow("Address", url, Icons.Rounded.Link, onClick = { clipboard.setText(AnnotatedString(url)) }) { Icon(Icons.Rounded.ContentCopy, "Copy") } }
                ?: Hint("The server has no public address for webhooks yet.")
            if (hook.unreadable) Hint("The server can’t read the saved secret any more. Renew it.")
            action("Renew secret", warning = "The sender stops working until it has the new secret.") { val made = renewWebhook(owner, row.id); secret(made) }
            if (api.has("webhook-sender-secret-v1")) TextButton({ typing = true }) { Text("Use a secret from the sender") }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(edit, enabled = !busy) { Text("Edit") }
            FilledTonalButton({ change("Run ${draft.name} now?") { testRoutine(owner, row) } }, enabled = !busy) { Text("Run now") }
            FilledTonalButton({ showing = if (showing == "runs") null else "runs" }) { Text("Runs") }
            if (draft.webhook != null) FilledTonalButton({ showing = if (showing == "events") null else "events" }) { Text("Received") }
            OutlinedButton({ change("Permanently delete ${draft.name}?") { deleteRoutine(owner, row) } }, enabled = !busy) { Text("Delete") }
        }
        showing?.let { what -> key(what) {
            load({ if (what == "runs") routineRuns(owner, row.id) else webhookActivity(owner, row.id) }) { runs ->
                records(runs) { run ->
                    SettingRow(moment(run.at), listOfNotNull(runWords[run.status] ?: run.status.replaceFirstChar(Char::uppercase), run.note, run.error?.take(400)).joinToString(" · "), when (run.status) {
                        "succeeded", "started" -> Icons.Rounded.CheckCircle
                        "failed", "interrupted" -> Icons.Rounded.ErrorOutline
                        "needs-attention" -> Icons.Rounded.NotificationImportant
                        "running" -> Icons.Rounded.PlayCircle
                        else -> Icons.Rounded.Schedule
                    })
                }
            }
        } }
    }
    if (typing) TextDialog("Secret from the sender", "", "Secret", 1_024, { typing = false }) { value -> change { setWebhookSecret(owner, row.id, value) } }
}

@Composable
private fun SecretDialog(secret: WebhookSecret, dismiss: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    GlassDialog("Webhook secret", dismiss, DialogAction("Copy secret") { clipboard.setText(AnnotatedString(secret.secret)); dismiss() }, DialogAction("Close", onClick = dismiss), scrollBody = true) {
        Text("The server shows this once. Copy it into the service that sends the webhook.", style = MaterialTheme.typography.bodyMedium)
        androidx.compose.foundation.text.selection.SelectionContainer { Text(secret.secret, style = MaterialTheme.typography.bodyMedium) }
        secret.token?.let { token ->
            Text("Services that can’t sign may add this token to the address instead:", style = MaterialTheme.typography.bodySmall)
            androidx.compose.foundation.text.selection.SelectionContainer { Text(token, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun Panel.routineEditor(owner: RoutineOwner, before: RoutineRow?, close: () -> Unit, secret: (WebhookSecret) -> Unit) {
    var draft by remember { mutableStateOf(before?.draft ?: RoutineDraft()) }
    var original by remember { mutableStateOf(before) }
    val peer = LocalTeam.current
    androidx.activity.compose.BackHandler(onBack = close)
    LaunchedEffect(before?.id) {
        if (before == null || owner.channel || !api.has("routine-results-v1")) return@LaunchedEffect
        try {
            val place = api.resultPlace(owner, before.id)
            original = before.copy(draft = before.draft.copy(result = place))
            draft = draft.copy(result = place)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Exception) { }
    }
    SectionLabel(if (before == null) "New routine" else "Edit routine")
    field("Name", draft.name, 80) { draft = draft.copy(name = it) }
    field("What should happen?", draft.instruction, 100_000, true) { draft = draft.copy(instruction = it) }
    SectionLabel("When")
    val schedule = draft.schedule
    val kind = if (draft.webhook != null) "webhook" else schedule?.text("kind")
    val kinds = scheduleKinds.filter { (key, _) ->
        when (key) {
            "webhook" -> api.has("events-v1") && api.has("routine-recovery-v1") && (before == null || before.draft.webhook != null)
            "once" -> api.has("routines-once-v1") && before?.draft?.webhook == null
            else -> before?.draft?.webhook == null
        }
    } + if (kind == "advanced") listOf("advanced" to "As set") else emptyList()
    ChoiceChips(kinds, kind) { next -> if (next != kind) draft = if (next == "webhook") draft.copy(schedule = null, webhook = Webhook(null, null, JsonArray(emptyList())))
        else if (next == "advanced") draft else draft.copy(webhook = null, schedule = blankSchedule(next, schedule?.text("time") ?: "09:00")) }
    fun put(key: String, value: JsonElement) { draft = draft.copy(schedule = JsonObject(checkNotNull(draft.schedule) + (key to value))) }
    if (schedule != null) {
        ScheduleFields(schedule, draft.zone, ::put)
    }
    draft.webhook?.let { hook ->
        field("Only this event type (optional)", hook.event.orEmpty(), 256) { draft = draft.copy(webhook = hook.copy(event = it)) }
        SectionLabel("Only when these fields match")
        hook.filters.forEachIndexed { index, item ->
            val row = item.jsonObject
            fun update(next: JsonObject?) { draft = draft.copy(webhook = hook.copy(filters = JsonArray(hook.filters.toMutableList().apply { if (next == null) removeAt(index) else set(index, next) }))) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    field("Field, such as /action", row.text("pointer").orEmpty(), 2_048) { update(JsonObject(row + ("pointer" to JsonPrimitive(it)))) }
                    field("Value", (row["value"] as? JsonPrimitive)?.contentOrNull.orEmpty(), 2_048) { update(JsonObject(row + ("value" to JsonPrimitive(it)))) }
                }
                IconButton({ update(null) }) { Icon(Icons.Rounded.Close, "Remove") }
            }
        }
        TextButton({ draft = draft.copy(webhook = hook.copy(filters = JsonArray(hook.filters + buildJsonObject { put("pointer", "/"); put("value", "") }))) }) { Text("Add a match") }
    }
    SectionLabel("Options")
    toggle("Active", draft.active) { draft = draft.copy(active = it) }
    if (draft.webhook == null) {
        toggle("Run once if the server was off at that time", draft.catchUp == true) { draft = draft.copy(catchUp = it) }
        toggle("Wait when the plan limit is reached", draft.wait != false) { draft = draft.copy(wait = it) }
    }
    if (!owner.channel) {
        if (api.has("routine-run-place-v1") && draft.webhook == null) toggle("Run in a thread of its own", draft.inThread == true) { draft = draft.copy(inThread = it) }
        if (api.has("routine-end-times-v1") && kind != "once" && draft.webhook == null) DateRow("Stop after", draft.endsAt?.let { runCatching { Instant.parse(it).atZone(ZoneId.systemDefault()).toLocalDate().toString() }.getOrNull() },
            { draft = draft.copy(endsAt = null) }) { draft = draft.copy(endsAt = localMoment(LocalDate.parse(it), "23:59")) }
        if (api.has("routine-models-v1") && peer != null) {
            var picking by remember { mutableStateOf(false) }
            SettingRow("Model", draft.model?.let { it.model + (it.effort?.let { level -> " · $level" } ?: "") } ?: "Same as the agent", Icons.Rounded.Memory, onClick = { picking = !picking })
            if (picking) ModelChips(peer, draft.model) { draft = draft.copy(model = it) }
        }
        if (api.has("routine-results-v1")) load({ resultPlaces() }) { options ->
            val places = listOf<Pair<ResultPlace?, String>>(null to "Only in the chat") + options.flatMap { option -> option.places.map { it to "${it.name} · ${option.label}" } }
            if (places.size > 1 || draft.result != null) PickRow("Send the result to", if (draft.result == null || places.any { it.first == draft.result }) places else places + (draft.result to checkNotNull(draft.result).name), draft.result) { draft = draft.copy(result = it) }
            options.filter { it.failed }.forEach { Hint("Could not load the places of ${it.label}.") }
        }
    }
    action(if (before == null) "Create routine" else "Save changes", draft.valid) {
        val (_, made) = saveRoutine(owner, original, draft)
        close()
        made?.let(secret)
    }
    TextButton(close, enabled = !busy) { Text("Cancel") }
}

/** The parts of one schedule: its day, its time, or how often. */
@Composable
internal fun ScheduleFields(schedule: JsonObject, zone: String, put: (String, JsonElement) -> Unit) {
    val kind = schedule.text("kind")
    if (kind == "once") DateRow("Day", schedule.text("date")) { put("date", JsonPrimitive(it)) }
    if (kind == "weekly") ChoiceChips((listOf(1, 2, 3, 4, 5, 6, 0)).map { it to java.time.DayOfWeek.of(if (it == 0) 7 else it).getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault()) },
        (schedule["weekday"] as? JsonPrimitive)?.intOrNull) { put("weekday", JsonPrimitive(it)) }
    if (kind == "monthly") number("Day of the month", schedule, "day", 1..31, put)
    if (kind == "hourly") number("Minute of the hour", schedule, "minute", 0..59, put)
    if (kind == "interval") {
        number("Every", schedule, "amount", 1..100_000, put)
        ChoiceChips(listOf("minutes" to "Minutes", "hours" to "Hours", "days" to "Days"), schedule.text("unit")) { put("unit", JsonPrimitive(it)) }
        Hint("The shortest interval is 3 minutes.")
    }
    if (kind == "custom") {
        field("Cron expression", schedule.text("expression").orEmpty(), 255) { put("expression", JsonPrimitive(it)) }
        Hint("Five parts: minute, hour, day of month, month and day of week. For example, 30 8 * * 1-5 is 8:30 on weekdays.")
    }
    if (schedule.text("time") != null) TimeRow("Time", schedule.string("time")) { put("time", JsonPrimitive(it)) }
    if (schedule.validSchedule()) Hint(schedule.scheduleText() + ", in ${zone}")
}

@Composable
private fun number(label: String, schedule: JsonObject, key: String, range: IntRange, put: (String, JsonElement) -> Unit) {
    var text by remember(key) { mutableStateOf((schedule[key] as? JsonPrimitive)?.contentOrNull.orEmpty()) }
    OutlinedTextField(text, { text = it.filter(Char::isDigit).take(6); put(key, text.toIntOrNull()?.let(::JsonPrimitive) ?: JsonNull) }, Modifier.fillMaxWidth(), label = { Text(label) },
        isError = text.toIntOrNull() !in range, singleLine = true, shape = androidx.compose.foundation.shape.RoundedCornerShape(24.dp),
        keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number))
}

internal fun blankSchedule(kind: String, time: String) = buildJsonObject {
    put("kind", kind)
    if (kind in setOf("daily", "weekdays", "weekly", "monthly", "once")) put("time", time)
    when (kind) {
        "weekly" -> put("weekday", LocalDate.now().dayOfWeek.value % 7)
        "monthly" -> put("day", LocalDate.now().dayOfMonth)
        "hourly" -> put("minute", 0)
        "once" -> put("date", LocalDate.now().plusDays(1).toString())
        "custom" -> put("expression", "0 9 * * *")
        "interval" -> { put("amount", 2); put("unit", "hours"); put("anchorAt", Instant.now().truncatedTo(java.time.temporal.ChronoUnit.MINUTES).toString()) }
    }
}

@Composable
private fun Panel.calendarPage() {
    SectionLabel("Calendar")
    if (!api.has("routine-calendar-v1")) SettingRow("Calendar unavailable", "This host does not share scheduled runs.", Icons.Rounded.EventBusy)
    else {
        var week by remember { mutableStateOf(0L) }
        val zone = remember { ZoneId.systemDefault() }
        val start = remember(week) { LocalDate.now().plusWeeks(week) }
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            IconButton({ week-- }) { Icon(Icons.Rounded.ChevronLeft, "Earlier") }
            val format = remember { DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM) }
            TextButton({ week = 0 }) { Text("${start.format(format)} – ${start.plusDays(6).format(format)}") }
            IconButton({ week++ }) { Icon(Icons.Rounded.ChevronRight, "Later") }
        }
        key(week) {
            load({
                val names = agents().associate { it.string("id") to it.string("name") } + if (has("channel-chats-v1")) channels().associate { it.string("id") to it.string("name") } else emptyMap()
                calendar(start.atStartOfDay(zone).toInstant().toString(), start.plusDays(7).atStartOfDay(zone).toInstant().toString()).calendarEntries(names)
            }) { entries ->
                val days = remember(entries) { entries.groupBy { Instant.ofEpochMilli(it.at).atZone(zone).toLocalDate() } }
                if (days.isEmpty()) Hint("Nothing runs this week.")
                days.forEach { (day, rows) ->
                    SectionLabel(day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL)))
                    records(rows) { row ->
                        SettingRow("${Instant.ofEpochMilli(row.at).atZone(zone).toLocalTime().toString().take(5)} · ${row.name}",
                            listOfNotNull(row.owner, row.status?.let { runWords[it] ?: it } ?: "Planned").joinToString(" · "),
                            if (row.status == "failed") Icons.Rounded.ErrorOutline else if (row.status == null) Icons.Rounded.Schedule else Icons.Rounded.EventAvailable)
                    }
                }
            }
        }
    }
    SectionLabel("Routines by bot")
    load({ agents() }) { rows ->
        records(rows) { agent -> SettingRow(agent.string("name"), "Bot routines", Icons.Rounded.Schedule, onClick = { open("agent-routines", agent.string("id")) }) }
    }
    if (api.has("channel-chats-v1")) load({ channels() }) { rows ->
        records(rows) { channel -> SettingRow(channel.string("name"), "Channel routines", Icons.Rounded.Groups, onClick = { open("channel-routines", channel.string("id")) }) }
    }
}
