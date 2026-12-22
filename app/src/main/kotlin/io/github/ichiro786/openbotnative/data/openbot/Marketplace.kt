package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.time.ZoneId
import java.util.concurrent.TimeUnit

// The public catalog is served by the selected account API. Never send session credentials.
private val catalogClient = OkHttpClient.Builder().followRedirects(false).callTimeout(10, TimeUnit.SECONDS).build()

internal suspend fun IntegrationSession.catalog(path: String): JsonObject = withContext(Dispatchers.IO) {
    require(path.startsWith("/v1/"))
    if (offline) return@withContext catalogRead(path) ?: throw RpcFailure.Unsupported()
    val request = Request.Builder().url(apiUrl.trimEnd('/') + path).header("Accept", "application/json").build()
    catalogClient.newCall(request).execute().use { response ->
        if (!response.isSuccessful) throw RpcFailure.Http(response.code)
        if (response.body.source().request(4 * 1024 * 1024L + 1)) malformed()
        try {
            Json.parseToJsonElement(response.body.string()).obj().also {
                if (path.startsWith("/v1/plugins/catalog") || path.startsWith("/v1/marketplace/") || path.startsWith("/v1/skills/") ||
                    path.startsWith("/v1/agent-templates/")) saveCatalog(path, it)
            }
        } catch (_: IllegalArgumentException) {
            malformed()
        }
    }
}

internal enum class ListingKind(val base: String) {
    Agent("/v1/marketplace/agents/"), Skill("/v1/skills/"), Template("/v1/agent-templates/")
}

internal data class ListingRef(val kind: ListingKind, val id: String, val slug: Boolean = false) {
    val path get() = kind.base + (if (slug) "slug/" else "") + segment(id)
}

// agent-template-links.ts and marketplace-links.ts. Never fetch a caller-supplied URL.
private val sharedTemplate = Regex("""(?:https://openbot\.run/agents|openbot://agents)/([A-Za-z0-9_-]{22})""")
private val sharedListing = Regex("""(?:https://openbot\.run/marketplace|openbot://marketplace)/(agents|skills)/([a-z0-9][a-z0-9-]{0,127})""")

internal fun templateLink(raw: String): ListingRef? {
    sharedTemplate.matchEntire(raw)?.let { return ListingRef(ListingKind.Template, it.groupValues[1]) }
    val (kind, id) = sharedListing.matchEntire(raw)?.destructured ?: return null
    return if (kind == "agents") ListingRef(ListingKind.Agent, id)
        else if (id.length <= 64) ListingRef(ListingKind.Skill, id, slug = true) else null
}

internal data class MarketPage(val rows: List<JsonObject>, val next: String?, val incomplete: Boolean = false)

internal class Marketplace(private val read: suspend (String) -> JsonObject) {
    private fun JsonObject.summary(kind: ListingKind) = apply {
        segment(string("id"))
        if (string("name").isBlank() || string("updatedAt").isBlank()) malformed()
        string("description")
        string("creatorName")
        if (kind != ListingKind.Template) count("version")
    }

    suspend fun page(kind: ListingKind, search: String = "", category: String? = null, cursor: String? = null,
        skipMalformed: Boolean = false): MarketPage {
        require(kind != ListingKind.Template)
        val params = buildList {
            if (search.isNotBlank()) add("query=" + URLEncoder.encode(search.trim(), "UTF-8"))
            category?.let { add("category=" + segment(it)) }
            add("sort=installs")
            cursor?.let { add("cursor=" + URLEncoder.encode(it, "UTF-8")) }
            add("limit=50")
        }
        val page = read(kind.base + "?" + params.joinToString("&"))
        val rows = page[if (kind == ListingKind.Agent) "agents" else "skills"] as? JsonArray ?: malformed()
        val next = if (page["nextCursor"] == JsonNull) null else page.string("nextCursor")
        if (next != null && (next.isBlank() || next == cursor)) malformed()
        val valid = rows.mapNotNull { row ->
            try { row.obj().summary(kind) }
            catch (e: RpcFailure.Malformed) { if (skipMalformed) null else throw e }
            catch (e: IllegalArgumentException) { if (skipMalformed) null else throw e }
        }
        return MarketPage(valid, next, valid.size != rows.size)
    }

    // Publish usable pages immediately. A broken cursor chain must not loop forever.
    suspend fun browse(kind: ListingKind, publish: (List<JsonObject>) -> Unit): Boolean {
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        var incomplete = false
        do {
            val page = page(kind, cursor = cursor, skipMalformed = true)
            incomplete = incomplete || page.incomplete
            publish(page.rows)
            cursor = page.next
            if (cursor != null && !cursors.add(cursor)) return true
        } while (cursor != null)
        return incomplete
    }

    suspend fun detail(ref: ListingRef) = read(ref.path).apply {
        checked(ref.id, if (ref.slug) "slug" else "id")
        summary(ref.kind)
        if (ref.kind != ListingKind.Template) checked(key = "versionId")
        if (ref.kind == ListingKind.Skill) string("instructions") else {
            rows("skills").forEach { it.string("name") }
            rows("routines").forEach { it.string("name"); it.flag("active"); it.string("instruction") }
        }
    }
}

internal data class MarketAgent(val id: String, val name: String, val listing: String?, val version: Long?)

internal suspend fun IntegrationSession.marketplaceAgents() = call(Routes.AGENTS).rows().map { agent ->
    // current-agent-keys.ts maps wire marketplaceSource.agentId to listingId.
    val source = agent["marketplaceSource"]?.let { it.obj() }
    MarketAgent(segment(agent.string("id")), agent.string("name"),
        source?.let { it.text("listingId") ?: it.string("agentId") }, source?.count("version"))
}

internal suspend fun IntegrationSession.addListing(kind: ListingKind, detail: JsonObject, existing: String? = null): String {
    require(kind != ListingKind.Skill && (existing == null || kind == ListingKind.Agent))
    if ((if (existing == null) "agent-install-v1" else "agent-update-v1") in absent) throw RpcFailure.Unsupported()
    val action = when {
        kind == ListingKind.Template -> "install-template"
        existing != null -> "update-marketplace"
        else -> "install-marketplace"
    }
    val id = segment(detail.string("id"))
    val body = buildJsonObject {
        put("timezone", ZoneId.systemDefault().id)
        if (kind == ListingKind.Template) {
            put("templateId", id)
            put("expectedUpdatedAt", detail.string("updatedAt"))
        } else {
            put("listingId", id)
            if (existing != null) put("agentId", segment(existing)) else put("receiptId", operationId())
        }
    }
    val result = call(Route("POST", "/v1/admin/agents/$action"), body, write = true, admin = true)
        .obj().checked(existing, "agentId")
    result.string("name")
    return segment(result.string("agentId"))
}

private suspend fun IntegrationSession.skillCall(action: String, body: JsonObject): JsonElement {
    if ("skills-admin-v1" in absent) throw RpcFailure.Unsupported()
    return call(Route("POST", "/v1/admin/skills/$action"), body, write = action != "list", admin = action != "list")
}

private fun JsonObject.checkedSkill(id: String? = null) = checked(id, "skillId").apply {
    string("name")
    count("installedVersion")
    count("availableVersion")
    if (string("state") !in setOf("installed","update-available","modified","needs-repair")) malformed()
    if ("enabled" in this) flag("enabled")
}

internal data class AgentSkills(val manage: Boolean, val installed: List<JsonObject>)

internal suspend fun IntegrationSession.agentSkills(agent: String): AgentSkills {
    val me = call(Route("GET", "/v1/me")).obj()
    if (me.flag("disabled")) throw RpcFailure.Http(403)
    val manage = me.string("role") in setOf("owner", "admin") && "skills-admin-v1" !in absent
    val result = when {
        manage -> skillCall("list", ref("agentId", agent))
        "installed-skills" !in absent -> call(Route("GET", "/v1/agents/${segment(agent)}/skills"))
        else -> throw RpcFailure.Unsupported()
    }
    return AgentSkills(manage, result.rows().onEach { it.checkedSkill() })
}

internal suspend fun IntegrationSession.installSkill(agent: String, skill: String, version: String?, replace: Boolean = false) =
    skillCall("install", buildJsonObject {
        put("agentId", segment(agent))
        put("skillId", skill)
        version?.let { put("versionId", segment(it)) }
        if (replace) put("replaceModified", true)
    }).obj().checkedSkill(skill)

internal suspend fun IntegrationSession.enableSkill(agent: String, skill: String, enabled: Boolean) =
    skillCall("set-enabled", buildJsonObject {
        put("agentId", segment(agent))
        put("skillId", skill)
        put("enabled", enabled)
    }).obj().checkedSkill(skill).apply { if (flag("enabled") != enabled) malformed() }

internal suspend fun IntegrationSession.removeSkill(agent: String, skill: String, modified: Boolean) {
    skillCall("uninstall", buildJsonObject {
        put("agentId", segment(agent))
        put("skillId", skill)
        if (modified) put("removeModified", true)
    }).obj()
}

// github-skill-source.ts and ipc-github-skills.ts. Only the host fetches repository contents.
private val githubUrl = Regex("""https://(?:www\.)?github\.com/([A-Za-z0-9][A-Za-z0-9-]{0,38})/([A-Za-z0-9._-]{1,100})(?:/(?:tree|blob)/[^?#\s\\]+)?/?""")

internal fun githubSkillLink(link: String) = link.length <= 2048 && githubUrl.matches(link)

internal suspend fun IntegrationSession.githubSkills(link: String): List<JsonObject> {
    require(githubSkillLink(link))
    if ("github-skills-v1" in absent) throw RpcFailure.Unsupported()
    val source = call(Route("POST", "/v1/admin/skills/github/read"),
        buildJsonObject { put("link", link) }, admin = true).obj()
    val (owner, repo) = checkNotNull(githubUrl.matchEntire(link)).destructured
    val commit = source.string("commit")
    if (!owner.equals(source.string("owner"), true) || !repo.removeSuffix(".git").equals(source.string("repo"), true) ||
        !commit.matches(Regex("[0-9a-f]{40}"))) malformed()
    val prefix = "github:${source.string("owner")}/${source.string("repo")}@$commit:"
    return source.rows("skills").map { skill ->
        val path = skill.string("path")
        if (path.isNotEmpty() && path.split('/').any { it in setOf("", ".", "..") || '\\' in it }) malformed()
        if (skill.string("id") != prefix + path || skill.string("id").length > 256) malformed()
        skill.string("name")
        skill.string("description")
        skill.string("instructions")
        buildJsonObject {
            skill.forEach { (key, value) -> put(key, value) }
            put("versionId", commit)
            put("version", 1)
        }
    }
}
