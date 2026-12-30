package io.github.ichiro786.openbotnative.data.openbot

import kotlinx.serialization.json.*
import java.net.URLEncoder
import java.time.LocalDate

// provider-account-pool-v1.ts, provider-account-pool-strategy-v1.ts, provider-usage-reset-v1.ts
internal data class AccountPool(val provider: String, val leftOut: List<String>, val inUse: String?, val spread: Boolean)
internal suspend fun Editors.pools(): List<AccountPool> {
    val spread = if (!has("provider-account-pool-strategy-v1")) emptySet() else post("provider-account-pool-strategy-v1", "admin/providers/accounts/pool/strategy").obj().rows("strategies")
        .filter { it.text("strategy") == "spread" }.map { it.string("provider") }.toSet()
    return post("provider-account-pool-v1", "admin/providers/accounts/pool").obj().rows("pools").map { row ->
        AccountPool(row.string("provider"), (row["leftOut"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }, row.text("inUse"), row.string("provider") in spread)
    }
}
internal suspend fun Editors.setPool(provider: String, on: Boolean, leftOut: List<String>) {
    post("provider-account-pool-v1", "admin/providers/accounts/pool/update", buildJsonObject { put("provider", provider); put("enabled", on); put("leftOut", JsonArray(leftOut.map(::JsonPrimitive))) }, true)
}
internal suspend fun Editors.setSpread(provider: String, spread: Boolean) {
    post("provider-account-pool-strategy-v1", "admin/providers/accounts/pool/strategy/update", buildJsonObject { put("provider", provider); put("strategy", if (spread) "spread" else "fillFirst") }, true)
}
internal suspend fun Editors.usageResets(provider: String): Map<String, Long> =
    post("provider-usage-reset-v1", "admin/providers/usage-reset/list", buildJsonObject { put("provider", provider) }).obj().rows("accounts").associate { it.string("accountId") to it.count("available") }
internal suspend fun Editors.useReset(provider: String, account: String): String =
    when (post("provider-usage-reset-v1", "admin/providers/usage-reset/consume", buildJsonObject { put("provider", provider); put("accountId", account) }, true).obj().string("outcome")) {
        "reset" -> "The limit starts again now."
        "nothingToReset" -> "There was nothing to reset, so none was used."
        "noCredit" -> "This account has no reset left."
        else -> "This reset was already used."
    }

// provider-environment-v1.ts. A hidden value is never sent back, so null keeps the one that is stored.
internal data class Variable(val name: String, val value: String?, val hidden: Boolean, val stored: Boolean)
internal val variableName = Regex("[A-Za-z_][A-Za-z0-9_]{0,127}")
private fun JsonElement.variables() = obj().rows("variables").map { row -> row.flag("sensitive").let { hidden -> Variable(row.string("name"), row.text("value").takeUnless { hidden && it.isNullOrEmpty() }, hidden, row.flag("stored")) } }
internal suspend fun Editors.variables(provider: String) = post("provider-environment-v1", "admin/host/provider-environment", buildJsonObject { put("provider", provider) }).variables()
internal suspend fun Editors.saveVariables(provider: String, rows: List<Variable>): List<Variable> {
    require(rows.size <= 32 && rows.all { variableName.matches(it.name) && (it.value?.length ?: 0) <= 8192 } && rows.map { it.name }.toSet().size == rows.size)
    return post("provider-environment-v1", "admin/host/provider-environment/update", buildJsonObject {
        put("provider", provider)
        putJsonArray("variables") { for (row in rows) addJsonObject { put("name", row.name); put("value", row.value); put("sensitive", row.hidden) } }
    }, true).variables()
}

// acp-registry-v1.ts and custom-agents-v1.ts
internal data class AgentProgram(val id: String, val name: String, val version: String, val about: String, val ways: List<String>, val installed: String?, val state: String?, val problem: String?)
internal suspend fun Editors.agentPrograms(query: String): List<AgentProgram> {
    val states = post("acp-registry-v1", "admin/acp-registry/status").rows().associateBy { it.string("registryId") }
    return post("acp-registry-v1", "admin/acp-registry/search", buildJsonObject { put("query", query.trim().take(256)) }, wait = 60_000).rows().map { row ->
        val state = states[row.string("id")]
        AgentProgram(row.string("id"), row.string("name"), row.string("version"), row.text("description").orEmpty(), (row["distributions"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }, row.text("installedVersion"), state?.text("state"), state?.text("message"))
    }
}
internal suspend fun Editors.installProgram(program: AgentProgram) {
    post("acp-registry-v1", "admin/acp-registry/install", buildJsonObject {
        put("registryId", program.id)
        put("customAgentId", java.util.UUID.randomUUID().toString())
        put("name", program.name.take(80))
    }, true, 600_000)
}
internal suspend fun Editors.stopProgramInstall(id: String) { post("acp-registry-v1", "admin/acp-registry/cancel", buildJsonObject { put("registryId", id) }, true) }
internal suspend fun Editors.removeProgram(id: String) { post("acp-registry-v1", "admin/acp-registry/remove", buildJsonObject { put("registryId", id) }, true) }

/** [environment] values are write-only: null keeps what the host has. */
internal data class CustomProgram(val id: String, val name: String, val command: String, val args: List<String>, val environment: List<Pair<String, String?>>, val usage: String?, val found: Boolean)
internal suspend fun Editors.customPrograms(): List<CustomProgram> = post("custom-agents-v1", "admin/custom-agents/list").rows().map { row ->
    fun words(key: String) = (row[key] as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
    CustomProgram(row.string("id"), row.string("name"), row.string("command"), words("args"), words("envNames").map { it to null }, row.text("usagePrompt"), row.text("resolvedCommand") != null)
}
internal suspend fun Editors.saveProgram(program: CustomProgram) {
    require(program.name.isNotBlank() && program.name.length <= 80 && program.command.isNotBlank() && program.args.size <= 32 && program.environment.size <= 16 && program.environment.all { variableName.matches(it.first) })
    post("custom-agents-v1", "admin/custom-agents/save", buildJsonObject {
        put("id", program.id); put("name", program.name.trim()); put("command", program.command.trim()); put("args", JsonArray(program.args.map(::JsonPrimitive)))
        putJsonArray("env") { for ((name, value) in program.environment) addJsonObject { put("name", name); put("value", value) } }
        put("usagePrompt", program.usage?.trim()?.ifEmpty { null })
    }, true, 60_000)
}
internal suspend fun Editors.deleteProgram(id: String) { post("custom-agents-v1", "admin/custom-agents/delete", buildJsonObject { put("id", id) }, true, 60_000) }

/** An argument list as it is typed in a terminal, with quotes around an argument that has spaces. */
internal fun splitArgs(text: String): List<String> = Regex("\"([^\"]*)\"|'([^']*)'|(\\S+)").findAll(text).map { match -> (match.groups[1] ?: match.groups[2] ?: match.groups[3])?.value.orEmpty() }.toList()
internal fun joinArgs(args: List<String>) = args.joinToString(" ") { if (it.isEmpty() || it.any(Char::isWhitespace)) "\"$it\"" else it }

// google-apps-usage-v1.ts
internal data class GoogleUse(val resets: Long, val free: Long, val perCredit: Long, val calls: List<Pair<String, Long>>, val paid: Long, val limit: Long?, val stopped: String?)
private fun JsonElement.googleUse() = obj().let { row ->
    GoogleUse(row.count("resetsAt"), row.count("freeCalls"), row.count("callsPerCredit"), row.record("calls").let { calls -> listOf("Gmail" to "gmail", "Calendar" to "calendar", "Drive" to "drive").map { (name, key) -> name to calls.count(key) } },
        row.count("paidCredits"), (row["limitCredits"] as? JsonPrimitive)?.longOrNull, row.text("stopped"))
}
internal suspend fun Editors.googleUse() = post("google-apps-usage-v1", "admin/host/google-apps-usage").googleUse()
internal suspend fun Editors.setGoogleLimit(credits: Long?): GoogleUse {
    require(credits == null || credits in 0..100_000)
    return post("google-apps-usage-v1", "admin/host/google-apps-usage/limit", buildJsonObject { put("limitCredits", credits) }, true).googleUse()
}

internal data class Repositories(val names: List<Pair<String, Boolean>>, val total: Long)
internal suspend fun Editors.repositories(): Repositories = post("connectors-v1", "admin/connectors/github/repositories", wait = 60_000).obj().let { row ->
    Repositories(row.rows("repositories").map { it.string("fullName") to it.flag("private") }, row.count("total"))
}

// openbot-mcp.ts: other AI apps use this server's agents with a key that has only the chosen rights.
internal val mcpRights = listOf("tasks" to "Give agents tasks", "chats" to "Read chats", "files" to "Send and get files", "control" to "Stop and steer work", "routines" to "Routines", "workflows" to "Workflows", "memory" to "Memory", "channels" to "Channels",
    "agents" to "Change agents", "library" to "Library", "tables" to "Tables", "dashboard" to "Dashboard", "crm" to "Contacts", "publish" to "Publish", "delegate" to "Hand work to other servers")
internal data class McpKey(val name: String, val agents: List<String>, val rights: List<String>, val perHour: Long, val used: Long, val expires: String?, val remote: Boolean)
internal data class McpKeys(val keys: List<McpKey>, val agents: List<Pair<String, String>>, val rights: List<String>, val activity: List<Triple<Long, String, String>>, val made: Pair<String, String>?, val origin: String?)
internal suspend fun Editors.mcpKeys(body: JsonObject = buildJsonObject { put("action", "list") }): McpKeys = post("openbot-mcp-v1", "openbot-mcp", body, body.text("action") != "list", 60_000).obj().let { row ->
    fun JsonObject.words(key: String) = (get(key) as? JsonArray).orEmpty().map { it.jsonPrimitive.content }
    McpKeys(row.rows("grants").map { McpKey(it.string("name"), it.words("agentIds"), it.words("actions"), it.count("runsPerHour"), it.count("used"), it.text("expiresAt"), it["remote"] == JsonPrimitive(true)) },
        row.rows("agents").map { it.string("id") to it.string("name") }, row.words("actions"),
        row.rows("activity").map { Triple(it.string("at").millis(), it.string("name"), "${it.string("action")} · ${it.string("outcome")}") }.sortedByDescending { it.first },
        (row["connection"] as? JsonObject)?.let { it.string("url") to it.string("apiKey") }, row.text("publicOrigin"))
}
internal suspend fun Editors.makeMcpKey(name: String, agents: List<String>, rights: List<String>, perHour: Int): McpKeys {
    require(name.trim().length in 1..48 && agents.size in 1..100 && rights.isNotEmpty() && perHour in 1..1000)
    return mcpKeys(buildJsonObject {
        put("action", "create"); put("name", name.trim()); put("agentIds", JsonArray(agents.map(::JsonPrimitive))); put("actions", JsonArray(rights.map(::JsonPrimitive)))
        put("resourceIds", JsonArray(emptyList())); put("runsPerHour", perHour); put("remoteKey", true)
    })
}
internal suspend fun Editors.revokeMcpKey(name: String) = mcpKeys(buildJsonObject { put("action", "revoke"); put("name", name) })

// ipc-agent-analytics.ts and ipc-host-analytics.ts
internal data class UsagePart(val name: String, val share: Double, val tokens: Long, val cost: Double?)
internal data class UsageDay(val date: LocalDate, val tokens: Long, val messages: Long, val cost: Double?)
internal data class UsageReport(val tokens: Long, val cached: Long, val cost: Double?, val sessions: Long, val turns: Long, val asked: Long, val answered: Long,
    val days: List<UsageDay>, val models: List<Pair<String, UsagePart>>, val agents: List<UsagePart>, val skills: List<Pair<String, Long>>) {
    /** Tokens that were worked through again, without those read from a cache. */
    val fresh get() = (tokens - cached).coerceAtLeast(0)
}
private fun JsonObject.number(key: String) = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull

internal suspend fun Editors.report(agent: String?, from: LocalDate, to: LocalDate, zone: String): UsageReport {
    val feature = if (agent == null) "host-analytics" else "agent-analytics"
    need(feature)
    require(from <= to)
    val path = if (agent == null) "/v1/analytics" else "/v1/agents/${segment(agent)}/analytics"
    return call(Route("GET", "$path?startDate=$from&endDate=$to&timeZone=${URLEncoder.encode(zone, "UTF-8")}"), feature = feature, wait = 90_000).obj().usageReport()
}

internal fun JsonObject.usageReport(): UsageReport {
    val total = record("totals")
    fun JsonObject.part(name: String) = UsagePart(name, number("share") ?: 0.0, (count("processedTokens") - ((get("cachedInput") as? JsonPrimitive)?.longOrNull ?: 0)).coerceAtLeast(0), number("estimatedCostUsd"))
    return UsageReport(total.count("processedTokens"), (total["cachedInput"] as? JsonPrimitive)?.longOrNull ?: 0, total.number("estimatedCostUsd"), total.count("sessions"), total.count("turns"), total.count("userMessages"), total.count("assistantMessages"),
        rows("daily").map { day -> UsageDay(LocalDate.parse(day.string("date")), (day.count("processedTokens") - ((day["cachedInput"] as? JsonPrimitive)?.longOrNull ?: 0)).coerceAtLeast(0), day.count("userMessages") + day.count("assistantMessages"), day.number("estimatedCostUsd")) }.sortedBy { it.date },
        rows("models").map { it.string("provider") to it.part(it.string("model")) },
        if (this["agents"] is JsonArray) rows("agents").map { it.part(it.string("agentId")) } else emptyList(),
        if (this["skills"] is JsonArray) rows("skills").map { it.string("skill") to it.count("loads") } else emptyList())
}

/** The year as a grid: 0 for a day without work, then four steps by how the day compares to the busiest one. */
internal class ActivityYear(days: List<UsageDay>, val last: LocalDate) {
    private val byDay = days.associateBy { it.date }
    private val most = days.maxOfOrNull { it.tokens } ?: 0
    val first: LocalDate = last.minusDays(364)
    val active = days.filter { it.tokens > 0 || it.messages > 0 }.map { it.date }.toSortedSet()
    fun level(day: LocalDate): Int {
        val row = byDay[day] ?: return 0
        if (row.tokens <= 0) return if (row.messages > 0) 1 else 0
        val ratio = row.tokens.toDouble() / most
        return if (ratio <= .15) 1 else if (ratio <= .35) 2 else if (ratio <= .6) 3 else 4
    }
    val longest: Int
    val current: Int
    init {
        var run = 0
        var best = 0
        var before: LocalDate? = null
        for (day in active) { run = if (before?.plusDays(1) == day) run + 1 else 1; best = maxOf(best, run); before = day }
        longest = best
        // Today may still be to come, so a streak that reaches yesterday counts.
        current = if (before != null && before >= last.minusDays(1)) run else 0
    }
    val weekday: java.time.DayOfWeek? = days.filter { it.tokens > 0 }.groupBy { it.date.dayOfWeek }.maxByOrNull { (_, rows) -> rows.sumOf { it.tokens } }?.key
}

internal fun compact(value: Long): String = when {
    value >= 1_000_000_000 -> "%.1fB".format(value / 1e9)
    value >= 1_000_000 -> "%.1fM".format(value / 1e6)
    value >= 1_000 -> "%.1fK".format(value / 1e3)
    else -> value.toString()
}
