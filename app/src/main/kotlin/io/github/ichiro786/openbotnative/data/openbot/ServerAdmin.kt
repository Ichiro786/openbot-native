package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*

// agent-access-v1.ts. A role gives its members a level for each agent. The highest level wins.
internal val accessLevels = listOf("none" to "No access", "view" to "Can read", "chat" to "Can chat", "manage" to "Can manage")
internal data class TeamRole(val id: String, val name: String, val agents: Map<String, String>, val members: List<String>)
internal data class TeamAccess(val revision: Long, val everyone: Map<String, String>, val roles: List<TeamRole>) {
    fun withRole(role: TeamRole) = copy(roles = if (roles.any { it.id == role.id }) roles.map { if (it.id == role.id) role else it } else roles + role)
}

private fun JsonObject.levels(key: String) = (get(key) as? JsonObject).orEmpty().mapNotNull { (id, level) -> (level as? JsonPrimitive)?.contentOrNull?.let { id to it } }.toMap()

internal suspend fun Editors.access(): TeamAccess = post("agent-access-v1", "agent-access").teamAccess()
internal fun JsonElement.teamAccess(): TeamAccess = obj().let { row ->
    // The host leaves the roles out for someone who may not change them.
    if (row["roles"] !is JsonArray) throw RpcFailure.Http(403)
    TeamAccess(row.count("revision"), row.levels("everyone"), row.rows("roles").map {
        TeamRole(it.string("id"), it.string("name"), it.levels("agents"), (it["memberIds"] as? JsonArray).orEmpty().map { id -> id.jsonPrimitive.content })
    })
}

internal suspend fun Editors.saveAccess(access: TeamAccess): TeamAccess {
    require(access.roles.all { it.name.trim().length in 1..100 } && access.roles.size <= 100)
    fun JsonObjectBuilder.levels(key: String, map: Map<String, String>) = putJsonObject(key) { map.forEach { (id, level) -> put(id, level) } }
    return post("agent-access-v1", "agent-access/set", buildJsonObject {
        put("revision", access.revision)
        levels("everyone", access.everyone)
        putJsonArray("roles") {
            for (role in access.roles) addJsonObject {
                put("id", role.id); put("name", role.name.trim()); levels("agents", role.agents)
                put("memberIds", JsonArray(role.members.distinct().map(::JsonPrimitive)))
            }
        }
    }, true).teamAccess()
}

internal data class AuditEntry(val id: String, val at: Long, val text: String)

internal suspend fun Editors.audit(): List<AuditEntry> = post("server-audit-v1", "admin/host/audit").obj().rows("entries").map { it.auditEntry() }

internal fun JsonObject.auditEntry(): AuditEntry {
    val change = record("change")
    fun name(key: String) = (change[key] as? JsonObject)?.text("name") ?: change.text(key).orEmpty()
    fun level(key: String) = accessLevels.toMap()[change.text(key)]?.lowercase() ?: change.text(key).orEmpty()
    val actor = (this["actor"] as? JsonObject)?.text("name") ?: "The server"
    return AuditEntry(string("id"), string("at").millis(), when (change.text("kind")) {
        "member-joined" -> "${name("member")} joined as ${change.text("role")}"
        "member-removed" -> "$actor removed ${name("member")}"
        "member-role" -> "$actor changed ${name("member")} from ${change.text("from")} to ${change.text("to")}"
        "role-created" -> "$actor made the role ${name("role")}"
        "role-renamed" -> "$actor renamed the role ${change.text("from")} to ${change.text("to")}"
        "role-deleted" -> "$actor deleted the role ${name("role")}"
        "role-member" -> if (change["added"] == JsonPrimitive(true)) "$actor gave ${name("member")} the role ${name("role")}" else "$actor took the role ${name("role")} from ${name("member")}"
        "agent-level" -> "$actor changed ${name("role").ifEmpty { "everyone" }} from ${level("from")} to ${level("to")} on ${name("agent")}"
        else -> "$actor changed a setting"
    })
}

/** host-update-v1.ts, its v2 status and host-release-v1.ts, in one shape. */
internal data class HostUpdate(val phase: String, val current: String, val available: String?, val progress: Long?, val problem: String?, val remote: String, val download: Boolean, val install: Boolean,
    val restart: String?, val waiting: List<String>) {
    val busy get() = phase in setOf("checking", "downloading", "installing") || restart != null
    val canStart get() = remote == "allowed" && phase in setOf("available", "ready", "error") && restart == null
}

private val waitWords = mapOf("agent-turn" to "an agent at work", "queued-delivery" to "a queued message", "drain-task" to "a running task", "routine-run" to "a running routine", "channel-work" to "work in a channel",
    "provider-process" to "a running program", "remote-desktop" to "a remote desktop session", "browser-view" to "someone watching the browser", "file-transfer" to "a file transfer", "browser-control" to "someone using the browser",
    "update-operation" to "the update", "initialization" to "the server’s start", "temporary-space" to "free space")

internal fun JsonElement.hostUpdate(): HostUpdate = obj().let { row ->
    val restart = row["restart"] as? JsonObject
    HostUpdate(row.string("phase"), row.string("currentVersion"), row.text("availableVersion"), (row["progress"] as? JsonPrimitive)?.longOrNull, when (row.text("errorCode")) {
        "check_failed" -> "The server couldn’t look for an update."
        "download_failed" -> "The download failed."
        "install_failed" -> "The update could not be installed."
        else -> null
    }, row.string("remoteUpdates"), row.flag("autoDownload"), row.flag("autoInstall"), restart?.string("mode"),
        (restart?.get("waitingFor") as? JsonArray).orEmpty().mapNotNull { waitWords[(it as? JsonPrimitive)?.contentOrNull] }.distinct())
}

internal suspend fun Editors.updateStatus(): HostUpdate = if (has("host-update-status-v2")) post("host-update-status-v2", "admin/host/update/status-v2").hostUpdate()
    else post("host-update-v1", "admin/host/update/status").hostUpdate()
internal suspend fun Editors.checkUpdate() = post("host-update-v1", "admin/host/update/check", wait = 90_000).hostUpdate()
internal suspend fun Editors.startUpdate(now: Boolean) = post("host-update-v1", "admin/host/update/start", buildJsonObject { put("restart", if (now) "now" else "when-idle") }, true).hostUpdate()
internal suspend fun Editors.cancelUpdate() = post("host-update-v1", "admin/host/update/cancel", emptyBody, true).hostUpdate()
internal suspend fun Editors.updateSettings(download: Boolean, install: Boolean) =
    post("host-update-v1", "admin/host/update/settings", buildJsonObject { put("autoDownload", download); put("autoInstall", install) }, true).hostUpdate()
internal suspend fun Editors.restartHost() { post("host-restart-v1", "admin/host/restart", emptyBody, true) }

internal suspend fun Editors.earlyAccess(on: Boolean? = null): Boolean = (if (on == null) post("host-update-early-access-v1", "admin/host/update/early-access")
    else post("host-update-early-access-v1", "admin/host/update/early-access/set", buildJsonObject { put("earlyAccess", on) }, true)).obj().flag("earlyAccess")

internal suspend fun Editors.setIdentity(name: String? = null, logo: ByteArray? = null, clearLogo: Boolean = false) {
    require(name == null || name.trim().length in 1..32)
    require(logo == null || logo.size <= 512 * 1024)
    post("host-admin-v1", "admin/host/identity", buildJsonObject {
        name?.let { put("serverName", it.trim()) }
        if (clearLogo) put("logo", JsonNull) else logo?.let { putJsonObject("logo") { put("mimeType", "image/jpeg"); put("data", java.util.Base64.getEncoder().encodeToString(it)) } }
    }, true)
}

internal data class RunningProgram(val id: String, val command: String, val started: Long, val ports: List<Long>, val agent: String?)
/** Null when the server can't tell which programs run on its system. */
internal suspend fun Editors.programs(): List<RunningProgram>? = (post("background-processes-v1", "admin/background-processes/list").obj()["processes"] as? JsonArray)?.map { it.obj() }?.map { row ->
    RunningProgram(row.string("id"), row.string("command"), row.count("startedAt"), (row["ports"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.longOrNull }, row.text("agentId"))
}
internal suspend fun Editors.stopProgram(id: String) { post("background-processes-v1", "admin/background-processes/stop", buildJsonObject { put("id", id) }, true) }

internal data class Site(val id: String, val title: String, val url: String, val status: String, val size: Long, val expires: Long?)
internal suspend fun Editors.sites(): Pair<List<Site>, Pair<Long, Long>> = post("hosted-sites-v1", "hosted-sites/list").obj().let { body ->
    body.rows("sites").filter { it.text("status") != "deleted" }.map { Site(it.string("id"), it.string("title").ifBlank { it.string("hostname") }, it.string("url"), it.string("status"), it.count("size"), it.text("expiresAt")?.millis()) } to
        (body.count("used") to body.count("limit"))
}
internal suspend fun Editors.deleteSite(id: String) { post("hosted-sites-v1", "hosted-sites/delete", buildJsonObject { put("siteId", id) }, true) }

internal data class Machine(val diskUsed: Long?, val diskTotal: Long?, val memoryFree: Long?, val memoryTotal: Long?, val cpu: Long?)
internal suspend fun Editors.machine(): Machine = post("machine-resources-v1", "admin/host/machine/metrics").obj().let { row ->
    fun number(key: String) = (row[key] as? JsonPrimitive)?.longOrNull
    Machine(number("diskUsedBytes"), number("diskTotalBytes"), number("memoryAvailableBytes"), number("memoryTotalBytes"), number("cpuPercent"))
}
internal data class MachineAlerts(val disk: Long, val memory: Long, val cpu: Long, val member: String?)
internal suspend fun Editors.machineAlerts(next: MachineAlerts? = null): MachineAlerts = (if (next == null) post("machine-resources-v1", "admin/host/machine/alerts")
    else post("machine-resources-v1", "admin/host/machine/alerts/update", buildJsonObject {
        require(listOf(next.disk, next.memory, next.cpu).all { it in 50..99 })
        put("diskPercent", next.disk); put("memoryPercent", next.memory); put("cpuPercent", next.cpu); put("responsibleMemberId", next.member)
    }, true)).obj().let { MachineAlerts(it.count("diskPercent"), it.count("memoryPercent"), it.count("cpuPercent"), it.text("responsibleMemberId")) }

/** A setting page with one read and one write that both answer the same record. */
internal suspend fun Editors.settingOf(feature: String, read: String, agent: String): JsonObject = post(feature, read, ref("agentId", agent)).obj()
internal suspend fun Editors.setting(feature: String, read: String, write: String? = null, body: JsonObject? = null): JsonObject =
    if (body == null) post(feature, read).obj() else post(feature, checkNotNull(write), body, true).obj()

internal data class StoredFile(val id: String, val name: String, val size: Long, val mime: String, val at: Long, val deletable: Boolean, val chat: String?)
internal data class StorageUse(val free: Long?, val parts: List<Triple<String, Long, Boolean>>, val agents: List<Pair<String, Long>>, val files: List<StoredFile>, val more: Boolean)
internal suspend fun Editors.storageUse(refresh: Boolean, agent: String? = null): StorageUse = post("storage-v1", "storage/usage", buildJsonObject { if (agent == null) put("scope", "host") else { put("scope", "agent"); put("agentId", segment(agent)) }; if (refresh) put("force", true) }, wait = 120_000).obj().let { row ->
    StorageUse((row["freeBytes"] as? JsonPrimitive)?.longOrNull, row.rows("breakdown").map { Triple(it.string("category"), it.count("bytes"), it.flag("removable")) }.sortedByDescending { it.second },
        row.rows("agents").map { it.string("agentId") to it.count("bytes") }.sortedByDescending { it.second },
        row.rows("files").filter { it.text("status") == "available" }.map { StoredFile(it.string("id"), it.string("name"), it.count("size"), it.text("mimeType").orEmpty(), it.text("createdAt").millis(), it.flag("deletable"), (it["conversation"] as? JsonObject)?.text("title")) }
            .sortedByDescending { it.size }, row["truncated"] == JsonPrimitive(true))
}
internal suspend fun Editors.clearStorage(category: String) { require(category == "caches" || category == "logs"); post("storage-v1", "storage/clear", buildJsonObject { put("category", category) }, true) }
internal suspend fun Editors.deleteStored(file: String) { post("storage-v1", "storage/delete-file", buildJsonObject { put("fileId", file) }, true) }

internal fun bytes(value: Long): String = when {
    value >= 1L shl 30 -> "%.1f GB".format(value / (1L shl 30).toDouble())
    value >= 1L shl 20 -> "%.1f MB".format(value / (1L shl 20).toDouble())
    value >= 1L shl 10 -> "${value shr 10} KB"
    else -> "$value B"
}
