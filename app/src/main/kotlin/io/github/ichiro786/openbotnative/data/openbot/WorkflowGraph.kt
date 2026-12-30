package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// ipc-workflows.ts: a workflow is a graph. It is edited as the JSON it came in, so what this app doesn't know stays as it was.
internal const val FLOW_FORMAT = 7
private val portsIn = mapOf("llm" to setOf("text", "image", "file"), "agent" to setOf("text", "image", "file"), "image" to setOf("text", "image", "file"), "condition" to setOf("text"), "approval" to setOf("text"), "output" to setOf("text", "image", "file"))
private val portsOut = mapOf("trigger" to listOf("text"), "prompt" to listOf("text"), "asset" to listOf("text", "image", "file"), "llm" to listOf("text"), "agent" to listOf("text"), "image" to listOf("image", "file"), "condition" to listOf("text"), "approval" to listOf("text"))
internal val flowNotes = setOf("text", "note", "shape")
private val flowFeeders = setOf("prompt", "asset")
internal val flowKinds = listOf("agent" to "An agent does a task", "llm" to "A model answers a prompt", "condition" to "A question with a yes and a no path", "approval" to "Wait for your approval", "output" to "Send the result somewhere",
    "image" to "Make a picture", "video" to "Make a video", "prompt" to "Fixed text for a step", "asset" to "A file for a step")

internal val JsonObject.nodeId get() = string("id")
internal val JsonObject.nodeKind get() = string("kind")
internal fun JsonObject.setting(name: String) = ((get("fields") as? JsonObject)?.get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()
internal fun JsonObject.flowSteps() = rows("nodes").filterNot { it.nodeKind in flowNotes }
private fun JsonObject.with(nodes: List<JsonObject> = rows("nodes"), edges: List<JsonObject> = rows("edges")) = JsonObject(this + mapOf("nodes" to JsonArray(nodes), "edges" to JsonArray(edges)))
private fun JsonObject.node(id: String) = rows("nodes").find { it.nodeId == id }
private fun JsonObject.x() = record("at").getValue("x").jsonPrimitive.double
private fun JsonObject.y() = record("at").getValue("y").jsonPrimitive.double

/** What a line between two steps carries, or null when the second can't take what the first gives. */
internal fun flowLink(from: JsonObject, to: JsonObject): String? {
    val gives = when (from.nodeKind) {
        "image" -> listOf(if (from.setting("media") == "video") "file" else "image")
        "asset" -> listOf(if (from.setting("media").let { it == "video" || it == "audio" }) "file" else "image")
        else -> portsOut[from.nodeKind].orEmpty()
    }
    return gives.firstOrNull { it in portsIn[to.nodeKind].orEmpty() }
}

/** The steps in the order they run, each with the lines that lead to it. A step that nothing leads to comes last. */
internal class FlowStep(val node: JsonObject, val from: List<JsonObject>, val depth: Int, val loose: Boolean)
internal fun JsonObject.flowRows(): List<FlowStep> {
    val steps = flowSteps()
    val edges = rows("edges")
    val index = steps.associateBy { it.nodeId }
    val seen = linkedMapOf<String, Int>()
    fun walk(id: String, depth: Int) {
        val node = index[id] ?: return
        if (id in seen) return
        // What feeds a step is shown just before it.
        edges.filter { it.string("to") == id && index[it.string("from")]?.nodeKind in flowFeeders }.forEach { edge -> seen.putIfAbsent(edge.string("from"), depth) }
        seen[id] = depth
        val onward = edges.filter { it.string("from") == id }.sortedBy { if (it.text("branch") == "no") 1 else 0 }
        onward.forEach { edge -> walk(edge.string("to"), if (node.nodeKind == "condition" || onward.size > 1) depth + 1 else depth) }
    }
    steps.filter { it.nodeKind == "trigger" }.forEach { walk(it.nodeId, 0) }
    val reached = seen.keys.toSet()
    steps.forEach { if (it.nodeId !in seen && it.nodeKind !in flowFeeders && edges.none { edge -> edge.string("to") == it.nodeId && index[edge.string("from")]?.nodeKind !in flowFeeders }) walk(it.nodeId, 0) }
    steps.forEach { seen.putIfAbsent(it.nodeId, 0) }
    return seen.map { (id, depth) -> FlowStep(index.getValue(id), edges.filter { it.string("to") == id }, depth, id !in reached) }
}

internal fun JsonObject.setFlowFields(id: String, changes: Map<String, JsonElement?>): JsonObject = with(nodes = rows("nodes").map { node ->
    if (node.nodeId != id) node else {
        val fields = (node.record("fields") + changes.filterValues { it != null }.mapValues { it.value!! }).filterKeys { it !in changes || changes[it] != null }
        JsonObject(node + ("fields" to JsonObject(fields)))
    }
})
internal fun JsonObject.setFlowSchedule(id: String, schedule: JsonObject?): JsonObject =
    with(nodes = rows("nodes").map { node -> if (node.nodeId != id) node else JsonObject(if (schedule == null) node - "schedule" else node + ("schedule" to schedule)) })

private fun flowEdge(from: String, to: String, type: String, branch: String?) = buildJsonObject {
    put("id", "edge-${operationId()}"); put("from", from); put("to", to); put("type", type); branch?.let { put("branch", it) }
}
private fun flowNode(kind: String, x: Double, y: Double) = buildJsonObject {
    val real = if (kind == "video") "image" else kind
    put("id", "$real-${operationId()}"); put("kind", real)
    putJsonObject("at") { put("x", x); put("y", y) }
    putJsonObject("fields") { if (kind == "video") put("media", "video"); if (kind == "output") put("target", "notify") }
}

/**
 * Puts a new step after [id], on [branch] of a condition. When one step already follows there, the new one goes between the two.
 * A text or a file goes before [id], since it only feeds it. Answers the graph and the new step, or null when the two don't fit.
 */
internal fun JsonObject.addFlowStep(id: String, kind: String, branch: String? = null): Pair<JsonObject, String>? {
    val from = node(id) ?: return null
    if (rows("nodes").size >= 200 || rows("edges").size >= 398) return null
    if (kind in flowFeeders) {
        val made = flowNode(kind, from.x() - 180, from.y() - 200)
        val type = flowLink(made, from) ?: return null
        return with(rows("nodes") + made, rows("edges") + flowEdge(made.nodeId, id, type, null)) to made.nodeId
    }
    if (from.nodeKind == "condition" && branch == null || from.nodeKind != "condition" && branch != null) return null
    val made = flowNode(kind, from.x() + 360, from.y() + if (branch == "no") 200 else 0)
    val into = flowLink(from, made) ?: return null
    val onward = rows("edges").filter { it.string("from") == id && it.text("branch") == branch && node(it.string("to"))?.nodeKind != "output" }
    val between = onward.singleOrNull()?.takeIf { made.nodeKind != "output" }
    val next = between?.let { node(it.string("to")) }
    val out = next?.let { flowLink(made, it) }
    if (between == null || next == null || out == null) return with(rows("nodes") + made, rows("edges") + flowEdge(id, made.nodeId, into, branch)) to made.nodeId
    val place = JsonObject(made + ("at" to buildJsonObject { put("x", (from.x() + next.x()) / 2); put("y", (from.y() + next.y()) / 2) }))
    return with(rows("nodes") + place, rows("edges") - between + flowEdge(id, made.nodeId, into, branch) + flowEdge(made.nodeId, next.nodeId, out, if (made.nodeKind == "condition") "yes" else null)) to made.nodeId
}

/** Draws a line from one step to another. Null when it is there already or the two don't fit. */
internal fun JsonObject.linkFlow(from: String, to: String, branch: String?): JsonObject? {
    val first = node(from) ?: return null
    val second = node(to) ?: return null
    val type = flowLink(first, second) ?: return null
    if ((first.nodeKind == "condition") != (branch != null) || rows("edges").size >= 400) return null
    if (rows("edges").any { it.string("from") == from && it.string("to") == to && it.string("type") == type && it.text("branch") == branch }) return null
    return with(edges = rows("edges") + flowEdge(from, to, type, branch))
}
internal fun JsonObject.cutFlow(edge: String) = with(edges = rows("edges").filterNot { it.string("id") == edge })

/** Takes a step out and joins what came before it to what came after, where that is plain. */
internal fun JsonObject.removeFlowStep(id: String): JsonObject {
    val node = node(id)
    if (node == null || node.nodeKind == "trigger" && flowSteps().count { it.nodeKind == "trigger" } == 1) return this
    val before = rows("edges").filter { it.string("to") == id }.filterNot { node(it.string("from"))?.nodeKind in flowFeeders }
    val after = rows("edges").filter { it.string("from") == id && it.text("branch") != "no" }
    // A text or a file that fed only this step goes with it.
    val fed = rows("edges").filter { it.string("to") == id && node(it.string("from"))?.nodeKind in flowFeeders }.map { it.string("from") }
        .filter { feeder -> rows("edges").count { it.string("from") == feeder } == 1 }
    val rest = with(rows("nodes").filterNot { it.nodeId == id || it.nodeId in fed }, rows("edges").filterNot { it.string("to") == id || it.string("from") == id })
    val into = before.singleOrNull() ?: return rest
    return after.fold(rest) { graph, edge -> graph.linkFlow(into.string("from"), edge.string("to"), into.text("branch")) ?: graph }
}

internal fun JsonObject.copyFlowStep(id: String): Pair<JsonObject, String>? {
    val node = node(id) ?: return null
    if (node.nodeKind in setOf("trigger", "condition") || rows("nodes").size >= 200) return null
    val made = JsonObject(node + mapOf("id" to JsonPrimitive("${node.nodeKind}-${operationId()}"), "at" to buildJsonObject { put("x", node.x() + 40); put("y", node.y() + 200) }) - "locked")
    val into = rows("edges").filter { it.string("to") == id }
    return with(rows("nodes") + made, rows("edges") + into.map { flowEdge(it.string("from"), made.nodeId, it.string("type"), it.text("branch")) }) to made.nodeId
}

/** The parts of a graph that this version can't be sure about. Such a workflow is shown and run, but not changed. */
internal fun JsonObject.flowIsNewer(format: Long?) = (format ?: 1) > FLOW_FORMAT || rows("nodes").any { it.nodeKind !in flowNotes && it.nodeKind != "trigger" && it.nodeKind !in portsOut && it.nodeKind != "output" } || rows("edges").any { it.string("type") !in setOf("text", "image", "file") }

/** What must be set before the server takes the workflow, by step. */
internal fun JsonObject.flowProblems(agents: Set<String>?): Map<String, String> = buildMap {
    for (step in flowSteps()) {
        val id = step.nodeId
        val problem = when (step.nodeKind) {
            "agent" -> if (step.setting("agentId").isBlank()) "Choose an agent." else if (agents != null && step.setting("agentId") !in agents) "This agent is gone. Choose another." else null
            "asset" -> if (step.setting("fileId").isBlank()) "Choose a file." else null
            "trigger" -> when (step.setting("trigger")) {
                "schedule" -> if ((step["schedule"] as? JsonObject)?.validSchedule() != true) "The schedule isn’t complete." else null
                "github" -> if (step.setting("repository").isBlank()) "Choose a repository." else null
                "discord", "slack", "telegram" -> if (step.setting("connectionId").isBlank()) "Choose where it listens." else null
                "email" -> if (step.setting("connectionId").isBlank()) "Choose a mailbox." else null
                else -> null
            }
            "output" -> when (step.setting("target")) {
                "chat-channel" -> if (step.setting("channelId").isBlank()) "Choose a channel." else null
                "channel" -> if (step.setting("connectionId").isBlank() || step.setting("placeId").isBlank()) "Choose where it goes." else null
                "github" -> if (step.setting("repository").isBlank()) "Choose a repository." else null
                "email" -> if (step.setting("action") != "reply" && step.setting("to").isBlank()) "Write who gets the mail." else null
                else -> null
            }
            else -> null
        }
        if (problem != null) put(id, problem)
    }
    for (edge in rows("edges")) {
        val from = node(edge.string("from"))
        val to = node(edge.string("to"))
        if (from == null || to == null || edge.string("type") !in portsOut[from.nodeKind].orEmpty() || edge.string("type") !in portsIn[to.nodeKind].orEmpty()) putIfAbsent(edge.string("to"), "It can’t take what the step before it gives.")
        else if ((from.nodeKind == "condition") != (edge.text("branch") != null)) putIfAbsent(edge.string("to"), "A line from a question must be its yes or its no path.")
    }
}

/** Names that a text can use as {{name}}: what a trigger or an earlier step answers with. */
internal val flowTriggerNames = mapOf(
    "schedule" to listOf("run_time", "local_date", "local_time", "weekday"),
    "github" to listOf("repository", "actor", "number", "url", "title", "body", "author", "labels", "comment_body"),
    "discord" to listOf("text", "author", "channel", "server"), "telegram" to listOf("text", "author", "chat"), "slack" to listOf("text", "author", "channel", "workspace"),
    "email" to listOf("from", "from_name", "subject", "text", "files"))
internal fun JsonObject.flowNames(id: String): List<String> {
    val names = linkedSetOf<String>()
    val seen = mutableSetOf(id)
    var layer = listOf(id)
    while (layer.isNotEmpty()) {
        layer = rows("edges").filter { it.string("to") in layer }.map { it.string("from") }.filter(seen::add)
        for (one in layer) node(one)?.let { step ->
            if (step.nodeKind == "trigger") names += flowTriggerNames[step.setting("trigger")].orEmpty()
            names += step.setting("answer").split('\n', ';').map { it.substringBefore(':').trim().removeSuffix("?").trim() }.filter { Regex("[A-Za-z_][A-Za-z0-9_]{0,39}").matches(it) }
        }
    }
    return names.toList()
}
