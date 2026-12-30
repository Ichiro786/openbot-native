package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import java.time.LocalDate

// team-client/src/team-api-requests.ts, channels-v1.ts and routines-once-v1.ts.
internal data class RoutineOwner(val kind: String, val id: String) {
    init {
        require(kind == "agent" || kind == "channel")
        segment(id)
    }
    val channel get() = kind == "channel"
    val key get() = "${kind}Id"
    val owner get() = buildJsonObject { put("kind",kind); put("id",id) }
    val path get() = "/v1/agents/$id/routines"
}

internal fun schedule(time: String, date: String = "") = buildJsonObject {
    require(time.matches(Regex("([01][0-9]|2[0-3]):[0-5][0-9]")))
    put("time",time)
    put("kind",if (date.isEmpty()) "daily" else "once")
    if (date.isNotEmpty()) {
        require(date.length == 10 && LocalDate.parse(date).year >= 100)
        put("date",date)
    }
}

internal suspend fun Editors.routines(owner: RoutineOwner): List<JsonObject> {
    val regular = if (owner.channel) post("channel-chats-v1","channels/routines",ref(owner.key,owner.id))
        else call(Route("GET",owner.path))
    val rows = regular.rows().onEach { it.checked(owner.id,owner.key) }
    val once = if (has("routines-once-v1")) post("routines-once-v1","routines-once/list",
        buildJsonObject { put("owner",owner.owner) }).obj().rows("routines") else emptyList()
    return (rows + once).onEach { it.checked().string("name"); it.record("trigger").record("schedule").string("kind") }
}

private const val ONCE_ZONE = "routines-once-timezone-v1"

internal suspend fun Editors.saveRoutine(owner: RoutineOwner, id: String?, name: String, instruction: String,
    active: Boolean, zone: String, schedule: JsonObject) {
    require(name.trim().length in 1..80 && instruction.isNotBlank() && instruction.length <= 100000 && zone.length in 1..128)
    require(schedule == schedule(schedule.string("time"),schedule.text("date").orEmpty()))
    if (owner.channel) need("channel-chats-v1")
    val once = schedule.text("kind") == "once" || id != null && has("routines-once-v1")
    val action = if (id == null) "create" else "update"
    val body = buildJsonObject {
        if (once) put("owner",owner.owner) else put(owner.key,owner.id)
        if (id == null) put("timezone",zone) else put(if (once) "id" else "routineId",segment(id))
        // routines-once-timezone-v1: a host that has it also moves a one-time routine to another time zone.
        if (id != null && once && has(ONCE_ZONE)) put("timezone",zone)
        put("name",name.trim())
        put("instruction",instruction)
        put("active",active)
        put("schedule",schedule)
    }
    val saved = when {
        once -> post(if (id != null && has(ONCE_ZONE)) ONCE_ZONE else "routines-once-v1","routines-once/$action",body,true).obj().record("routine")
        owner.channel -> post("channel-chats-v1","channels/routines/$action",body,true).obj()
        id == null -> call(Route("POST",owner.path),body,true).obj()
        else -> call(Route("PATCH","${owner.path}/$id"),body,true).obj()
    }
    if (!once) saved.checked(owner.id,owner.key)
    saved.checked(id).string("name")
}

internal enum class RoutineAction { DELETE, TEST, RUNS }
internal suspend fun Editors.routineAction(owner: RoutineOwner, id: String, action: RoutineAction): List<JsonObject> {
    val path = "${owner.path}/${segment(id)}"
    val result = if (owner.channel) {
        post("channel-chats-v1","channels/routines/${action.name.lowercase()}",buildJsonObject {
            put("channelId",owner.id)
            put("routineId",id)
            if (action == RoutineAction.RUNS) put("limit",50)
        },action != RoutineAction.RUNS)
    } else when (action) {
        RoutineAction.DELETE -> call(Route("DELETE",path),write=true)
        RoutineAction.TEST -> call(Route("POST","$path/test"),write=true)
        RoutineAction.RUNS -> call(Route("GET","$path/runs?limit=50"))
    }
    return when (action) {
        RoutineAction.DELETE -> emptyList()
        RoutineAction.TEST -> listOf(result.obj())
        RoutineAction.RUNS -> result.rows()
    }.onEach { it.checked(id,"routineId").string("status") }
}

internal suspend fun Editors.calendar(from: String, to: String) =
    post("routine-calendar-v1","routine-calendar",buildJsonObject {
        put("from",from)
        put("to",to)
    }).obj().apply {
        if (get("tooLarge") == JsonPrimitive(true)) throw RpcFailure.Unsupported()
        rows("routines")
        rows("scheduled")
        rows("history")
    }

// apps/mobile/src/features/workflows/model/workflow-draft.ts and contracts/src/ipc-workflow-nodes.ts.
internal fun newGraph() = buildJsonObject {
    putJsonArray("nodes") {
        addJsonObject {
            put("id","trigger-start")
            put("kind","trigger")
            putJsonObject("at") { put("x",0); put("y",0) }
            putJsonObject("fields") { put("trigger","manual") }
        }
    }
    putJsonArray("edges") {}
    putJsonArray("strokes") {}
}

// team-protocol/workflows-v1.ts and features/workspace/context/workflow-actions.ts.
private suspend fun Editors.flow(action: String, body: JsonObject = emptyBody, write: Boolean = false) =
    post("workflows-v1","workflows/$action",body,write).obj()
private fun workflow(id: String) = ref("workflowId",id)
private fun JsonObject.detail(id: String? = null) = apply {
    record("summary").checked(id).string("title")
    record("graph").rows("nodes")
    count("revision")
}
internal suspend fun Editors.workflows() = flow("list").rows("workflows")
internal suspend fun Editors.detail(id: String) = flow("get",workflow(id)).detail(id)
internal suspend fun Editors.title(id: String?, title: String): JsonObject {
    require(title.trim().length in 1..160)
    val body = buildJsonObject {
        put("title",title.trim())
        if (id != null) put("workflowId",segment(id)) else put("graph",newGraph())
    }
    return if (id == null) flow("create",body,true).detail() else flow("rename",body,true).checked(id)
}
internal suspend fun Editors.pause(id: String, paused: Boolean) {
    need("workflows-pause-v1")
    flow("pause",JsonObject(workflow(id) + ("paused" to JsonPrimitive(paused))),true).checked(id)
}
internal suspend fun Editors.deleteFlow(id: String) = flow("delete",workflow(id),true)
internal suspend fun Editors.saveGraph(id: String, revision: Long, graph: JsonObject): Long {
    require(revision >= 0 && graph.rows("nodes").size in 1..200 && graph.rows("edges").size <= 400)
    val saved = flow("save-graph",buildJsonObject {
        put("workflowId",segment(id))
        put("baseRevision",revision)
        put("graph",graph)
    },true)
    if (!saved.flag("ok")) throw FlowConflict(saved.record("conflict").detail(id))
    return saved.count("revision")
}
/** Someone else saved this workflow in the meantime. [detail] is what the server has now. */
internal class FlowConflict(val detail: JsonObject) : Exception("Someone saved this workflow while you were changing it.")
internal suspend fun Editors.versions(id: String) = flow("versions",workflow(id)).rows("versions")
private fun versionRef(id: String, version: String) = JsonObject(workflow(id) + ref("versionId",version))
internal suspend fun Editors.version(id: String, version: String) = flow("version-graph",versionRef(id,version)).record("graph")
internal suspend fun Editors.restore(id: String, version: String) = flow("restore-version",versionRef(id,version),true).detail(id)
internal suspend fun Editors.runs(id: String, before: String? = null) = flow("runs", buildJsonObject { put("workflowId", segment(id)); put("limit", 50); before?.let { put("before", it) } })
internal suspend fun Editors.runDetail(id: String) = flow("run",ref("runId",id)).apply { record("run").checked(id) }
internal suspend fun Editors.startRun(id: String, request: String, from: String? = null) =
    flow("start-run", buildJsonObject { put("workflowId", segment(id)); put("requestId", request); from?.let { put("fromNodeId", it) } }, true).record("run").checked(id,"workflowId")
internal suspend fun Editors.runOneStep(id: String, node: String, request: String) = flow("run-step", buildJsonObject { put("workflowId", segment(id)); put("nodeId", node); put("requestId", request) }, true).checked()
internal suspend fun Editors.stopStep(id: String) = flow("stop-step", ref("stepId", id), true)
internal suspend fun Editors.renewFlowSecret(id: String, node: String) = flow("rotate-webhook-secret", buildJsonObject { put("workflowId", segment(id)); put("nodeId", node) }, true).let { WebhookSecret(it.string("secret"), it.text("urlToken")) }
internal suspend fun Editors.createFlow(title: String, graph: JsonObject) = flow("create", buildJsonObject { put("title", title.trim().take(160)); put("graph", graph) }, true).detail().record("summary").string("id")

// workflows-concurrency-v1.ts: what happens when it starts again while it runs.
internal const val FLOW_QUEUE = "workflows-concurrency-v1"
internal suspend fun Editors.setFlowOverlap(id: String, mode: String, limit: Int?) = post(FLOW_QUEUE, "workflows/concurrency", buildJsonObject { put("workflowId", segment(id)); put("mode", mode); if (mode == "parallel") put("limit", limit ?: 3) }, true).obj()
internal suspend fun Editors.flowQueue(id: String) = post(FLOW_QUEUE, "workflows/queue", buildJsonObject { put("workflowId", segment(id)); put("limit", 100) }).obj()
internal suspend fun Editors.queuedFlow(id: String, item: String, run: Boolean) { post(FLOW_QUEUE, if (run) "workflows/queue/run-now" else "workflows/queue/remove", buildJsonObject { put("workflowId", segment(id)); put("queueId", item) }, true) }
internal suspend fun Editors.clearFlowQueue(id: String) { post(FLOW_QUEUE, "workflows/queue/clear", ref("workflowId", id), true) }
internal suspend fun Editors.stopAllFlowRuns(id: String) { post(FLOW_QUEUE, "workflows/stop-all-runs", ref("workflowId", id), true) }

// workflow-folders-v1.ts
internal const val FLOW_FOLDERS = "workflow-folders-v1"
internal class FlowFolders(val folders: List<Pair<String, String>>, val placed: Map<String, String>)
private fun JsonObject.flowFolders() = FlowFolders(rows("folders").map { it.string("id") to it.string("name") }, record("placement").mapValues { it.value.jsonPrimitive.content })
internal suspend fun Editors.flowFolders() = post(FLOW_FOLDERS, "workflow-folders").obj().flowFolders()
internal suspend fun Editors.changeFlowFolder(type: String, body: JsonObjectBuilder.() -> Unit) = post(FLOW_FOLDERS, "workflow-folders/actions", buildJsonObject { put("type", type); body() }, true).obj().flowFolders()

/** The workflow as a file that another server can import. */
internal suspend fun Editors.exportFlow(id: String): JsonObject = post("workflows-portable-v1", "workflows/export", ref("workflowId", id)).obj()

// GitHub, media and chat choices for the steps.
internal suspend fun Editors.flowRepositories() = post("workflows-github-v1", "workflows/github/catalog").obj()
internal suspend fun Editors.flowRepository(name: String) = post("workflows-github-v1", "workflows/github/options", buildJsonObject { put("repository", name) }).obj()
internal suspend fun Editors.runLastEvent(id: String, node: String, request: String) { post("workflows-github-v1", "workflows/github/run-last-event", buildJsonObject { put("workflowId", segment(id)); put("nodeId", node); put("requestId", request) }, true) }
internal class FlowMedia(val id: String, val name: String, val kinds: List<String>, val aspects: List<String>, val durations: List<Int>, val resolutions: List<String>, val transparent: Boolean)
internal suspend fun Editors.flowMedia(): List<FlowMedia> {
    val (feature, path) = when { has("workflows-media-catalog-v2") -> "workflows-media-catalog-v2" to "workflows/media/v2/catalog"; has("workflows-media-catalog-v1") -> "workflows-media-catalog-v1" to "workflows/media/catalog"; else -> return emptyList() }
    fun JsonObject.words(key: String) = (get(key) as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
    return post(feature, path, wait = 60_000).obj().rows("models").map { FlowMedia(it.string("id"), "${it.string("name")} · ${it.string("maker")}", it.words("kinds"), it.words("aspects"), it.words("durations").mapNotNull(String::toIntOrNull), it.words("resolutions"), it.flag("transparent")) }
}
internal class FlowChat(val id: String, val app: String, val name: String, val places: List<Pair<String, String>>)
internal suspend fun Editors.flowChats(): List<FlowChat> = if (!has("routine-results-v1")) emptyList() else post("routine-results-v1", "admin/routine-results/options").obj().rows("connections").map { row ->
    FlowChat(row.string("connectionId"), row.string("platform"), row.string("connectionName"), row.rows("places").map { it.string("id") to it.string("name") })
}
internal suspend fun Editors.keepFlowPicture(draft: String) = post("workflows-media-v1", "workflows/media/keep-picture", buildJsonObject { put("draftId", draft) }, true).obj().string("fileId")

// workflow-builder-v1.ts: an agent of the server that changes the workflow when asked.
internal const val FLOW_BUILDER = "workflow-builder-v1"
internal suspend fun IntegrationSession.openFlowBuilder(id: String): Pair<String, String?> = ask(FLOW_BUILDER, "workflow-builder/open", ref("workflowId", id)).obj().let { it.string("agentId") to (it["task"] as? JsonObject)?.string("id") }
internal suspend fun IntegrationSession.askFlowBuilder(id: String, text: String, client: String, steps: List<String>): String = ask(FLOW_BUILDER, "workflow-builder/send", buildJsonObject {
    put("workflowId", segment(id)); put("text", text); if (steps.isNotEmpty()) put("stepIds", JsonArray(steps.take(24).map(::JsonPrimitive))); put("clientMessageId", client)
}, true, 60_000).obj().string("id")
/** The agent's own copy of a request starts with a line that names the workflow. */
internal fun flowBuilderText(text: String) = text.replace(Regex("""^<workflow id="[A-Za-z0-9_-]{1,128}"(?: steps="[A-Za-z0-9_,-]*")? />
"""), "")
internal suspend fun Editors.stopRun(id: String) = flow("stop-run",ref("runId",id),true)
internal suspend fun Editors.retryStep(id: String, request: String) =
    flow("retry-step",JsonObject(ref("stepId",id)+ref("requestId",request)),true).checked()
internal suspend fun Editors.decide(id: String, approved: Boolean) =
    flow("decide",JsonObject(ref("stepId",id)+("approved" to JsonPrimitive(approved))),true)
internal suspend fun Editors.github(id: String): List<JsonObject> {
    need("workflows-github-v1")
    return flow("github/history",workflow(id)).rows("deliveries")
}
