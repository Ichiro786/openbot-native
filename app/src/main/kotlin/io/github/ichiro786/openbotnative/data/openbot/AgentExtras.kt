package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

/** A switch of one agent that has its own small contract. */
internal class AgentSwitch(val feature: String, val path: String, val key: String, val title: String, val note: String, val warning: String? = null)
internal val agentSwitches = listOf(
    AgentSwitch("agent-auto-continue-v1", "auto-continue", "autoContinue", "Continue unfinished work", "Goes on by itself after a limit or a restart"),
    AgentSwitch("agent-plan-card-v1", "plan-card", "quickAcknowledgement", "Show the plan before long work", "Answers with a short line and its plan first"),
    AgentSwitch("agent-new-chat-v1", "new-chat", "allowNewChat", "Start a fresh chat by itself", "When a new subject needs a clean start"),
    AgentSwitch("agent-builtin-memory-v1", "builtin-memory", "memory", "Remember between chats", "Keeps short memories of what you tell it"),
)
internal suspend fun Editors.switches(agent: String): Map<AgentSwitch, Boolean> =
    agentSwitches.filter { has(it.feature) }.associateWith { post(it.feature, "admin/agents/${it.path}", ref("agentId", agent)).obj().flag(it.key) }
internal suspend fun Editors.setSwitch(agent: String, switch: AgentSwitch, on: Boolean) {
    post(switch.feature, "admin/agents/${switch.path}/update", buildJsonObject { put("agentId", segment(agent)); put(switch.key, on) }, true)
}

private fun JsonElement?.number() = (this as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
internal suspend fun Editors.taskLimit(agent: String): Long? = post("agent-task-limit-v1", "admin/agents/task-limit", ref("agentId", agent)).obj()["taskLimit"].number()
internal suspend fun Editors.setTaskLimit(agent: String, limit: Long?) {
    require(limit == null || limit in 1..4)
    post("agent-task-limit-v1", "admin/agents/task-limit/update", buildJsonObject { put("agentId", segment(agent)); put("taskLimit", limit) }, true)
}
internal suspend fun Editors.compactAt(agent: String): Long? = post("agent-compaction-size-v1", "admin/agents/compaction-size", ref("agentId", agent)).obj()["compactChatsAt"].number()
internal suspend fun Editors.setCompactAt(agent: String, tokens: Long?) {
    require(tokens == null || tokens in 100_000..1_000_000)
    post("agent-compaction-size-v1", "admin/agents/compaction-size/update", buildJsonObject { put("agentId", segment(agent)); put("compactChatsAt", tokens) }, true)
}
internal suspend fun Editors.setBusyMode(agent: String, mode: String?) {
    require(mode in setOf(null, "queue", "steer"))
    post("agent-host-settings-v1", "admin/agents/host-settings/update", buildJsonObject { put("agentId", segment(agent)); put("busyMessageMode", mode) }, true)
}
internal suspend fun Editors.mailWithoutAsking(agent: String): Pair<Boolean, Boolean> = post("agent-email-send-v1", "admin/agents/email-send", ref("agentId", agent)).obj().let { it.flag("emailEnabled") to it.flag("sendWithoutAsking") }
internal suspend fun Editors.setMailWithoutAsking(agent: String, on: Boolean) {
    post("agent-email-send-v1", "admin/agents/email-send/update", buildJsonObject { put("agentId", segment(agent)); put("sendWithoutAsking", on) }, true)
}

// agent-session-settings-v1.ts: what the agent's own program offers for its session.
internal class SessionChoice(val value: String, val name: String)
internal class SessionSetting(val id: String, val name: String, val note: String?, val group: String?, val on: Boolean?, val value: String?, val choices: List<SessionChoice>, val own: Boolean)
internal class SessionSettings(val pending: Boolean, val rows: List<SessionSetting>)
private fun JsonElement.sessionSettings(): SessionSettings = obj().let { row ->
    val own = row.record("overrides").keys
    SessionSettings(row.flag("pending"), row.rows("options").map { option ->
        val switch = option.string("type") == "boolean"
        SessionSetting(option.string("id"), option.string("name"), option.text("description"), option.text("category"), if (switch) option.flag("currentValue") else null, if (switch) null else option.string("currentValue"),
            if (switch) emptyList() else option.rows("options").map { SessionChoice(it.string("value"), it.string("name")) }, option.string("id") in own)
    })
}
internal suspend fun Editors.sessionSettings(agent: String) = post("agent-session-settings-v1", "admin/agents/session-settings", ref("agentId", agent), wait = 60_000).sessionSettings()
internal suspend fun Editors.setSession(agent: String, setting: String, value: JsonPrimitive?): SessionSettings =
    if (value == null) post("agent-session-settings-v1", "admin/agents/session-settings/reset", buildJsonObject { put("agentId", segment(agent)); put("settingId", setting) }, true, 60_000).sessionSettings()
    else post("agent-session-settings-v1", "admin/agents/session-settings/set", buildJsonObject { put("agentId", segment(agent)); put("settingId", setting); put("value", value) }, true, 60_000).sessionSettings()

// agent-folders-v1.ts
internal class AgentFolders(val workspace: String, val shared: String, val folders: List<Pair<String, Boolean>>, val excluded: List<String>)
internal class FolderPage(val path: String, val parent: String?, val entries: List<Pair<String, String>>, val more: Boolean, val home: String, val volumes: List<Pair<String, String>>)
private const val FOLDERS = "agent-folders-v1"
private fun JsonObject.agentFolders() = AgentFolders(string("workspace"), string("shared"), rows("folders").map { it.string("path") to it.flag("found") }, (get("excluded") as? JsonArray).orEmpty().map { it.jsonPrimitive.content })
internal suspend fun Editors.folders(agent: String) = post(FOLDERS, "admin/agents/folders", ref("agentId", agent)).obj().agentFolders()
internal suspend fun Editors.browseFolders(agent: String, path: String?): FolderPage =
    post(FOLDERS, "admin/agents/folders/browse", buildJsonObject { put("agentId", segment(agent)); put("path", path) }).obj().let { row ->
        fun list(key: String) = row.rows(key).map { it.string("name") to it.string("path") }
        FolderPage(row.string("path"), row.text("parentPath"), list("entries"), row.flag("truncated"), row.string("home"), list("volumes"))
    }

/** Null when it worked, and otherwise what stood in the way. */
internal suspend fun Editors.changeAgentFolder(agent: String, action: String, path: String): String? {
    require(action in setOf("add", "remove", "exclude", "include") && path.length in 1..4096)
    return post(FOLDERS, "admin/agents/folders/$action", buildJsonObject { put("agentId", segment(agent)); put("path", path) }, true).obj().folderOutcome()
}
internal fun JsonObject.folderOutcome(): String? = when (string("outcome")) {
    "covered" -> when ((get("coverage") as? JsonObject)?.text("reason")) {
        "in-workspace" -> "This folder is inside the agent’s workspace, so it can use it already."
        "in-shared" -> "This folder is inside the shared folder, so it can use it already."
        "in-folder" -> "The agent can use this already, through a folder above it."
        "already-added" -> "This folder is in the list already."
        else -> "A folder above this one is left out already."
    }
    "refused" -> when (text("refusal")) {
        "protected" -> "The server protects this folder."
        "missing" -> "This folder is no longer there."
        "limit" -> "An agent can have 32 folders. Remove one first."
        "outside" -> "Only a folder that the agent can use can be left out."
        "root" -> "Remove the folder itself in place of leaving all of it out."
        else -> "The server refused this folder."
    }
    else -> null
}

// workspace-directory-v1.ts
internal class WorkspaceEntry(val name: String, val path: String, val folder: Boolean, val size: Long, val changed: Long)
internal class WorkspacePage(val name: String, val path: String, val parent: String?, val entries: List<WorkspaceEntry>, val more: Boolean)
internal suspend fun Editors.workspace(agent: String, path: String): WorkspacePage =
    post("workspace-directory-v1", "workspace-directory", buildJsonObject { put("agentId", segment(agent)); put("path", path) }).obj().let { row ->
        WorkspacePage(row.string("name"), row.string("path"), row.text("parentPath"), row.rows("entries").map { WorkspaceEntry(it.string("name"), it.string("path"), it.string("kind") == "directory", it.count("size"), it.count("modifiedAt")) }, row.flag("truncated"))
    }

internal class ArchivedMemory(val id: String, val text: String, val at: Long)
internal suspend fun Editors.archivedMemories(agent: String): List<ArchivedMemory> {
    val found = mutableListOf<ArchivedMemory>()
    var after: String? = null
    // A page has 256 rows. The bound only guards against a host that never ends.
    repeat(40) {
        val page = post("agent-memory-archive-v1", "agent-memories/archived", buildJsonObject { put("agentId", segment(agent)); put("after", after) }).obj()
        found += page.rows("memories").map { ArchivedMemory(it.string("id"), it.string("text"), it.text("archivedAt").millis()) }
        after = page.text("nextCursor") ?: return found
    }
    return found
}
internal suspend fun Editors.archiveMemory(agent: String, memory: String, archive: Boolean) {
    post("agent-memory-archive-v1", "agent-memories/${if (archive) "archive" else "restore"}", buildJsonObject { put("agentId", segment(agent)); put("memoryId", segment(memory)) }, true)
}

// shared-table-rows-v1.ts
internal class TablePage(val columns: List<String>, val rows: List<List<String>>, val total: Long, val next: Long?)
internal suspend fun Editors.tableRows(name: String, offset: Long, search: String, sort: Pair<String, Boolean>?): TablePage =
    post("shared-table-rows-v1", "admin/shared-tables/rows", buildJsonObject {
        put("name", name); put("offset", offset); put("search", search.trim().take(200))
        if (sort == null) put("sort", JsonNull) else putJsonObject("sort") { put("column", sort.first); put("descending", sort.second) }
        put("filters", JsonArray(emptyList()))
    }).obj().tablePage()
internal fun JsonObject.tablePage() = TablePage((get("columns") as? JsonArray ?: malformed()).map { it.jsonPrimitive.content }, (get("rows") as? JsonArray ?: malformed()).map { row ->
    row.jsonArray.map { cell -> when (cell) { is JsonNull -> ""; is JsonPrimitive -> cell.content; is JsonObject -> "${cell.count("bytes")} bytes"; else -> malformed() } }
}, count("total"), (get("next") as? JsonPrimitive)?.longOrNull)

internal fun csv(rows: List<List<String>>) = rows.joinToString("\r\n") { row ->
    row.joinToString(",") { cell ->
        // A spreadsheet runs a cell that starts like a formula, so such text gets a quote mark in front. A number stays a number.
        val safe = if (cell.firstOrNull() in setOf('=', '+', '-', '@', '\t', '\r') && cell.toDoubleOrNull() == null) "'$cell" else cell
        if (safe.any { it in ",\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }
}

internal suspend fun Editors.channelLimit(channel: String, tasks: Boolean, limit: Int) {
    require(limit in 1..if (tasks) 64 else 8)
    post(if (tasks) "channel-assignment-limit-v1" else "channel-parallel-limit-v1", "channels/commands", buildJsonObject {
        put("type", if (tasks) "set-assignment-limit" else "set-parallel-limit"); put("operationId", operationId()); put("channelId", segment(channel)); put("limit", limit)
    }, true)
}
