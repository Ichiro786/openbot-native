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
        put("name",name.trim())
        put("instruction",instruction)
        put("active",active)
        put("schedule",schedule)
    }
    val saved = when {
        once -> post("routines-once-v1","routines-once/$action",body,true).obj().record("routine")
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

// Only edit a single linear trigger → agent chain. Preserve layout, strokes and other fields verbatim.
internal fun chain(graph: JsonObject): List<JsonObject> {
    val nodes = graph.rows("nodes")
    val edges = graph.rows("edges")
    require(nodes.size in 1..200 && edges.size == nodes.size-1 && graph.rows("strokes").size <= 500)
    val index = nodes.associateBy { it.checked().string("id") }
    val next = edges.associate { edge ->
        require(edge.string("type") == "text" && "branch" !in edge)
        edge.string("from") to edge.string("to")
    }
    require(index.size == nodes.size && next.size == edges.size)
    val ordered = mutableListOf(nodes.single { it.string("kind") == "trigger" })
    while (ordered.size < nodes.size) ordered.add(index[next[ordered.last().string("id")]] ?: malformed())
    require(ordered.distinct().size == nodes.size)
    ordered.forEachIndexed { i, node ->
        require(node["locked"] != JsonPrimitive(true))
        val fields = node.record("fields")
        node.record("at").apply { getValue("x").jsonPrimitive.double; getValue("y").jsonPrimitive.double }
        if (i == 0) {
            when (fields.string("trigger")) {
                "manual" -> require("schedule" !in node)
                "schedule" -> require(node.record("schedule") == schedule(node.record("schedule").string("time")))
                else -> throw RpcFailure.Unsupported()
            }
        } else require(node.string("kind") == "agent" && fields.string("agentId").isNotBlank() &&
            fields.string("task").length in 1..20000)
    }
    return ordered
}

internal fun appendAgent(graph: JsonObject, agent: String, task: String): JsonObject {
    val last = chain(graph).last()
    require(task.isNotBlank() && task.length <= 20000 && graph.rows("nodes").size < 200)
    val id = "agent-${operationId()}"
    val node = buildJsonObject {
        put("id",id)
        put("kind","agent")
        putJsonObject("fields") { put("agentId",segment(agent)); put("task",task) }
        putJsonObject("at") {
            put("x",last.record("at").getValue("x"))
            put("y",last.record("at").getValue("y").jsonPrimitive.double + 240)
        }
    }
    val edge = buildJsonObject {
        put("id",operationId())
        put("from",last.string("id"))
        put("to",id)
        put("type","text")
    }
    return JsonObject(graph + mapOf("nodes" to JsonArray(graph.rows("nodes")+node),
        "edges" to JsonArray(graph.rows("edges")+edge)))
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
internal suspend fun Editors.saveGraph(id: String, revision: Long, graph: JsonObject) {
    require(revision >= 0)
    chain(graph)
    val saved = flow("save-graph",buildJsonObject {
        put("workflowId",segment(id))
        put("baseRevision",revision)
        put("graph",graph)
    },true)
    if (!saved.flag("ok")) throw RpcFailure.Http(409)
    saved.count("revision")
}
internal suspend fun Editors.versions(id: String) = flow("versions",workflow(id)).rows("versions")
private fun versionRef(id: String, version: String) = JsonObject(workflow(id) + ref("versionId",version))
internal suspend fun Editors.version(id: String, version: String) = flow("version-graph",versionRef(id,version)).record("graph")
internal suspend fun Editors.restore(id: String, version: String) = flow("restore-version",versionRef(id,version),true).detail(id)
internal suspend fun Editors.runs(id: String) = flow("runs",JsonObject(workflow(id) + ("limit" to JsonPrimitive(50))))
internal suspend fun Editors.runDetail(id: String) = flow("run",ref("runId",id)).apply { record("run").checked(id) }
internal suspend fun Editors.startRun(id: String, request: String) =
    flow("start-run",JsonObject(workflow(id) + ref("requestId",request)),true).record("run").checked(id,"workflowId")
internal suspend fun Editors.stopRun(id: String) = flow("stop-run",ref("runId",id),true)
internal suspend fun Editors.retryStep(id: String, request: String) =
    flow("retry-step",JsonObject(ref("stepId",id)+ref("requestId",request)),true).checked()
internal suspend fun Editors.decide(id: String, approved: Boolean) =
    flow("decide",JsonObject(ref("stepId",id)+("approved" to JsonPrimitive(approved))),true)
internal suspend fun Editors.github(id: String): List<JsonObject> {
    need("workflows-github-v1")
    return flow("github/history",workflow(id)).rows("deliveries")
}
