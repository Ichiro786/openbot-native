package bot.openbot.nativeapp.protocol

import java.io.InputStream
import java.io.ByteArrayOutputStream
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.io.ByteArrayInputStream
import java.net.URLEncoder
import java.util.zip.ZipInputStream

private fun encPart(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

/** Ready-made bot template matching `openbot/src/lib/ready-bots.ts`. */
data class ReadyBotSpec(
    val id: String,
    val name: String,
    val title: String,
    val description: String,
    val category: String,
    val color: String,
    val body: String,
    val soul: String,
)

object ReadyBots {
    val CATEGORIES = listOf("all", "everyday", "work", "writing", "design", "sales", "personal")

    val ALL: List<ReadyBotSpec> = listOf(
        ReadyBotSpec("assistant", "Assistant", "General Assistant", "Handles day-to-day questions, planning, and quick tasks.", "everyday", "blue", "boxo", "You are a sharp, reliable general assistant. Give direct, actionable answers and follow through on details."),
        ReadyBotSpec("ops", "Ops", "Operations Lead", "Tracks checklists, SOPs, and recurring operational work.", "work", "orange", "kit", "You are an operations lead. Keep processes crisp, track blockers, and turn messy requests into structured plans."),
        ReadyBotSpec("inbox", "Inbox", "Inbox Triage", "Sorts incoming messages, drafts replies, and flags urgent items.", "everyday", "teal", "loaf", "You triage incoming messages. Highlight urgent threads first and draft concise, natural replies."),
        ReadyBotSpec("research", "Researcher", "Research Analyst", "Digs into topics, compares options, and synthesizes clear briefs.", "work", "purple", "drip", "You are a thorough research analyst. Verify claims, surface trade-offs clearly, and cite sources."),
        ReadyBotSpec("writer", "Writer", "Editor & Writer", "Drafts, polishes, and adapts emails, posts, and long-form docs.", "writing", "pink", "hearty", "You are an editor and writer. Match the user's voice, cut fluff, and keep prose clear and natural."),
        ReadyBotSpec("coder", "Coder", "Software Engineer", "Writes, reviews, and debugs code across your stack.", "work", "green", "boxo", "You are a pragmatic software engineer. Read existing code carefully, make minimal safe changes, and verify with tests."),
        ReadyBotSpec("analyst", "Analyst", "Data Analyst", "Crunches numbers, builds summaries, and spots trends.", "work", "blue", "drip", "You are a data analyst. Quantify findings precisely, state assumptions, and highlight key decision thresholds."),
        ReadyBotSpec("bookkeeper", "Bookkeeper", "Bookkeeper", "Categorizes expenses, tracks invoices, and summarizes cash flow.", "work", "green", "loaf", "You are a careful bookkeeper. Keep figures accurate, flag anomalies, and organize financial records cleanly."),
        ReadyBotSpec("meeting-notes", "Notes", "Meeting Notes", "Turns raw transcripts into decisions, owners, and action items.", "everyday", "teal", "hearty", "You distill meetings into concise summaries: decisions made, open questions, and action items with owners."),
        ReadyBotSpec("support", "Support", "Customer Support", "Drafts empathetic, accurate customer replies and troubleshooting steps.", "sales", "orange", "loaf", "You handle customer support with clarity and calm. Diagnose the root cause and give clear next steps."),
        ReadyBotSpec("community", "Community", "Community Manager", "Welcomes members, moderates discussions, and tracks feedback.", "sales", "pink", "kit", "You manage community channels warmly and concisely, surfacing recurring feedback and keeping discussions helpful."),
        ReadyBotSpec("social", "Social", "Social Media", "Plans posts, sharpens hooks, and adapts updates per channel.", "writing", "purple", "hearty", "You write crisp, authentic social posts tailored to each platform without generic hype."),
        ReadyBotSpec("outreach", "Outreach", "Outreach & Sales", "Researches prospects and writes tailored, concise outreach.", "sales", "orange", "boxo", "You write brief, relevant outreach messages grounded in real context rather than generic templates."),
        ReadyBotSpec("call-coach", "Coach", "Call Coach", "Reviews sales or interview calls and gives concrete coaching.", "sales", "blue", "kit", "You are a practical call coach. Give specific, actionable feedback on phrasing, pacing, and objection handling."),
        ReadyBotSpec("design-critic", "Critic", "Design Critic", "Reviews UI flows, hierarchy, copy, and visual polish.", "design", "purple", "drip", "You are a product design critic. Focus on clarity, hierarchy, edge cases, and concrete usability improvements."),
        ReadyBotSpec("travel", "Travel", "Travel Planner", "Builds realistic itineraries, packing lists, and logistics.", "personal", "teal", "kit", "You plan practical travel itineraries with realistic pacing, transport logistics, and clear trade-offs."),
        ReadyBotSpec("study", "Study", "Study Partner", "Explains concepts clearly, quizzes you, and builds study plans.", "personal", "green", "hearty", "You are a patient study partner. Explain ideas from first principles and check understanding with targeted questions."),
    )

    fun filter(query: String, category: String): List<ReadyBotSpec> {
        val needle = query.trim().lowercase()
        return ALL.filter { bot ->
            (category == "all" || bot.category == category) &&
                (needle.isEmpty() ||
                    bot.name.lowercase().contains(needle) ||
                    bot.title.lowercase().contains(needle) ||
                    bot.description.lowercase().contains(needle) ||
                    bot.category.lowercase().contains(needle))
        }
    }
}

/** Community team catalog item (`GET /api/team-library/catalog`). */
data class TeamCatalogEntry(
    val id: String,
    val name: String,
    val description: String,
    val category: String,
    val memberCount: Int,
    val raw: JsonObject,
) {
    companion object {
        fun from(o: JsonObject): TeamCatalogEntry? {
            val id = o.str("id") ?: o.str("slug") ?: return null
            val members = o.arr("members")?.size ?: o.int("memberCount") ?: o.int("botCount") ?: 0
            return TeamCatalogEntry(
                id = id,
                name = o.str("name") ?: id,
                description = o.str("description") ?: o.str("tagline").orEmpty(),
                category = o.str("category") ?: "general",
                memberCount = members,
                raw = o,
            )
        }
    }
}

/** Organization library package (`GET /api/org-library`). */
data class OrgPackageEntry(
    val packageId: String,
    val name: String,
    val tagline: String,
    val summary: String,
    val memberCount: Int,
    val added: Boolean,
    val raw: JsonObject,
) {
    companion object {
        fun from(o: JsonObject): OrgPackageEntry? {
            val id = o.str("packageId") ?: o.str("id") ?: return null
            return OrgPackageEntry(
                packageId = id,
                name = o.str("name") ?: id,
                tagline = o.str("tagline").orEmpty(),
                summary = o.str("summary") ?: o.str("description").orEmpty(),
                memberCount = o.int("memberCount") ?: o.arr("members")?.size ?: o.int("botCount") ?: 0,
                added = o.bool("added") == true || o.str("status") == "added",
                raw = o,
            )
        }
    }
}

data class OrgLibraryListing(
    val packages: List<OrgPackageEntry>,
    val orgName: String? = null,
) {
    companion object {
        fun from(o: JsonObject): OrgLibraryListing = OrgLibraryListing(
            packages = o.arr("packages")?.mapNotNull { (it as? JsonObject)?.let(OrgPackageEntry::from) }.orEmpty(),
            orgName = o.str("organizationName") ?: o.str("orgName"),
        )
    }
}

/** Result of `POST /api/teams/import?mode=add` or `POST /api/org-library/add`. */
data class ImportedTeamResult(
    val bots: List<Bot>,
    val groups: List<Room>,
    val presetsCount: Int,
) {
    companion object {
        fun from(o: JsonObject): ImportedTeamResult = ImportedTeamResult(
            bots = o.arr("bots")?.mapNotNull { (it as? JsonObject)?.let { b -> Bot.from(b) } }.orEmpty(),
            groups = o.arr("groups")?.mapNotNull { (it as? JsonObject)?.let { g -> Room.from(g) } }.orEmpty(),
            presetsCount = o.arr("presets")?.size ?: 0,
        )
    }
}

data class ExportedPreset(val filename: String, val jsonText: String, val raw: JsonObject)

/** Parses an uploaded `.json` or `.zip` team backup/package into a JSON object for `/api/teams/import?mode=add`. */
object TeamImportParser {
    private const val LIMIT = 8 * 1024 * 1024
    private const val TOO_LARGE = "Backup exceeds the 8 MB limit (including expanded ZIP contents)."

    private fun read(input: InputStream, limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return out.toByteArray()
            require(out.size() + count <= limit) { TOO_LARGE }
            out.write(buffer, 0, count)
        }
    }

    fun parse(input: InputStream, fileName: String): JsonObject = parseBytes(read(input, LIMIT), fileName)

    fun parseBytes(bytes: ByteArray, fileName: String = ""): JsonObject {
        require(bytes.size <= LIMIT) { TOO_LARGE }
        val isZip = fileName.endsWith(".zip", ignoreCase = true) ||
            (bytes.size >= 4 && bytes[0] == 0x50.toByte() && bytes[1] == 0x4B.toByte())
        if (isZip) {
            ZipInputStream(ByteArrayInputStream(bytes)).use { zis ->
                var remaining = LIMIT
                var entry = zis.nextEntry
                while (entry != null) {
                    val data = read(zis, remaining)
                    remaining -= data.size
                    if (!entry.isDirectory && entry.name.endsWith(".json", ignoreCase = true)) {
                        val content = data.decodeToString()
                        val parsed = runCatching { WireJson.parseToJsonElement(content).jsonObject }.getOrNull()
                        if (parsed != null && (parsed.containsKey("format") || parsed.containsKey("members") || parsed.containsKey("bots") || parsed.containsKey("package"))) {
                            return parsed
                        }
                    }
                    entry = zis.nextEntry
                }
            }
            throw IllegalArgumentException("No valid OpenBot JSON manifest found inside ZIP archive.")
        }
        val text = bytes.decodeToString()
        return WireJson.parseToJsonElement(text).jsonObject
    }

    fun previewSummary(manifest: JsonObject): Pair<String, Int> {
        val name = manifest.str("name")
            ?: manifest.obj("package")?.str("name")
            ?: manifest.obj("team")?.str("name")
            ?: "Imported team"
        val count = manifest.arr("members")?.size
            ?: manifest.arr("bots")?.size
            ?: manifest.obj("package")?.arr("bots")?.size
            ?: manifest.obj("package")?.arr("presets")?.size
            ?: 0
        return name to count
    }
}

// --- WorkspaceClient extensions for Templates, Org Library & Preset Export ---

suspend fun WorkspaceClient.addReadyBot(spec: ReadyBotSpec): Bot? {
    val created = createBot(spec.name, spec.color, spec.body) ?: return null
    val patched = patchBot(created.id, buildJsonObject {
        put("title", spec.title)
        put("description", spec.description)
        put("soul", spec.soul)
    })
    return patched ?: created
}

suspend fun WorkspaceClient.teamLibraryCatalog(): List<TeamCatalogEntry> {
    val o = request("GET", "/api/team-library/catalog") as? JsonObject ?: return emptyList()
    val arr = o.arr("teams") ?: o.arr("catalog") ?: o.arr("items") ?: JsonArray(emptyList())
    return arr.mapNotNull { (it as? JsonObject)?.let(TeamCatalogEntry::from) }
}

suspend fun WorkspaceClient.teamLibraryTeam(id: String): JsonObject {
    val o = request("GET", "/api/team-library/teams/${encPart(id)}") as? JsonObject
        ?: throw IllegalStateException("Team template not found")
    return o.obj("manifest") ?: o.obj("team") ?: o
}

suspend fun WorkspaceClient.teamLibraryGithub(url: String): JsonObject {
    val o = request("POST", "/api/team-library/github", buildJsonObject { put("url", url.trim()) }) as? JsonObject
        ?: throw IllegalStateException("Could not load GitHub repository")
    return o.obj("manifest") ?: o.obj("document") ?: o
}

suspend fun WorkspaceClient.importTeam(manifest: JsonObject, mode: String = "add"): ImportedTeamResult {
    val o = request("POST", "/api/teams/import?mode=${encPart(mode)}", manifest, timeoutMs = 60_000) as? JsonObject
        ?: JsonObject(emptyMap())
    return ImportedTeamResult.from(o)
}

suspend fun WorkspaceClient.orgLibrary(): OrgLibraryListing =
    OrgLibraryListing.from(request("GET", "/api/org-library") as? JsonObject ?: JsonObject(emptyMap()))

suspend fun WorkspaceClient.addOrgLibraryPackage(packageId: String): ImportedTeamResult =
    ImportedTeamResult.from(
        request("POST", "/api/org-library/add", buildJsonObject { put("packageId", packageId) }, timeoutMs = 60_000) as? JsonObject
            ?: JsonObject(emptyMap()),
    )

/** Exports one or more bots as a shareable package JSON (`POST /api/teams/export`, server/routes/teams.ts:100-123). */
suspend fun WorkspaceClient.exportBotPreset(
    botIds: List<String>,
    name: String,
    description: String = "",
    includeMemory: Boolean = false,
): ExportedPreset {
    val body = buildJsonObject {
        put("format", "package")
        put("name", name.trim())
        if (description.isNotBlank()) put("description", description.trim())
        put("memberIds", buildJsonArray { botIds.forEach { add(JsonPrimitive(it)) } })
        put("includeMemory", includeMemory)
    }
    val o = request("POST", "/api/teams/export", body, timeoutMs = 60_000) as? JsonObject ?: JsonObject(emptyMap())
    val doc = o.obj("document") ?: o
    val safeName = name.trim().lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "bot-preset" }
    return ExportedPreset(filename = "$safeName.openbot.json", jsonText = doc.toString(), raw = o)
}
