package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// packages/contracts/src/team-protocol/sidebar-folders-v1.ts
internal class Sidebar(val revision: Long, val sections: Map<String, String>, val assignments: Map<String, String>) {
    fun id(name: String): String? {
        val matches = sections.filterValues { it == name }
        if (matches.size > 1) throw RpcFailure.Http(409)
        return matches.keys.singleOrNull()
    }
}

internal suspend fun IntegrationSession.sidebar(action: JsonObject? = null): Sidebar {
    if ("sidebar-folders-v1" in absent) throw RpcFailure.Unsupported()
    val path = if (action == null) "/v1/sidebar-folders" else "/v1/sidebar-folders/actions"
    val layout = call(Route("POST", path), action ?: emptyBody, write = action != null).obj()
    val sections = layout.rows("sections").associate { it.checked().string("id") to it.string("name") }
    val assignments = layout.record("agentAssignments").mapValues { (key, _) ->
        sections[layout.record("agentAssignments").string(key)] ?: malformed()
    }
    return Sidebar(layout.count("revision"), sections, assignments)
}

internal suspend fun IntegrationSession.moveAgents(ids: List<String>, folder: String?): Sidebar {
    require(folder == null || folder.length in 1..40)
    var layout = sidebar()
    for (agent in ids) {
        if (layout.assignments[agent] == folder) continue
        val id = folder?.let(layout::id)
        layout = sidebar(buildJsonObject {
            put("agentId", segment(agent))
            if (folder != null && id == null) {
                put("type", "create")
                put("name", folder)
            } else {
                put("type", "assign")
                put("sectionId", id)
            }
        })
        if (layout.assignments[agent] != folder) malformed()
    }
    return layout
}

internal suspend fun IntegrationSession.editSidebarFolder(name: String, replacement: String?): Sidebar {
    require(replacement == null || replacement.length in 1..40)
    val id = sidebar().id(name) ?: throw RpcFailure.Http(409)
    return sidebar(buildJsonObject {
        put("type", if (replacement == null) "delete" else "rename")
        put("sectionId", id)
        if (replacement != null) put("name", replacement)
    }).also { if (it.sections[id] != replacement) malformed() }
}
